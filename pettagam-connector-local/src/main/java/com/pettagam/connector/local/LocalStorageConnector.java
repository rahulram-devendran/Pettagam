package com.pettagam.connector.local;

import com.pettagam.core.connector.ConnectorCapabilities;
import com.pettagam.core.connector.ConnectorCapability;
import com.pettagam.core.connector.StorageConnector;
import com.pettagam.core.exception.ConnectorIOException;
import com.pettagam.core.exception.ItemNotFoundException;
import com.pettagam.core.io.ReadableContent;
import com.pettagam.core.io.WriteMode;
import com.pettagam.core.io.WriteRequest;
import com.pettagam.core.model.FileItem;
import com.pettagam.core.model.FileMetadata;
import com.pettagam.core.model.FolderItem;
import com.pettagam.core.model.ItemId;
import com.pettagam.core.model.MetadataUpdate;
import com.pettagam.core.model.PageRequest;
import com.pettagam.core.model.PageResponse;
import com.pettagam.core.model.StorageItem;
import com.pettagam.core.model.StoragePath;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * {@link StorageConnector} implementation backed by a local filesystem directory.
 *
 * <p>All operations are confined to the canonicalized root directory configured at construction
 * time via {@link LocalPathResolver}.
 */
public final class LocalStorageConnector implements StorageConnector {

	/*
	 * Stage 1 advertises only structural capabilities currently supported.
	 * Operation capabilities (OVERWRITE, ATOMIC_CREATE_ONLY, UNKNOWN_LENGTH_STREAM_WRITE,
	 * RECURSIVE_DELETE, MOVE_RENAME) will be added back as each operation is implemented and tested.
	 */
	private static final ConnectorCapabilities CAPABILITIES = ConnectorCapabilities.of(
			ConnectorCapability.HIERARCHICAL_FOLDERS,
			ConnectorCapability.EMPTY_FOLDERS);

	private final LocalPathResolver pathResolver;

	/**
	 * Creates a connector rooted at an existing, readable directory.
	 */
	public LocalStorageConnector(Path rootDirectory) {
		this(rootDirectory, false);
	}

	/**
	 * Creates a connector rooted at {@code rootDirectory}, optionally creating the directory if it
	 * does not yet exist.
	 */
	public LocalStorageConnector(Path rootDirectory, boolean createIfMissing) {
		this.pathResolver = new LocalPathResolver(rootDirectory, createIfMissing);
	}

	/**
	 * Returns the canonicalized root directory used as the security boundary.
	 */
	public Path rootDirectory() {
		return pathResolver.rootDirectory();
	}

	/**
	 * Resolves a logical {@link StoragePath} to a validated local {@link Path} within
	 * {@link #rootDirectory()}.
	 */
	Path resolvePath(StoragePath path) {
		return pathResolver.resolve(path);
	}

	@Override
	public String connectorType() {
		return LocalPathResolver.CONNECTOR_TYPE;
	}

