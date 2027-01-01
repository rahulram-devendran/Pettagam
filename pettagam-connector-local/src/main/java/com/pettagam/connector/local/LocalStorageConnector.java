package com.pettagam.connector.local;

import com.pettagam.core.connector.ConnectorCapabilities;
import com.pettagam.core.connector.ConnectorCapability;
import com.pettagam.core.connector.StorageConnector;
import com.pettagam.core.exception.ConnectorIOException;
import com.pettagam.core.exception.ItemAlreadyExistsException;
import com.pettagam.core.exception.ItemNotFoundException;
import com.pettagam.core.exception.UnsupportedCapabilityException;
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
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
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
	 * Advertises only capabilities currently supported and tested.
	 * UPDATE_METADATA and CUSTOM_METADATA remain unsupported because local metadata is not
	 * persisted across later list/read/find calls.
	 */
	private static final ConnectorCapabilities CAPABILITIES = ConnectorCapabilities.of(
			ConnectorCapability.HIERARCHICAL_FOLDERS,
			ConnectorCapability.EMPTY_FOLDERS,
			ConnectorCapability.OVERWRITE,
			ConnectorCapability.ATOMIC_CREATE_ONLY,
			ConnectorCapability.UNKNOWN_LENGTH_STREAM_WRITE,
			ConnectorCapability.MOVE_RENAME,
			ConnectorCapability.RECURSIVE_DELETE);
	private static final ItemId ROOT_ITEM_ID = new ItemId("/");

	private final LocalPathResolver pathResolver;
	private final MoveOperation moveOperation;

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
		this(rootDirectory, createIfMissing, Files::move);
	}

	LocalStorageConnector(Path rootDirectory, boolean createIfMissing, MoveOperation moveOperation) {
		this.pathResolver = new LocalPathResolver(rootDirectory, createIfMissing);
		this.moveOperation = Objects.requireNonNull(moveOperation, "moveOperation must not be null");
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
			Optional<StorageItem> item = toStorageItem(folderPath.resolve(name));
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

	private Optional<StorageItem> toStorageItem(StoragePath path) {
		Path resolved = pathResolver.resolve(path);
		try {
			BasicFileAttributes attrs = Files.readAttributes(
					resolved, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			return toStorageItem(path, attrs);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to read attributes for: " + path.value(),
					ex);
		}
	}

	private static Optional<StorageItem> toStorageItem(
			StoragePath path, BasicFileAttributes attrs) {
		ItemId id = itemId(path);
		Instant lastModified = attrs.lastModifiedTime().toInstant();

		if (attrs.isRegularFile()) {
			FileMetadata metadata = fileMetadata(attrs);
			return Optional.of(new FileItem(id, path, path.name(), metadata));
		}
		if (attrs.isDirectory()) {
			return Optional.of(new FolderItem(
					id,
					path,
					path.name(),
					Optional.of(lastModified),
					Map.of()));
		}
		// Skip unsupported special filesystem entries (sockets, FIFOs, device nodes).
		return Optional.empty();
	}

	private static ItemId itemId(StoragePath path) {
		return path.isRoot() ? ROOT_ITEM_ID : new ItemId(path.value());
	}

	private static FileMetadata fileMetadata(BasicFileAttributes attrs) {
		return fileMetadata(attrs, Optional.empty(), Map.of());
	}

	private static FileMetadata fileMetadata(
			BasicFileAttributes attrs,
			Optional<String> contentType,
			Map<String, String> customMetadata) {
		Optional<Instant> created = attrs.creationTime() != null
				? Optional.of(attrs.creationTime().toInstant())
				: Optional.empty();
		return new FileMetadata(
				Optional.of(attrs.size()),
				created,
				Optional.of(attrs.lastModifiedTime().toInstant()),
				contentType,
				Optional.empty(),
				Optional.empty(),
				customMetadata);
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p><strong>Local FS Behavior:</strong>
	 * <ul>
	 *   <li>Null {@code path} is rejected with {@link NullPointerException}. Path resolution uses
	 *       {@link LocalPathResolver}; internal symbolic links resolve to their in-root target
	 *       while the returned item keeps the logical path, name, and ID. External or broken
	 *       symbolic links fail with {@link ConnectorIOException}.</li>
	 *   <li>Missing paths return {@link Optional#empty()}. Regular files and directories map to
	 *       {@link FileItem} and {@link FolderItem} using the same metadata mapping as
	 *       {@link #list}. Unsupported special filesystem entries also return
	 *       {@link Optional#empty()}.</li>
	 *   <li>The root path maps to a root {@link FolderItem} with an empty name and the root
	 *       {@link ItemId} sentinel {@code "/"}; non-root item IDs remain the normalized logical
	 *       path value.</li>
	 *   <li>Attribute-read failures other than a missing path fail with
	 *       {@link ConnectorIOException}. Paths traversing an existing regular file fail with
	 *       {@link ConnectorIOException} rather than returning an empty result. The
	 *       path-resolution TOCTOU limitation documented by {@link LocalPathResolver} applies.</li>
	 * </ul>
	 */
	@Override
	public Optional<StorageItem> findByPath(StoragePath path) {
		Objects.requireNonNull(path, "path must not be null");
		Path resolved = pathResolver.resolve(path);
		BasicFileAttributes attrs;
		try {
			attrs = Files.readAttributes(
					resolved, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		} catch (NoSuchFileException ex) {
			if (hasNonDirectoryAncestor(resolved)) {
				throw new ConnectorIOException(
						LocalPathResolver.CONNECTOR_TYPE,
						"Path traverses a non-directory entry: " + path.value(),
						ex);
			}
			return Optional.empty();
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to read attributes for: " + path.value(),
					ex);
		}
		return toStorageItem(path, attrs);
	}

	private static boolean hasNonDirectoryAncestor(Path path) {
		Path current = path.getParent();
		while (current != null) {
			if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
				return !Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS);
			}
			current = current.getParent();
		}
		return false;
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p><strong>Local FS Behavior:</strong>
	 * <ul>
	 *   <li>Null {@code id} is rejected with {@link NullPointerException}. The ID must be the root
	 *       sentinel {@code "/"} or a canonical logical {@link StoragePath} value, matching
	 *       {@link #readFile} and {@link #list}. Malformed and non-canonical IDs fail with
	 *       {@link ConnectorIOException}.</li>
	 *   <li>The root sentinel ID {@code "/"} resolves to the root {@link FolderItem}; all other
	 *       IDs resolve through {@link #findByPath} with the same missing-item, symlink, and
	 *       metadata behavior.</li>
	 * </ul>
	 */
	@Override
	public Optional<StorageItem> findById(ItemId id) {
		Objects.requireNonNull(id, "id must not be null");
		return findByPath(parseItemId(id));
	}

	private static StoragePath parseItemId(ItemId id) {
		if (ROOT_ITEM_ID.equals(id)) {
			return StoragePath.ROOT;
		}
		StoragePath path;
		try {
			path = StoragePath.of(id.value());
		} catch (IllegalArgumentException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Invalid local item ID: " + id.value(),
					ex);
		}
		if (!id.value().equals(path.value())) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Non-canonical local item ID: " + id.value());
		}
		return path;
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p><strong>Local FS Behavior:</strong>
	 * <ul>
	 *   <li>Item IDs must be the root sentinel {@code "/"} or canonical logical {@link StoragePath}
	 *       values as produced by {@link #list}; malformed and non-canonical IDs fail with
	 *       {@link ConnectorIOException}.</li>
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

		StoragePath path = parseItemId(id);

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
	 * <p><strong>Local FS Behavior:</strong>
	 * <ul>
	 *   <li>Null {@code request} or {@code content} is rejected with
	 *       {@link NullPointerException}. The target is resolved through
	 *       {@link LocalPathResolver} so root confinement and symbolic-link rules match
	 *       {@link #readFile}. Internal symbolic links are resolved to their in-root target;
	 *       external or broken links fail with {@link ConnectorIOException}.</li>
	 *   <li>The parent directory must already exist: a missing parent fails with
	 *       {@link ItemNotFoundException}, a non-directory parent fails with
	 *       {@link ConnectorIOException}, and parent directories are never created.</li>
	 *   <li>Existing directories and unsupported special filesystem entries (sockets, FIFOs,
	 *       device files) are rejected with {@link ConnectorIOException}.</li>
	 *   <li>{@link WriteMode#CREATE_ONLY} opens the final path directly with
	 *       {@link StandardOpenOption#CREATE_NEW} and {@link StandardOpenOption#WRITE}.
	 *       Atomicity applies only to namespace creation: exactly one concurrent creator can
	 *       succeed and other attempts fail with {@link ItemAlreadyExistsException}. Content is
	 *       streamed after creation, so readers may observe the target while it is still being
	 *       written (partial visibility is possible).</li>
	 *   <li>{@link WriteMode#OVERWRITE} streams into a uniquely named temporary sibling and
	 *       replaces the destination only after the staging file is completely written and
	 *       closed. Replacement first attempts {@link StandardCopyOption#ATOMIC_MOVE} with
	 *       {@link StandardCopyOption#REPLACE_EXISTING}. It falls back to non-atomic
	 *       {@link StandardCopyOption#REPLACE_EXISTING} only when the provider explicitly
	 *       reports atomic move as unsupported, or when the atomic attempt throws
	 *       {@link FileAlreadyExistsException} while the staging file still exists as a regular
	 *       file matching its captured identity and the destination still exists as a regular
	 *       file checked with {@link LinkOption#NOFOLLOW_LINKS}. Other I/O failures do not trigger
	 *       fallback. If the fallback itself fails, its exception is primary and the atomic
	 *       {@link FileAlreadyExistsException} is retained as a suppressed exception. Atomic
	 *       replacement is therefore filesystem/provider-dependent; a failure during the
	 *       non-atomic fallback may leave the destination missing or provider-dependent, and a
	 *       metadata read after a successful move can fail after the new content is already
	 *       committed.</li>
	 *   <li>Content is copied through a fixed-size buffer until EOF. The caller owns
	 *       {@code content}: it is never closed and a failed write is never retried on the same
	 *       stream. When {@link WriteRequest#contentLength()} is present, the received byte
	 *       count must match it exactly; too few or too many bytes fail with
	 *       {@link ConnectorIOException}. When absent, content is streamed to EOF.</li>
	 *   <li>Failed writes attempt best-effort cleanup of the partially created target
	 *       ({@code CREATE_ONLY}) or staging file ({@code OVERWRITE}). Cleanup only deletes a
	 *       regular file whose captured identity still matches the path. Identity verification
	 *       checks the captured {@code fileKey()} when available and always verifies that the
	 *       current file still has the exact size and SHA-256 digest of the bytes written by this
	 *       operation before deleting it. If identity cannot be verified, cleanup leaves the
	 *       path untouched rather than blindly deleting it. Cleanup failures are attached as
	 *       suppressed exceptions to the primary failure.</li>
	 *   <li>Remaining limitations: identity is captured immediately after opening/creating the
	 *       file, so a replacement in that narrow capture window cannot be detected; cleanup
	 *       deletion cannot be made atomic against a concurrent path replacement between
	 *       identity/content verification and deletion; a concurrently replaced or modified file
	 *       with byte-identical content that reuses the same file key (or whose provider exposes
	 *       no file key) cannot be distinguished from the file created by this operation; and
	 *       the path-resolution TOCTOU limitation documented by {@link LocalPathResolver} still
	 *       applies to intermediate directories.</li>
	 *   <li>The returned {@link FileItem} uses the logical {@link StoragePath}, its
	 *       {@link StoragePath#name()}, and {@code new ItemId(path.value())}. Requested
	 *       {@code contentType} and {@code customMetadata} are included in this immediate item
	 *       only; they are not persisted and later {@link #list} or {@link #readFile} calls
	 *       return empty values (the connector does not advertise {@code CUSTOM_METADATA}).</li>
	 * </ul>
	 */
	@Override
	public FileItem writeFile(WriteRequest request, InputStream content) {
		Objects.requireNonNull(request, "request must not be null");
		Objects.requireNonNull(content, "content must not be null");

		StoragePath targetPath = request.targetPath();
		Path target = pathResolver.resolve(targetPath);
		Path parent = target.getParent();
		if (parent == null) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Target path has no parent directory: " + targetPath.value());
		}
		validateParentDirectory(parent, targetPath);

		BasicFileAttributes existingAttrs = readTargetAttributes(target, targetPath);
		validateTargetType(existingAttrs, targetPath);

		if (request.writeMode() == WriteMode.CREATE_ONLY) {
			if (existingAttrs != null) {
				throw new ItemAlreadyExistsException(
						LocalPathResolver.CONNECTOR_TYPE,
						"Target already exists: " + targetPath.value());
			}
			return writeCreateOnly(request, target, targetPath, content);
		}
		return writeOverwrite(request, target, targetPath, content);
	}

	private FileItem writeCreateOnly(
			WriteRequest request, Path target, StoragePath targetPath, InputStream content) {
		OutputStream output;
		try {
			output = Files.newOutputStream(
					target,
					StandardOpenOption.CREATE_NEW,
					StandardOpenOption.WRITE,
					LinkOption.NOFOLLOW_LINKS);
		} catch (FileAlreadyExistsException ex) {
			throw new ItemAlreadyExistsException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Target already exists: " + targetPath.value(),
					ex);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to create target for writing: " + targetPath.value(),
					ex);
		}

		FileIdentity identity = null;
		try (output) {
			BasicFileAttributes createdAttrs = Files.readAttributes(
					target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			identity = FileIdentity.capture(createdAttrs);
			if (!createdAttrs.isRegularFile()) {
				throw new ConnectorIOException(
						LocalPathResolver.CONNECTOR_TYPE,
						"Created target is not a regular file: " + targetPath.value());
			}
			copyContent(content, output, request.contentLength(), targetPath, identity);
		} catch (IOException ex) {
			ConnectorIOException failure = new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to write file: " + targetPath.value(),
					ex);
			cleanupIfIdentityMatches(target, identity, failure);
			throw failure;
		} catch (RuntimeException | Error ex) {
			cleanupIfIdentityMatches(target, identity, ex);
			throw ex;
		}
		return readWrittenFileItem(request, targetPath, target);
	}

	private FileItem writeOverwrite(
			WriteRequest request, Path target, StoragePath targetPath, InputStream content) {
		Path parent = target.getParent();
		Path staging;
		try {
			staging = Files.createTempFile(parent, ".pettagam-", ".tmp");
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to create staging file for: " + targetPath.value(),
					ex);
		}

		FileIdentity identity = null;
		try {
			BasicFileAttributes stagingAttrs = Files.readAttributes(
					staging, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			identity = FileIdentity.capture(stagingAttrs);
			try (OutputStream output = Files.newOutputStream(
					staging, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
				copyContent(content, output, request.contentLength(), targetPath, identity);
			}
			moveIntoPlace(staging, target, identity);
		} catch (IOException ex) {
			ConnectorIOException failure = new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to write file: " + targetPath.value(),
					ex);
			cleanupIfIdentityMatches(staging, identity, failure);
			throw failure;
		} catch (RuntimeException | Error ex) {
			cleanupIfIdentityMatches(staging, identity, ex);
			throw ex;
		}
		return readWrittenFileItem(request, targetPath, target);
	}

	private static void validateParentDirectory(Path parent, StoragePath targetPath) {
		BasicFileAttributes parentAttrs;
		try {
			parentAttrs = Files.readAttributes(
					parent, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		} catch (NoSuchFileException ex) {
			throw new ItemNotFoundException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Parent directory does not exist: " + targetPath.value(),
					ex);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to inspect parent directory for: " + targetPath.value(),
					ex);
		}
		if (!parentAttrs.isDirectory()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Parent path is not a directory: " + targetPath.value());
		}
	}

	private static BasicFileAttributes readTargetAttributes(Path target, StoragePath targetPath) {
		try {
			return Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		} catch (NoSuchFileException ex) {
			return null;
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to inspect target path: " + targetPath.value(),
					ex);
		}
	}

	private static void validateTargetType(BasicFileAttributes attrs, StoragePath targetPath) {
		if (attrs == null) {
			return;
		}
		if (attrs.isDirectory()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Path is a directory: " + targetPath.value());
		}
		if (!attrs.isRegularFile()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Path is not a regular file: " + targetPath.value());
		}
	}

	private static void copyContent(
			InputStream content,
			OutputStream output,
			Optional<Long> contentLength,
			StoragePath targetPath,
			FileIdentity identity) throws IOException {
		byte[] buffer = new byte[64 * 1024];
		long total = 0;
		int read;
		while ((read = content.read(buffer)) != -1) {
			if (read == 0) {
				continue;
			}
			if (contentLength.isPresent()) {
				long expected = contentLength.get();
				if (total > expected - read) {
					throw new ConnectorIOException(
							LocalPathResolver.CONNECTOR_TYPE,
							"Content exceeds declared contentLength of " + expected
									+ " bytes for: " + targetPath.value());
				}
			}
			output.write(buffer, 0, read);
			identity.contentFingerprint().update(buffer, 0, read);
			total += read;
		}
		if (contentLength.isPresent() && total != contentLength.get()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Content ended after " + total + " bytes but declared contentLength was "
							+ contentLength.get() + " bytes for: " + targetPath.value());
		}
	}

	private void moveIntoPlace(Path staging, Path target, FileIdentity identity)
			throws IOException {
		try {
			moveOperation.move(
					staging,
					target,
					StandardCopyOption.ATOMIC_MOVE,
					StandardCopyOption.REPLACE_EXISTING);
		} catch (AtomicMoveNotSupportedException | UnsupportedOperationException ex) {
			moveOperation.move(staging, target, StandardCopyOption.REPLACE_EXISTING);
		} catch (FileAlreadyExistsException atomicFailure) {
			if (!canFallbackAfterExistingTargetFailure(staging, target, identity, atomicFailure)) {
				throw atomicFailure;
			}
			try {
				moveOperation.move(staging, target, StandardCopyOption.REPLACE_EXISTING);
			} catch (IOException | RuntimeException fallbackFailure) {
				if (fallbackFailure != atomicFailure) {
					fallbackFailure.addSuppressed(atomicFailure);
				}
				throw fallbackFailure;
			}
		}
	}

	private static boolean canFallbackAfterExistingTargetFailure(
			Path staging,
			Path target,
			FileIdentity identity,
			FileAlreadyExistsException atomicFailure) {
		try {
			BasicFileAttributes stagingAttrs = Files.readAttributes(
					staging, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (!stagingAttrs.isRegularFile()) {
				return false;
			}
			BasicFileAttributes targetAttrs = Files.readAttributes(
					target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (!targetAttrs.isRegularFile()) {
				return false;
			}
			return identity != null && identity.matches(staging, stagingAttrs);
		} catch (NoSuchFileException ex) {
			return false;
		} catch (IOException | RuntimeException ex) {
			atomicFailure.addSuppressed(ex);
			return false;
		}
	}

	private static FileItem readWrittenFileItem(
			WriteRequest request, StoragePath targetPath, Path target) {
		BasicFileAttributes attrs;
		try {
			attrs = Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to read attributes after writing: " + targetPath.value(),
					ex);
		}
		if (!attrs.isRegularFile()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Written target is not a regular file: " + targetPath.value());
		}
		return new FileItem(
				new ItemId(targetPath.value()),
				targetPath,
				targetPath.name(),
				fileMetadata(attrs, request.contentType(), request.customMetadata()));
	}

	private static void cleanupIfIdentityMatches(
			Path path, FileIdentity expectedIdentity, Throwable primaryFailure) {
		if (expectedIdentity == null) {
			return;
		}
		try {
			BasicFileAttributes attrs = Files.readAttributes(
					path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
			if (!attrs.isRegularFile() || !expectedIdentity.matches(path, attrs)) {
				return;
			}
			Files.deleteIfExists(path);
		} catch (NoSuchFileException ex) {
			// Already removed; nothing left to clean up.
		} catch (IOException | RuntimeException ex) {
			primaryFailure.addSuppressed(ex);
		}
	}

	static final class FileIdentity {

		private final Object fileKey;
		private final ContentFingerprint contentFingerprint;

		private FileIdentity(Object fileKey, ContentFingerprint contentFingerprint) {
			this.fileKey = fileKey;
			this.contentFingerprint = contentFingerprint;
		}

		static FileIdentity capture(BasicFileAttributes attrs) {
			return new FileIdentity(attrs.fileKey(), new ContentFingerprint());
		}

		ContentFingerprint contentFingerprint() {
			return contentFingerprint;
		}

		boolean matches(Path path, BasicFileAttributes attrs) throws IOException {
			Object currentFileKey = attrs.fileKey();
			if ((fileKey != null || currentFileKey != null)
					&& (fileKey == null || !fileKey.equals(currentFileKey))) {
				return false;
			}
			return contentFingerprint.matches(path, attrs);
		}
	}

	static final class ContentFingerprint {

		private final MessageDigest digest;
		private long length;
		private byte[] expectedDigest;

		ContentFingerprint() {
			try {
				this.digest = MessageDigest.getInstance("SHA-256");
			} catch (NoSuchAlgorithmException ex) {
				throw new IllegalStateException("SHA-256 MessageDigest is unavailable", ex);
			}
		}

		void update(byte[] buffer, int offset, int length) {
			if (expectedDigest != null) {
				throw new IllegalStateException("Content fingerprint is already sealed");
			}
			digest.update(buffer, offset, length);
			this.length += length;
		}

		boolean matches(Path path, BasicFileAttributes attrs) throws IOException {
			byte[] expected = expectedDigest();
			if (attrs.size() != length) {
				return false;
			}
			MessageDigest verification = newDigest();
			long total = 0;
			byte[] buffer = new byte[64 * 1024];
			try (InputStream input = Files.newInputStream(
					path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
				int read;
				while ((read = input.read(buffer)) != -1) {
					if (read == 0) {
						continue;
					}
					total += read;
					if (total > length) {
						return false;
					}
					verification.update(buffer, 0, read);
				}
			}
			return total == length && MessageDigest.isEqual(expected, verification.digest());
		}

		private byte[] expectedDigest() {
			if (expectedDigest == null) {
				expectedDigest = digest.digest();
			}
			return expectedDigest;
		}

		private static MessageDigest newDigest() {
			try {
				return MessageDigest.getInstance("SHA-256");
			} catch (NoSuchAlgorithmException ex) {
				throw new IllegalStateException("SHA-256 MessageDigest is unavailable", ex);
			}
		}
	}

	@FunctionalInterface
	interface MoveOperation {
		void move(Path source, Path target, CopyOption... options) throws IOException;
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p><strong>Local FS Behavior:</strong>
	 * <ul>
	 *   <li>Null {@code path} is rejected with {@link NullPointerException}. Path resolution uses
	 *       {@link LocalPathResolver}; internal symbolic links resolve to their in-root target
	 *       while the returned {@link FolderItem} keeps the logical path, name, and ID. External
	 *       or broken symbolic links fail with {@link ConnectorIOException}.</li>
	 *   <li>Calling with {@link StoragePath#ROOT} is idempotent and returns the configured root
	 *       folder with the root {@link ItemId} sentinel {@code "/"} and an empty name.</li>
	 *   <li>For non-root paths, the parent directory must already exist: a missing parent fails
	 *       with {@link ItemNotFoundException}, a non-directory parent fails with
	 *       {@link ConnectorIOException}, and parent directories are never created
	 *       automatically.</li>
	 *   <li>If the target does not exist, a single directory is created. If it already exists as
	 *       a directory, the existing folder is returned idempotently. An existing regular file or
	 *       unsupported special filesystem entry at the target fails with
	 *       {@link ConnectorIOException} and is left untouched. If a concurrent creation wins the
	 *       race, the target is re-inspected and handled by the same rules.</li>
	 *   <li>Returned folder metadata uses the same mapping as {@link #list} and
	 *       {@link #findByPath}, with empty custom metadata. The path-resolution TOCTOU limitation
	 *       documented by {@link LocalPathResolver} applies.</li>
	 * </ul>
	 */
	@Override
	public FolderItem createFolder(StoragePath path) {
		Objects.requireNonNull(path, "path must not be null");
		Path target = pathResolver.resolve(path);
		if (!path.isRoot()) {
			Path parent = target.getParent();
			if (parent == null) {
				throw new ConnectorIOException(
						LocalPathResolver.CONNECTOR_TYPE,
						"Folder path has no parent directory: " + path.value());
			}
			validateParentDirectory(parent, path);
		}

		BasicFileAttributes existingAttrs = readTargetAttributes(target, path);
		if (existingAttrs != null) {
			return toFolderItem(path, existingAttrs);
		}

		try {
			Files.createDirectory(target);
		} catch (FileAlreadyExistsException ex) {
			BasicFileAttributes racedAttrs = readTargetAttributes(target, path);
			if (racedAttrs == null) {
				throw new ConnectorIOException(
						LocalPathResolver.CONNECTOR_TYPE,
						"Target changed while creating folder: " + path.value(),
						ex);
			}
			return toFolderItem(path, racedAttrs);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to create folder: " + path.value(),
					ex);
		}

		BasicFileAttributes createdAttrs = readTargetAttributes(target, path);
		if (createdAttrs == null) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to inspect created folder: " + path.value());
		}
		return toFolderItem(path, createdAttrs);
	}

	private static FolderItem toFolderItem(StoragePath path, BasicFileAttributes attrs) {
		if (!attrs.isDirectory()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Path exists and is not a directory: " + path.value());
		}
		return (FolderItem) toStorageItem(path, attrs).orElseThrow(() -> new ConnectorIOException(
				LocalPathResolver.CONNECTOR_TYPE,
				"Failed to map folder item: " + path.value()));
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p><strong>Local FS Behavior:</strong>
	 * <ul>
	 *   <li>Null arguments are rejected with {@link NullPointerException}. The source ID must be
	 *       the root sentinel {@code "/"} or a canonical logical {@link StoragePath} value;
	 *       malformed and non-canonical IDs fail with {@link ConnectorIOException}. Moving the
	 *       configured root or moving any item to the root path is rejected with
	 *       {@link ConnectorIOException}.</li>
	 *   <li>Regular files, empty folders, and non-empty folders are supported. Missing sources
	 *       fail with {@link ItemNotFoundException}; unsupported special filesystem entries
	 *       (sockets, FIFOs, device files) fail with {@link ConnectorIOException}.</li>
	 *   <li>Source and destination paths resolve through {@link LocalPathResolver}. External or
	 *       broken symbolic links fail with {@link ConnectorIOException}. A source whose final
	 *       component is a symbolic link is rejected rather than moving its resolved target.
	 *       Internal destination symbolic links follow the same semantics as {@link #writeFile}:
	 *       the link resolves to its in-root target, the link itself is preserved, and the
	 *       returned item keeps the logical destination path and ID.</li>
	 *   <li>The destination parent must already exist: a missing parent fails with
	 *       {@link ItemNotFoundException}, a non-directory parent fails with
	 *       {@link ConnectorIOException}, and parent directories are never created. Moving a
	 *       folder into itself or any resolved descendant fails with
	 *       {@link ConnectorIOException}.</li>
	 *   <li>A move whose resolved source and destination paths are the same throws
	 *       {@link ItemAlreadyExistsException} for {@link WriteMode#CREATE_ONLY}; for
	 *       {@link WriteMode#OVERWRITE} it is a no-op returning the mapped item using the
	 *       requested logical destination path.</li>
	 *   <li>{@link WriteMode#CREATE_ONLY} rejects an existing destination with
	 *       {@link ItemAlreadyExistsException} before moving and invokes the move operation
	 *       without {@link StandardCopyOption#ATOMIC_MOVE} or
	 *       {@link StandardCopyOption#REPLACE_EXISTING}. A concurrent
	 *       {@link FileAlreadyExistsException} is mapped to {@link ItemAlreadyExistsException}
	 *       and leaves the source untouched.</li>
	 *   <li>{@link WriteMode#OVERWRITE} allows absent destinations and replacing an existing
	 *       regular file with a regular file. Existing destination folders, including empty
	 *       folders, and incompatible source/destination types fail with
	 *       {@link ConnectorIOException} before mutation. Replacement first attempts
	 *       {@link StandardCopyOption#ATOMIC_MOVE} with
	 *       {@link StandardCopyOption#REPLACE_EXISTING} and falls back to non-atomic
	 *       {@link StandardCopyOption#REPLACE_EXISTING} only when the provider reports atomic
	 *       moves as unsupported ({@link AtomicMoveNotSupportedException} or
	 *       {@link UnsupportedOperationException}). Other I/O failures do not trigger fallback
	 *       and are mapped to {@link ConnectorIOException}.</li>
	 *   <li>The returned {@link StorageItem} is mapped from the destination filesystem
	 *       attributes and uses the requested logical {@link StoragePath} and its derived
	 *       {@link ItemId}. Metadata remains path-derived and is consistent with later
	 *       {@link #list}, {@link #findByPath}, and {@link #findById} calls.</li>
	 *   <li>Remaining limitations: {@link LocalPathResolver} resolution, type/conflict checks,
	 *       and the move operation are not atomic together, so the documented path-resolution
	 *       TOCTOU window also applies to move. Non-atomic fallback and cross-filesystem
	 *       copy/delete behavior may fail after partial completion, leaving source or
	 *       destination state provider-dependent; a failure reading attributes after a
	 *       successful move cannot roll the move back.</li>
	 * </ul>
	 */
	@Override
	public StorageItem move(ItemId id, StoragePath targetPath, WriteMode overwriteMode) {
		Objects.requireNonNull(id, "id must not be null");
		Objects.requireNonNull(targetPath, "targetPath must not be null");
		Objects.requireNonNull(overwriteMode, "overwriteMode must not be null");

		StoragePath sourcePath = parseItemId(id);
		if (sourcePath.isRoot()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Cannot move the configured root directory");
		}
		if (targetPath.isRoot()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Cannot move an item to the configured root directory");
		}

		Path source = pathResolver.resolve(sourcePath);
		rejectSymbolicLinkSource(sourcePath);
		BasicFileAttributes sourceAttrs = readSourceAttributes(source, sourcePath);
		validateMoveSourceType(sourceAttrs, sourcePath);

		Path target = pathResolver.resolve(targetPath);
		if (source.equals(target)) {
			if (overwriteMode == WriteMode.CREATE_ONLY) {
				throw new ItemAlreadyExistsException(
						LocalPathResolver.CONNECTOR_TYPE,
						"Target already exists: " + targetPath.value());
			}
			return mapMovedItem(targetPath, sourceAttrs);
		}

		if (sourceAttrs.isDirectory() && target.startsWith(source)) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Cannot move a folder into itself or a descendant: " + targetPath.value());
		}

		Path parent = target.getParent();
		if (parent == null) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Target path has no parent directory: " + targetPath.value());
		}
		validateParentDirectory(parent, targetPath);

		BasicFileAttributes targetAttrs = readTargetAttributes(target, targetPath);
		if (targetAttrs != null) {
			if (overwriteMode == WriteMode.CREATE_ONLY) {
				throw new ItemAlreadyExistsException(
						LocalPathResolver.CONNECTOR_TYPE,
						"Target already exists: " + targetPath.value());
			}
			validateMoveOverwriteTarget(sourceAttrs, targetAttrs, targetPath);
		}

		if (overwriteMode == WriteMode.CREATE_ONLY) {
			moveCreateOnly(source, target, targetPath);
		} else {
			moveOverwrite(source, target, targetPath);
		}

		BasicFileAttributes movedAttrs;
		try {
			movedAttrs = Files.readAttributes(
					target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to inspect moved item: " + targetPath.value(),
					ex);
		}
		return mapMovedItem(targetPath, movedAttrs);
	}

	private void rejectSymbolicLinkSource(StoragePath sourcePath) {
		StoragePath parentPath = sourcePath.parent().orElseThrow();
		Path logicalParent = pathResolver.resolve(parentPath);
		Path sourceEntry = logicalParent.resolve(sourcePath.name());
		if (Files.isSymbolicLink(sourceEntry)) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Cannot move a symbolic link source: " + sourcePath.value());
		}
	}

	private static BasicFileAttributes readSourceAttributes(Path source, StoragePath sourcePath) {
		try {
			return Files.readAttributes(
					source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		} catch (NoSuchFileException ex) {
			throw new ItemNotFoundException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Source item does not exist: " + sourcePath.value(),
					ex);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to inspect source item: " + sourcePath.value(),
					ex);
		}
	}

	private static void validateMoveSourceType(
			BasicFileAttributes sourceAttrs, StoragePath sourcePath) {
		if (!sourceAttrs.isRegularFile() && !sourceAttrs.isDirectory()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Source is not a movable file or folder: " + sourcePath.value());
		}
	}

	private static void validateMoveOverwriteTarget(
			BasicFileAttributes sourceAttrs,
			BasicFileAttributes targetAttrs,
			StoragePath targetPath) {
		if (sourceAttrs.isDirectory() && targetAttrs.isDirectory()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Cannot overwrite an existing folder: " + targetPath.value());
		}
		if (!sourceAttrs.isRegularFile() || !targetAttrs.isRegularFile()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Incompatible source and destination types for: " + targetPath.value());
		}
	}

	private void moveCreateOnly(Path source, Path target, StoragePath targetPath) {
		try {
			moveOperation.move(source, target);
		} catch (FileAlreadyExistsException ex) {
			throw new ItemAlreadyExistsException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Target already exists: " + targetPath.value(),
					ex);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to move item to: " + targetPath.value(),
					ex);
		}
	}

	private void moveOverwrite(Path source, Path target, StoragePath targetPath) {
		try {
			try {
				moveOperation.move(
						source,
						target,
						StandardCopyOption.ATOMIC_MOVE,
						StandardCopyOption.REPLACE_EXISTING);
			} catch (AtomicMoveNotSupportedException | UnsupportedOperationException atomicFailure) {
				try {
					moveOperation.move(source, target, StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException | RuntimeException fallbackFailure) {
					if ((Throwable) fallbackFailure != (Throwable) atomicFailure) {
						fallbackFailure.addSuppressed(atomicFailure);
					}
					throw fallbackFailure;
				}
			}
		} catch (IOException | UnsupportedOperationException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to move item to: " + targetPath.value(),
					ex);
		}
	}

	private static StorageItem mapMovedItem(
			StoragePath targetPath, BasicFileAttributes attrs) {
		return toStorageItem(targetPath, attrs).orElseThrow(() -> new ConnectorIOException(
				LocalPathResolver.CONNECTOR_TYPE,
				"Moved destination is not a file or folder: " + targetPath.value()));
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p><strong>Local FS Behavior:</strong>
	 * <ul>
	 *   <li>{@link ConnectorCapability#UPDATE_METADATA} is not supported. This method always
	 *       throws {@link UnsupportedCapabilityException} with that capability and does not read
	 *       or modify the filesystem.</li>
	 * </ul>
	 */
	@Override
	public FileItem updateMetadata(ItemId id, MetadataUpdate update) {
		throw new UnsupportedCapabilityException(
				LocalPathResolver.CONNECTOR_TYPE,
				ConnectorCapability.UPDATE_METADATA);
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p><strong>Local FS Behavior:</strong>
	 * <ul>
	 *   <li>Null {@code id} is rejected with {@link NullPointerException}. The ID must be the root
	 *       sentinel {@code "/"} or a canonical logical {@link StoragePath} value; malformed and
	 *       non-canonical IDs fail with {@link ConnectorIOException}. Deleting the configured root
	 *       is rejected with {@link ConnectorIOException} using both the logical root check and a
	 *       resolved-path containment check.</li>
	 *   <li>Only the logical parent is resolved through {@link LocalPathResolver}; the final entry
	 *       is inspected with {@link LinkOption#NOFOLLOW_LINKS} and is never resolved through a
	 *       symbolic link. Missing items fail with {@link ItemNotFoundException}; paths traversing
	 *       a non-directory ancestor fail with {@link ConnectorIOException}; other attribute-read
	 *       failures fail with {@link ConnectorIOException}.</li>
	 *   <li>If the final component is a symbolic link (internal, external, or broken), only the
	 *       link entry itself is deleted with {@code Files.delete(entry)}; its target is never
	 *       followed or deleted, and {@code recursive} does not cause traversal. Link races that
	 *       disappear map to {@link ItemNotFoundException}; other I/O failures map to
	 *       {@link ConnectorIOException}.</li>
	 *   <li>Regular files are deleted while ignoring {@code recursive}. An empty folder is deleted
	 *       with {@code recursive == false}; a non-empty folder fails with
	 *       {@link ConnectorIOException}. Top-level unsupported special filesystem entries
	 *       (sockets, FIFOs, device files) fail with {@link ConnectorIOException}.</li>
	 *   <li>For a real folder with {@code recursive == true}, the connector checks
	 *       {@link ConnectorCapability#RECURSIVE_DELETE} and removes the tree using
	 *       {@link Files#walkFileTree} without {@link FileVisitOption#FOLLOW_LINKS}. Nested
	 *       symbolic links are unlinked as entries without following or deleting their targets;
	 *       nested unsupported special entries are also removed as entries. Missing children
	 *       removed concurrently during traversal are treated as already deleted; disappearance
	 *       of the requested root maps to {@link ItemNotFoundException}.</li>
	 *   <li>Recursive deletion is non-atomic and cannot be rolled back. A failure partway through
	 *       traversal may leave a partially deleted tree and maps to
	 *       {@link ConnectorIOException}, except that {@link NoSuchFileException} races for the
	 *       requested root map to {@link ItemNotFoundException}. The path-resolution TOCTOU
	 *       limitation documented by {@link LocalPathResolver} applies.</li>
	 * </ul>
	 */
	@Override
	public void delete(ItemId id, boolean recursive) {
		Objects.requireNonNull(id, "id must not be null");
		StoragePath path = parseItemId(id);
		if (path.isRoot()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Cannot delete the configured root directory");
		}

		StoragePath parentPath = path.parent().orElseThrow();
		Path parent = pathResolver.resolve(parentPath);
		Path entry = parent.resolve(path.name()).normalize();
		Path rootDirectory = pathResolver.rootDirectory();
		if (entry.equals(rootDirectory) || !entry.startsWith(rootDirectory)) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Resolved delete path is not a deletable item within the root: " + path.value());
		}

		BasicFileAttributes attrs;
		try {
			attrs = Files.readAttributes(
					entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		} catch (NoSuchFileException ex) {
			if (hasNonDirectoryAncestor(entry)) {
				throw new ConnectorIOException(
						LocalPathResolver.CONNECTOR_TYPE,
						"Path traverses a non-directory entry: " + path.value(),
						ex);
			}
			throw new ItemNotFoundException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Item does not exist: " + path.value(),
					ex);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to inspect item for deletion: " + path.value(),
					ex);
		}

		if (attrs.isSymbolicLink()) {
			deleteSingleEntry(entry, path);
			return;
		}
		if (attrs.isRegularFile()) {
			deleteSingleEntry(entry, path);
			return;
		}
		if (attrs.isDirectory()) {
			if (!recursive) {
				deleteSingleEntry(entry, path);
				return;
			}
			if (!CAPABILITIES.supports(ConnectorCapability.RECURSIVE_DELETE)) {
				throw new UnsupportedCapabilityException(
						LocalPathResolver.CONNECTOR_TYPE,
						ConnectorCapability.RECURSIVE_DELETE);
			}
			deleteRecursively(entry, path);
			return;
		}
		throw new ConnectorIOException(
				LocalPathResolver.CONNECTOR_TYPE,
				"Item is not a regular file or folder: " + path.value());
	}

	private static void deleteSingleEntry(Path entry, StoragePath path) {
		try {
			Files.delete(entry);
		} catch (NoSuchFileException ex) {
			throw new ItemNotFoundException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Item does not exist: " + path.value(),
					ex);
		} catch (DirectoryNotEmptyException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Folder is not empty: " + path.value(),
					ex);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to delete item: " + path.value(),
					ex);
		}
	}

	private static void deleteRecursively(Path root, StoragePath path) {
		try {
			Files.walkFileTree(
					root,
					EnumSet.noneOf(FileVisitOption.class),
					Integer.MAX_VALUE,
					new SimpleFileVisitor<Path>() {
						@Override
						public FileVisitResult visitFile(
								Path file, BasicFileAttributes attrs) throws IOException {
							deleteRecursiveEntry(file, root);
							return FileVisitResult.CONTINUE;
						}

						@Override
						public FileVisitResult visitFileFailed(Path file, IOException exc)
								throws IOException {
							if (exc instanceof NoSuchFileException && !file.equals(root)) {
								return FileVisitResult.CONTINUE;
							}
							throw exc;
						}

						@Override
						public FileVisitResult postVisitDirectory(Path dir, IOException exc)
								throws IOException {
							if (exc instanceof NoSuchFileException && !dir.equals(root)) {
								return FileVisitResult.CONTINUE;
							}
							if (exc != null) {
								throw exc;
							}
							deleteRecursiveEntry(dir, root);
							return FileVisitResult.CONTINUE;
						}
					});
		} catch (NoSuchFileException ex) {
			throw new ItemNotFoundException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Item does not exist: " + path.value(),
					ex);
		} catch (DirectoryNotEmptyException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Folder changed during recursive deletion: " + path.value(),
					ex);
		} catch (IOException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Failed to delete item recursively: " + path.value(),
					ex);
		}
	}

	private static void deleteRecursiveEntry(Path entry, Path root) throws IOException {
		try {
			Files.delete(entry);
		} catch (NoSuchFileException ex) {
			if (entry.equals(root)) {
				throw ex;
			}
			// A child entry disappeared concurrently; treat it as already deleted.
		}
	}
}
