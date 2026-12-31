package com.pettagam.connector.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pettagam.core.exception.ConnectorIOException;
import com.pettagam.core.model.FileItem;
import com.pettagam.core.model.FileMetadata;
import com.pettagam.core.model.FolderItem;
import com.pettagam.core.model.ItemId;
import com.pettagam.core.model.ItemType;
import com.pettagam.core.model.PageRequest;
import com.pettagam.core.model.PageResponse;
import com.pettagam.core.model.StorageItem;
import com.pettagam.core.model.StoragePath;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class LocalFindTest {

	@TempDir
	Path tempDir;

	@Test
	void findsRegularFilesAndNestedFoldersByPathAndId() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path nested = Files.createDirectories(root.resolve("docs/2026"));
		String content = "Pettagam lookup test\n";
		Path file = Files.writeString(nested.resolve("note.txt"), content, StandardCharsets.UTF_8);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		StoragePath filePath = StoragePath.of("docs/2026/note.txt");
		FileItem fileByPath = (FileItem) connector.findByPath(filePath).orElseThrow();
		assertEquals(new ItemId("docs/2026/note.txt"), fileByPath.id());
		assertEquals(filePath, fileByPath.path());
		assertEquals("note.txt", fileByPath.name());
		assertEquals(ItemType.FILE, fileByPath.type());
		FileMetadata metadata = fileByPath.metadata();
		assertEquals(Optional.of((long) content.getBytes(StandardCharsets.UTF_8).length),
				metadata.sizeBytes());
		assertTrue(metadata.createdAt().isPresent());
		assertTrue(metadata.lastModifiedAt().isPresent());
		assertTrue(metadata.contentType().isEmpty());
		assertTrue(metadata.eTag().isEmpty());
		assertTrue(metadata.checksum().isEmpty());
		assertTrue(metadata.customMetadata().isEmpty());

		BasicFileAttributes fileAttrs = Files.readAttributes(
				file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		assertEquals(Optional.of(fileAttrs.lastModifiedTime().toInstant()),
				metadata.lastModifiedAt());
		Optional<Instant> expectedCreated = fileAttrs.creationTime() != null
				? Optional.of(fileAttrs.creationTime().toInstant())
				: Optional.empty();
		assertEquals(expectedCreated, metadata.createdAt());

		StorageItem fileById = connector.findById(new ItemId(filePath.value())).orElseThrow();
		assertEquals(fileByPath, fileById);

		StoragePath folderPath = StoragePath.of("docs/2026");
		FolderItem folderByPath = (FolderItem) connector.findByPath(folderPath).orElseThrow();
		assertEquals(new ItemId("docs/2026"), folderByPath.id());
		assertEquals(folderPath, folderByPath.path());
		assertEquals("2026", folderByPath.name());
		assertEquals(ItemType.FOLDER, folderByPath.type());
		assertTrue(folderByPath.lastModifiedAt().isPresent());
		assertTrue(folderByPath.customMetadata().isEmpty());
		BasicFileAttributes folderAttrs = Files.readAttributes(
				nested, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		assertEquals(Optional.of(folderAttrs.lastModifiedTime().toInstant()),
				folderByPath.lastModifiedAt());

		StorageItem folderById = connector.findById(new ItemId(folderPath.value())).orElseThrow();
		assertEquals(folderByPath, folderById);
	}

	@Test
	void findsRootAsFolderAndRoundTripsRootIdSentinel() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("alpha.txt"), "a");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		FolderItem rootByPath = (FolderItem) connector.findByPath(StoragePath.ROOT).orElseThrow();
		assertEquals(new ItemId("/"), rootByPath.id());
		assertEquals(StoragePath.ROOT, rootByPath.path());
		assertEquals("", rootByPath.name());
		assertEquals(ItemType.FOLDER, rootByPath.type());
		assertTrue(rootByPath.lastModifiedAt().isPresent());
		assertTrue(rootByPath.customMetadata().isEmpty());

		FolderItem rootById = (FolderItem) connector.findById(new ItemId("/")).orElseThrow();
		assertEquals(rootByPath, rootById);

		StorageItem listed = connector.list(StoragePath.ROOT, PageRequest.first(10))
				.items()
				.getFirst();
		assertEquals(new ItemId("alpha.txt"), listed.id());
		assertEquals(listed, connector.findById(listed.id()).orElseThrow());
	}

	@Test
	void returnsEmptyForMissingPathsAndIds() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertTrue(connector.findByPath(StoragePath.of("missing.txt")).isEmpty());
		assertTrue(connector.findByPath(StoragePath.of("missing-dir")).isEmpty());
		assertTrue(connector.findByPath(StoragePath.of("missing-dir/missing.txt")).isEmpty());
		assertTrue(connector.findById(new ItemId("missing.txt")).isEmpty());
		assertTrue(connector.findById(new ItemId("missing-dir")).isEmpty());
		assertTrue(connector.findById(new ItemId("missing-dir/missing.txt")).isEmpty());
	}

	@Test
	void findMatchesListForEveryListedItem() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("alpha.txt"), "hello");
		Files.createDirectory(root.resolve("empty"));
		Path docs = Files.createDirectory(root.resolve("docs"));
		Files.writeString(docs.resolve("nested.txt"), "inside docs");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		PageResponse<StorageItem> rootPage = connector.list(StoragePath.ROOT, PageRequest.first(10));
		for (StorageItem item : rootPage.items()) {
			assertEquals(Optional.of(item), connector.findByPath(item.path()));
			assertEquals(Optional.of(item), connector.findById(item.id()));
		}

		PageResponse<StorageItem> docsPage = connector.list(
				StoragePath.of("docs"), PageRequest.first(10));
		for (StorageItem item : docsPage.items()) {
			assertEquals(Optional.of(item), connector.findByPath(item.path()));
			assertEquals(Optional.of(item), connector.findById(item.id()));
		}
	}

	@Test
	void rejectsNullArguments() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(NullPointerException.class, () -> connector.findByPath(null));
		assertThrows(NullPointerException.class, () -> connector.findById(null));
	}

	@Test
	void rejectsMalformedItemIds() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(tempDir.resolve("outside.txt"), "secret");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class,
				() -> connector.findById(new ItemId("../outside.txt")));
		assertThrows(ConnectorIOException.class,
				() -> connector.findById(new ItemId("docs/../../outside.txt")));
		assertThrows(ConnectorIOException.class,
				() -> connector.findById(new ItemId("bad//name.txt")));
		assertThrows(ConnectorIOException.class, () -> connector.findById(new ItemId(".")));
	}

	@Test
	void rejectsNoncanonicalItemIds() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.createDirectory(root.resolve("docs"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class,
				() -> connector.findById(new ItemId("///")));
		assertThrows(ConnectorIOException.class,
				() -> connector.findById(new ItemId("/docs/")));
		assertThrows(ConnectorIOException.class,
				() -> connector.readFile(new ItemId("///")));
		assertThrows(ConnectorIOException.class,
				() -> connector.readFile(new ItemId("/docs/")));
	}

	@Test
	void findsInternalSymbolicLinksUsingLogicalPaths() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path realDir = Files.createDirectory(root.resolve("real-dir"));
		Path realFile = Files.writeString(realDir.resolve("data.txt"), "linked data");
		createSymbolicLinkOrSkip(root.resolve("alias.txt"), realFile);
		createSymbolicLinkOrSkip(root.resolve("alias-dir"), realDir);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		StoragePath aliasFilePath = StoragePath.of("alias.txt");
		FileItem aliasFile = (FileItem) connector.findByPath(aliasFilePath).orElseThrow();
		assertEquals(new ItemId("alias.txt"), aliasFile.id());
		assertEquals(aliasFilePath, aliasFile.path());
		assertEquals("alias.txt", aliasFile.name());
		assertEquals(Optional.of((long) "linked data".length()), aliasFile.metadata().sizeBytes());
		assertEquals(aliasFile, connector.findById(new ItemId("alias.txt")).orElseThrow());
		assertEquals(
				new ItemId("real-dir/data.txt"),
				connector.findById(new ItemId("real-dir/data.txt")).orElseThrow().id());
		assertEquals(
				((FileItem) connector.findByPath(StoragePath.of("real-dir/data.txt")).orElseThrow())
						.metadata(),
				aliasFile.metadata());

		StoragePath aliasDirPath = StoragePath.of("alias-dir");
		FolderItem aliasDir = (FolderItem) connector.findByPath(aliasDirPath).orElseThrow();
		assertEquals(new ItemId("alias-dir"), aliasDir.id());
		assertEquals(aliasDirPath, aliasDir.path());
		assertEquals("alias-dir", aliasDir.name());
		assertEquals(ItemType.FOLDER, aliasDir.type());
		assertEquals(aliasDir, connector.findById(new ItemId("alias-dir")).orElseThrow());

		StoragePath nestedAliasPath = StoragePath.of("alias-dir/data.txt");
		FileItem nested = (FileItem) connector.findByPath(nestedAliasPath).orElseThrow();
		assertEquals(new ItemId("alias-dir/data.txt"), nested.id());
		assertEquals(nestedAliasPath, nested.path());
		assertEquals("data.txt", nested.name());
		assertEquals(aliasFile.metadata(), nested.metadata());
		assertEquals(nested, connector.findById(new ItemId("alias-dir/data.txt")).orElseThrow());
	}

	@Test
	void rejectsExternalAndBrokenSymbolicLinks() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path outsideDir = Files.createDirectory(tempDir.resolve("outside"));
		Path outsideFile = Files.writeString(outsideDir.resolve("secret.txt"), "secret");
		createSymbolicLinkOrSkip(root.resolve("escape.txt"), outsideFile);
		createSymbolicLinkOrSkip(root.resolve("escape-dir"), outsideDir);
		createSymbolicLinkOrSkip(root.resolve("broken.txt"), root.resolve("missing-target.txt"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class,
				() -> connector.findByPath(StoragePath.of("escape.txt")));
		assertThrows(ConnectorIOException.class,
				() -> connector.findById(new ItemId("escape.txt")));
		assertThrows(ConnectorIOException.class,
				() -> connector.findByPath(StoragePath.of("escape-dir")));
		assertThrows(ConnectorIOException.class,
				() -> connector.findByPath(StoragePath.of("escape-dir/secret.txt")));
		assertThrows(ConnectorIOException.class,
				() -> connector.findById(new ItemId("escape-dir/secret.txt")));
		assertThrows(ConnectorIOException.class,
				() -> connector.findByPath(StoragePath.of("broken.txt")));
		assertThrows(ConnectorIOException.class,
				() -> connector.findById(new ItemId("broken.txt")));
	}

	@Test
	void rejectsPathTraversingRegularFile() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("file.txt"), "content");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class,
				() -> connector.findByPath(StoragePath.of("file.txt/child")));
		assertThrows(ConnectorIOException.class,
				() -> connector.findById(new ItemId("file.txt/child")));
		assertThrows(ConnectorIOException.class,
				() -> connector.findById(new ItemId("file.txt/child/grandchild")));
	}

	@Test
	@EnabledOnOs({OS.LINUX, OS.MAC})
	void returnsEmptyForUnsupportedSpecialEntries() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path socketPath = root.resolve("socket");
		try (ServerSocketChannel server = openUnixSocketOrSkip(socketPath)) {
			LocalStorageConnector connector = new LocalStorageConnector(root);

			assertTrue(connector.findByPath(StoragePath.of("socket")).isEmpty());
			assertTrue(connector.findById(new ItemId("socket")).isEmpty());
		}
	}

	private static void createSymbolicLinkOrSkip(Path link, Path target) throws IOException {
		createSymbolicLinkOrSkip(link, target, Files::createSymbolicLink);
	}

	private static void createSymbolicLinkOrSkip(
			Path link, Path target, SymlinkCreator creator) throws IOException {
		try {
			creator.create(link, target);
		} catch (UnsupportedOperationException ex) {
			Assumptions.assumeTrue(
					false, "File system provider does not support symbolic links: " + ex.getMessage());
		} catch (IOException ex) {
			if (!isSymlinkCreationUnavailable(ex)) {
				throw ex;
			}
			Assumptions.assumeTrue(
					false, "OS/user does not permit creating symbolic links: " + ex.getMessage());
		}
	}

	private static boolean isSymlinkCreationUnavailable(IOException ex) {
		if (!(ex instanceof FileSystemException fsEx)) {
			return false;
		}
		String reason = fsEx.getReason() != null ? fsEx.getReason() : fsEx.getMessage();
		if (reason == null) {
			return false;
		}
		String normalized = reason.toLowerCase(Locale.ROOT);
		return normalized.contains("required privilege is not held")
				|| normalized.contains("operation not permitted")
				|| normalized.contains("operation not supported")
				|| normalized.contains("request is not supported")
				|| normalized.contains("function not implemented")
				|| normalized.contains("incorrect function");
	}

	@FunctionalInterface
	private interface SymlinkCreator {
		void create(Path link, Path target) throws IOException;
	}

	private static ServerSocketChannel openUnixSocketOrSkip(Path socketPath) throws IOException {
		ServerSocketChannel server = null;
		try {
			server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
			server.bind(UnixDomainSocketAddress.of(socketPath));
			return server;
		} catch (UnsupportedOperationException ex) {
			closeOnSetupFailure(server, ex);
			Assumptions.assumeTrue(
					false, "Unix domain sockets are not supported: " + ex.getMessage());
			return null;
		} catch (IOException ex) {
			closeOnSetupFailure(server, ex);
			if (!isUnixDomainSocketUnavailable(ex)) {
				throw ex;
			}
			Assumptions.assumeTrue(
					false, "Unix domain sockets are not available: " + ex.getMessage());
			return null;
		}
	}

	private static void closeOnSetupFailure(ServerSocketChannel server, Throwable failure) {
		if (server == null) {
			return;
		}
		try {
			server.close();
		} catch (IOException closeEx) {
			failure.addSuppressed(closeEx);
		}
	}

	private static boolean isUnixDomainSocketUnavailable(IOException ex) {
		String detail = ex instanceof FileSystemException fsEx && fsEx.getReason() != null
				? fsEx.getReason()
				: ex.getMessage();
		if (detail == null) {
			return false;
		}
		String normalized = detail.toLowerCase(Locale.ROOT);
		return normalized.contains("required privilege is not held")
				|| normalized.contains("operation not permitted")
				|| normalized.contains("permission denied")
				|| normalized.contains("access denied")
				|| normalized.contains("operation not supported")
				|| normalized.contains("address family not supported")
				|| normalized.contains("protocol not supported")
				|| normalized.contains("protocol family unavailable")
				|| normalized.contains("socket type not supported")
				|| normalized.contains("function not implemented")
				|| normalized.contains("incorrect function");
	}
}
