package com.pettagam.connector.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pettagam.core.exception.ConnectorIOException;
import com.pettagam.core.exception.ItemNotFoundException;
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
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class LocalCreateFolderTest {

	@TempDir
	Path tempDir;

	@Test
	void createsEmptyFoldersAndMakesThemDiscoverable() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		FolderItem docs = connector.createFolder(StoragePath.of("docs"));
		assertTrue(Files.isDirectory(root.resolve("docs"), LinkOption.NOFOLLOW_LINKS));
		assertEquals(new ItemId("docs"), docs.id());
		assertEquals(StoragePath.of("docs"), docs.path());
		assertEquals("docs", docs.name());
		assertEquals(ItemType.FOLDER, docs.type());
		assertTrue(docs.lastModifiedAt().isPresent());
		assertTrue(docs.customMetadata().isEmpty());
		assertEquals(
				Optional.of(Files.readAttributes(
						root.resolve("docs"), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS)
						.lastModifiedTime().toInstant()),
				docs.lastModifiedAt());
		assertTrue(connector.list(StoragePath.of("docs"), PageRequest.first(10)).items().isEmpty());

		FolderItem empty = connector.createFolder(StoragePath.of("empty"));
		PageResponse<StorageItem> rootPage = connector.list(StoragePath.ROOT, PageRequest.first(10));
		assertEquals(List.of(docs, empty), rootPage.items());

		StoragePath nestedPath = StoragePath.of("docs/2026");
		FolderItem nested = connector.createFolder(nestedPath);
		assertTrue(Files.isDirectory(root.resolve("docs/2026"), LinkOption.NOFOLLOW_LINKS));
		assertEquals(new ItemId("docs/2026"), nested.id());
		assertEquals(nestedPath, nested.path());
		assertEquals("2026", nested.name());
		assertEquals(ItemType.FOLDER, nested.type());
		assertTrue(nested.lastModifiedAt().isPresent());
		assertTrue(nested.customMetadata().isEmpty());
		assertEquals(nested, connector.findByPath(nestedPath).orElseThrow());
		assertEquals(nested, connector.findById(new ItemId("docs/2026")).orElseThrow());
		assertEquals(
				List.of(nested),
				connector.list(StoragePath.of("docs"), PageRequest.first(10)).items());
	}

	@Test
	void rootFolderCreationIsIdempotent() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		FolderItem first = connector.createFolder(StoragePath.ROOT);
		assertEquals(new ItemId("/"), first.id());
		assertEquals(StoragePath.ROOT, first.path());
		assertEquals("", first.name());
		assertEquals(ItemType.FOLDER, first.type());
		assertTrue(first.lastModifiedAt().isPresent());
		assertTrue(first.customMetadata().isEmpty());

		assertEquals(first, connector.createFolder(StoragePath.ROOT));
		assertEquals(first, connector.findByPath(StoragePath.ROOT).orElseThrow());
		assertEquals(first, connector.findById(new ItemId("/")).orElseThrow());
	}

	@Test
	void existingFolderCreationIsIdempotent() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path existing = Files.createDirectory(root.resolve("existing"));
		Files.writeString(existing.resolve("keep.txt"), "keep");
		BasicFileAttributes before = Files.readAttributes(
				existing, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		FolderItem first = connector.createFolder(StoragePath.of("existing"));
		assertEquals(new ItemId("existing"), first.id());
		assertEquals(StoragePath.of("existing"), first.path());
		assertEquals("existing", first.name());
		assertEquals(
				Optional.of(before.lastModifiedTime().toInstant()),
				first.lastModifiedAt());
		assertEquals("keep", Files.readString(existing.resolve("keep.txt")));

		FolderItem second = connector.createFolder(StoragePath.of("existing"));
		assertEquals(first, second);
		BasicFileAttributes after = Files.readAttributes(
				existing, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		assertEquals(before.lastModifiedTime(), after.lastModifiedTime());
		assertEquals("keep", Files.readString(existing.resolve("keep.txt")));
	}

	@Test
	void rejectsExistingRegularFile() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path file = Files.writeString(root.resolve("file.txt"), "keep");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class,
				() -> connector.createFolder(StoragePath.of("file.txt")));
		assertTrue(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS));
		assertEquals("keep", Files.readString(file));
	}

	@Test
	void rejectsMissingParentWithoutCreatingDirectories() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ItemNotFoundException.class,
				() -> connector.createFolder(StoragePath.of("missing/child")));
		assertThrows(ItemNotFoundException.class,
				() -> connector.createFolder(StoragePath.of("missing/deeper/child")));
		assertFalse(Files.exists(root.resolve("missing"), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	void rejectsParentThatIsRegularFile() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path file = Files.writeString(root.resolve("file.txt"), "content");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class,
				() -> connector.createFolder(StoragePath.of("file.txt/child")));
		assertFalse(Files.exists(root.resolve("file.txt/child"), LinkOption.NOFOLLOW_LINKS));
		assertEquals("content", Files.readString(file));
	}

	@Test
	void rejectsNullAndInvalidPaths() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(NullPointerException.class, () -> connector.createFolder(null));
		assertThrows(ConnectorIOException.class,
				() -> connector.createFolder(StoragePath.of("bad\0name")));
	}

	@Test
	void createsFoldersWithSpacesAndUnicodeNames() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		connector.createFolder(StoragePath.of(" dir with spaces"));
		StoragePath unicodePath = StoragePath.of(" dir with spaces/பெட்டகம்");
		FolderItem unicode = connector.createFolder(unicodePath);

		assertTrue(Files.isDirectory(
				root.resolve(" dir with spaces").resolve("பெட்டகம்"),
				LinkOption.NOFOLLOW_LINKS));
		assertEquals(new ItemId(unicodePath.value()), unicode.id());
		assertEquals(unicodePath, unicode.path());
		assertEquals("பெட்டகம்", unicode.name());
		assertEquals(unicode, connector.findById(new ItemId(unicodePath.value())).orElseThrow());
	}

	@Test
	void createsFolderThroughInternalSymbolicLinkParent() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path realDir = Files.createDirectory(root.resolve("real-dir"));
		createSymbolicLinkOrSkip(root.resolve("alias-dir"), realDir);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		StoragePath nestedPath = StoragePath.of("alias-dir/new-folder");
		FolderItem created = connector.createFolder(nestedPath);

		assertTrue(Files.isDirectory(realDir.resolve("new-folder"), LinkOption.NOFOLLOW_LINKS));
		assertEquals(new ItemId("alias-dir/new-folder"), created.id());
		assertEquals(nestedPath, created.path());
		assertEquals("new-folder", created.name());
		assertEquals(ItemType.FOLDER, created.type());
		assertEquals(created, connector.findByPath(nestedPath).orElseThrow());
		assertEquals(created, connector.findById(new ItemId("alias-dir/new-folder")).orElseThrow());

		FolderItem aliasDir = connector.createFolder(StoragePath.of("alias-dir"));
		assertEquals(new ItemId("alias-dir"), aliasDir.id());
		assertEquals(StoragePath.of("alias-dir"), aliasDir.path());
		assertEquals("alias-dir", aliasDir.name());
		assertEquals(ItemType.FOLDER, aliasDir.type());
	}

	@Test
	void rejectsExternalAndBrokenSymbolicLinksWithoutCreatingTargets() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path outsideDir = Files.createDirectory(tempDir.resolve("outside"));
		createSymbolicLinkOrSkip(root.resolve("escape-dir"), outsideDir);
		createSymbolicLinkOrSkip(root.resolve("broken"), root.resolve("missing-target"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class,
				() -> connector.createFolder(StoragePath.of("escape-dir")));
		assertThrows(ConnectorIOException.class,
				() -> connector.createFolder(StoragePath.of("escape-dir/new-folder")));
		assertThrows(ConnectorIOException.class,
				() -> connector.createFolder(StoragePath.of("broken")));
		assertThrows(ConnectorIOException.class,
				() -> connector.createFolder(StoragePath.of("broken/child")));
		assertFalse(Files.exists(outsideDir.resolve("new-folder"), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	@EnabledOnOs({OS.LINUX, OS.MAC})
	void rejectsUnsupportedSpecialEntryAtTarget() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path socketPath = root.resolve("socket");
		try (ServerSocketChannel server = openUnixSocketOrSkip(socketPath)) {
			LocalStorageConnector connector = new LocalStorageConnector(root);

			assertThrows(ConnectorIOException.class,
					() -> connector.createFolder(StoragePath.of("socket")));
			assertTrue(Files.exists(socketPath, LinkOption.NOFOLLOW_LINKS));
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