	@Override
	public ConnectorCapabilities capabilities() {
		return CAPABILITIES;
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p><strong>Local FS Behavior:</strong>
	 * <ul>
	 *   <li>Lists immediate children only (non-recursive).</li>
	 *   <li>Sorts entries deterministically by filename using {@link String#compareTo(String)}
	 *       (UTF-16 code-unit ordering) and paginates via keyset cursors ({@link LocalCursorCodec}).
	 *       Does <strong>not</strong> guarantee snapshot consistency if the directory changes
	 *       between page requests.</li>
	 *   <li>Uses {@link LinkOption#NOFOLLOW_LINKS} when inspecting entries. Symbolic links
	 *       pointing outside the configured root (or broken symlinks) fail with
	 *       {@link ConnectorIOException}; symbolic links pointing inside the root are resolved to
	 *       their target and mapped as files or folders.</li>
	 *   <li>Unsupported filesystem entry types (such as sockets, FIFOs, or device files) are
	 *       skipped and never silently mapped as files or folders.</li>
	 *   <li>Item IDs are derived from the normalized logical {@link StoragePath}
	 *       ({@code new ItemId(childPath.value())}); consequently, IDs are <strong>not</strong>
	 *       stable across moves or renames.</li>
	 * </ul>
	 */
	@Override
	public PageResponse<StorageItem> list(StoragePath folderPath, PageRequest pageRequest) {
		Objects.requireNonNull(folderPath, "folderPath must not be null");
		Objects.requireNonNull(pageRequest, "pageRequest must not be null");

		String cursor = pageRequest.continuationToken().map(LocalCursorCodec::decode).orElse(null);
		Path dir = pathResolver.resolve(folderPath);

		if (Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) {
			throw new ItemNotFoundException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Directory does not exist: " + folderPath.value());
		}
		if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Path is not a directory: " + folderPath.value());
		}

		List<Path> sortedChildren;
		try (Stream<Path> stream = Files.list(dir)) {
			sortedChildren = stream
					.sorted(Comparator.comparing(p -> p.getFileName().toString(), String::compareTo))
					.toList();
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to list directory: " + folderPath.value(),
					ex);
		}

		int pageSize = pageRequest.pageSize();
		List<StorageItem> collected = new ArrayList<>(pageSize + 1);
		for (Path child : sortedChildren) {
			String name = child.getFileName().toString();
			if (cursor != null && name.compareTo(cursor) <= 0) {
				continue;
			}
			Optional<StorageItem> item = toStorageItem(folderPath, child, name);
			if (item.isPresent()) {
				collected.add(item.get());
				if (collected.size() > pageSize) {
					break;
				}
			}
		}

		if (collected.size() > pageSize) {
			List<StorageItem> pageItems = collected.subList(0, pageSize);
			String nextToken = LocalCursorCodec.encode(pageItems.getLast().name());
			return new PageResponse<>(pageItems, Optional.of(nextToken));
		}
		return new PageResponse<>(collected, Optional.empty());
	}

	private Optional<StorageItem> toStorageItem(StoragePath parentPath, Path child, String name) {
		StoragePath childPath = parentPath.resolve(name);
		Path resolved = pathResolver.resolve(childPath);
		try {
			BasicFileAttributes attrs = Files.readAttributes(
					child, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (attrs.isSymbolicLink()) {
				attrs = Files.readAttributes(
						resolved, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			}

			ItemId id = new ItemId(childPath.value());
			Instant lastModified = attrs.lastModifiedTime().toInstant();

			if (attrs.isRegularFile()) {
				FileMetadata metadata = fileMetadata(attrs);
				return Optional.of(new FileItem(id, childPath, name, metadata));
			}
			if (attrs.isDirectory()) {
				return Optional.of(new FolderItem(
						id,
						childPath,
						name,
						Optional.of(lastModified),
						Map.of()));
			}
			// Skip unsupported special filesystem entries (sockets, FIFOs, device nodes).
			return Optional.empty();
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to read attributes for: " + childPath.value(),
					ex);
		}
	}

	private static FileMetadata fileMetadata(BasicFileAttributes attrs) {
		Optional<Instant> created = attrs.creationTime() != null
				? Optional.of(attrs.creationTime().toInstant())
				: Optional.empty();
		return new FileMetadata(
				Optional.of(attrs.size()),
				created,
				Optional.of(attrs.lastModifiedTime().toInstant()),
				Optional.empty(),
				Optional.empty(),
				Optional.empty(),
				Map.of());
	}

	@Override
	public Optional<StorageItem> findByPath(StoragePath path) {
		throw new UnsupportedOperationException("findByPath is not implemented in Stage 1");
	}

	@Override
	public Optional<StorageItem> findById(ItemId id) {
		throw new UnsupportedOperationException("findById is not implemented in Stage 1");
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p><strong>Local FS Behavior:</strong>
	 * <ul>
	 *   <li>Item IDs are interpreted as normalized logical {@link StoragePath} values as produced by
	 *       {@link #list}; malformed IDs fail with {@link ConnectorIOException}.</li>
	 *   <li>Symbolic links are resolved with the same root-containment rules as {@link #list}.
	 *       Links escaping the root or broken links fail with {@link ConnectorIOException};
	 *       internal links are read through their resolved target.</li>
	 *   <li>Only regular files are readable. Missing items fail with
	 *       {@link ItemNotFoundException}; directories and unsupported entry types fail with
	 *       {@link ConnectorIOException}.</li>
	 *   <li>Content is streamed through an open {@link java.io.InputStream} in the returned
	 *       {@link ReadableContent}; the caller owns it and must close it to release the
	 *       underlying file handle.</li>
	 * </ul>
	 */
	@Override
	public ReadableContent readFile(ItemId id) {
		Objects.requireNonNull(id, "id must not be null");

		StoragePath path;
		try {
			path = StoragePath.of(id.value());
		} catch (IllegalArgumentException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Invalid local item ID: " + id.value(),
					ex);
		}

		Path resolved = pathResolver.resolve(path);

		BasicFileAttributes attrs;
		try {
			attrs = Files.readAttributes(resolved, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		} catch (NoSuchFileException ex) {
			throw new ItemNotFoundException(
					LocalPathResolver.CONNECTOR_TYPE,
					"File does not exist: " + path.value(),
					ex);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to read attributes for: " + path.value(),
					ex);
		}

		if (attrs.isDirectory()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Path is a directory: " + path.value());
		}
		if (!attrs.isRegularFile()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Path is not a regular file: " + path.value());
		}

		FileMetadata metadata = fileMetadata(attrs);
		try {
			SeekableByteChannel channel = Files.newByteChannel(
					resolved,
					Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
			return new ReadableContent(Channels.newInputStream(channel), metadata);
		} catch (NoSuchFileException ex) {
			throw new ItemNotFoundException(
					LocalPathResolver.CONNECTOR_TYPE,
					"File does not exist: " + path.value(),
					ex);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to open file for reading: " + path.value(),
					ex);
		}
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p><strong>Stage 2+ requirement:</strong> When implemented, {@link WriteMode#CREATE_ONLY}
	 * must use {@link java.nio.file.StandardOpenOption#CREATE_NEW} and must <strong>not</strong>
	 * rely on a plain {@link java.nio.file.Files#move} without {@code REPLACE_EXISTING} as its
	 * atomic-create guarantee (since POSIX {@code rename(2)} overwrites existing targets).
	 */
	@Override
	public FileItem writeFile(WriteRequest request, InputStream content) {
		throw new UnsupportedOperationException("writeFile is not implemented in Stage 1");
	}

	@Override
	public FolderItem createFolder(StoragePath path) {
		throw new UnsupportedOperationException("createFolder is not implemented in Stage 1");
	}

	@Override
	public StorageItem move(ItemId id, StoragePath targetPath, WriteMode overwriteMode) {
		throw new UnsupportedOperationException("move is not implemented in Stage 1");
	}

	@Override
	public FileItem updateMetadata(ItemId id, MetadataUpdate update) {
		throw new UnsupportedOperationException("updateMetadata is not implemented in Stage 1");
	}

	@Override
	public void delete(ItemId id, boolean recursive) {
		throw new UnsupportedOperationException("delete is not implemented in Stage 1");
	}
}
