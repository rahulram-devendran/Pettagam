package com.pettagam.connector.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pettagam.core.exception.ConnectorIOException;
import com.pettagam.core.exception.ItemNotFoundException;
import com.pettagam.core.model.ItemId;
import com.pettagam.core.model.PageRequest;
import com.pettagam.core.model.StoragePath;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class LocalDeleteTest {

	@TempDir
	Path tempDir;

	@Test
	void deletesRegularFileIgnoringRecursiveFlag() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path first = Files.writeString(root.resolve("first.txt"), "first");
		Path second = Files.writeString(root.resolve("second.txt"), "second");
		Path keep = Files.writeString(root.resolve("keep.txt"), "keep");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		connector.delete(new ItemId("first.txt"), false);
		connector.delete(new ItemId("second.txt"), true);

		assertFalse(Files.exists(first, LinkOption.NOFOLLOW_LINKS));
		assertFalse(Files.exists(second, LinkOption.NOFOLLOW_LINKS));
		assertEquals("keep", Files.readString(keep));
		assertTrue(connector.findByPath(StoragePath.of("first.txt")).isEmpty());
		assertTrue(connector.findById(new ItemId("second.txt")).isEmpty());
		assertEquals(
				List.of(new ItemId("keep.txt")),
				connector.list(StoragePath.ROOT, PageRequest.first(10)).items().stream()
						.map(item -> item.id())
						.toList());
	}

	@Test
	void deletesEmptyFolderWithAndWithoutRecursiveFlag() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path first = Files.createDirectory(root.resolve("empty-false"));
		Path second = Files.createDirectory(root.resolve("empty-true"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		connector.delete(new ItemId("empty-false"), false);
		connector.delete(new ItemId("empty-true"), true);

		assertFalse(Files.exists(first, LinkOption.NOFOLLOW_LINKS));
		assertFalse(Files.exists(second, LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS));
		assertTrue(connector.findById(new ItemId("empty-false")).isEmpty());
		assertTrue(connector.findById(new ItemId("empty-true")).isEmpty());
		assertTrue(connector.list(StoragePath.ROOT, PageRequest.first(10)).items().isEmpty());
	}

	@Test
	void rejectsNonEmptyFolderWithoutRecursiveAndLeavesTreeIntact() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path folder = Files.createDirectory(root.resolve("docs"));
		Path nested = Files.createDirectory(folder.resolve("nested"));
		Path file = Files.writeString(folder.resolve("note.txt"), "keep");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.delete(new ItemId("docs"), false));

		assertTrue(failure.getCause() instanceof DirectoryNotEmptyException);
		assertTrue(Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isDirectory(nested, LinkOption.NOFOLLOW_LINKS));
		assertEquals("keep", Files.readString(file));
		assertTrue(connector.findById(new ItemId("docs")).isPresent());
		assertTrue(connector.findByPath(StoragePath.of("docs/note.txt")).isPresent());
	}

	@Test
	void recursivelyDeletesNonEmptyFolderAndPreservesSiblingsAndRoot() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path docs = Files.createDirectory(root.resolve("docs"));
		Path nested = Files.createDirectories(docs.resolve("2026"));
		Files.writeString(nested.resolve("note.txt"), "nested");
		Files.createDirectory(docs.resolve("archive"));
		Path sibling = Files.writeString(root.resolve("keep.txt"), "keep");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		connector.delete(new ItemId("docs"), true);

		assertFalse(Files.exists(docs, LinkOption.NOFOLLOW_LINKS));
		assertFalse(Files.exists(root.resolve("docs/2026/note.txt"), LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS));
		assertEquals("keep", Files.readString(sibling));
		assertTrue(connector.findById(new ItemId("docs")).isEmpty());
		assertTrue(connector.findById(new ItemId("docs/2026/note.txt")).isEmpty());
		assertEquals(
				List.of(new ItemId("keep.txt")),
				connector.list(StoragePath.ROOT, PageRequest.first(10)).items().stream()
						.map(item -> item.id())
						.toList());
	}

	@Test
	void rejectsRootDeletionWithBothRecursiveValues() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path file = Files.writeString(root.resolve("keep.txt"), "keep");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class, () -> connector.delete(new ItemId("/"), false));
		assertThrows(ConnectorIOException.class, () -> connector.delete(new ItemId("/"), true));

		assertTrue(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS));
		assertEquals("keep", Files.readString(file));
	}

	@Test
	void rejectsMissingItemAndRepeatedDelete() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("note.txt"), "note");
		Files.createDirectory(root.resolve("empty"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		connector.delete(new ItemId("note.txt"), false);
		connector.delete(new ItemId("empty"), false);

		assertThrows(
				ItemNotFoundException.class,
				() -> connector.delete(new ItemId("note.txt"), false));
		assertThrows(
				ItemNotFoundException.class,
				() -> connector.delete(new ItemId("empty"), true));
		assertThrows(
				ItemNotFoundException.class,
				() -> connector.delete(new ItemId("missing.txt"), false));
		assertThrows(
				ItemNotFoundException.class,
				() -> connector.delete(new ItemId("missing-dir/missing.txt"), true));
	}

	@Test
	void rejectsNullAndMalformedOrNonCanonicalIds() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path file = Files.writeString(root.resolve("note.txt"), "keep");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(NullPointerException.class, () -> connector.delete(null, false));
		assertThrows(NullPointerException.class, () -> connector.delete(null, true));

		for (String rawId : List.of(
				"../outside.txt",
				"docs/../../outside.txt",
				"bad//name.txt",
				".",
				"///",
				"/note.txt",
				"/note.txt/")) {
			assertThrows(
					ConnectorIOException.class,
					() -> connector.delete(new ItemId(rawId), false));
			assertThrows(
					ConnectorIOException.class,
					() -> connector.delete(new ItemId(rawId), true));
		}

		assertEquals("keep", Files.readString(file));
	}

	@Test
	void rejectsPathTraversingRegularFile() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path file = Files.writeString(root.resolve("file.txt"), "file content");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(
				ConnectorIOException.class,
				() -> connector.delete(new ItemId("file.txt/child"), false));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.delete(new ItemId("file.txt/child/grandchild"), true));

		assertEquals("file content", Files.readString(file));
	}

	@Test
	void deletesFinalInternalSymlinksWithoutTouchingTargets() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path realFile = Files.writeString(root.resolve("real.txt"), "real content");
		Path realDir = Files.createDirectory(root.resolve("real-dir"));
		Path inside = Files.writeString(realDir.resolve("inside.txt"), "inside content");
		Path aliasFile = root.resolve("alias.txt");
		Path aliasDir = root.resolve("alias-dir");
		Path innerLink = realDir.resolve("inner-link.txt");
		Path aliasDirForInner = root.resolve("alias-dir-2");
		createSymbolicLinkOrSkip(aliasFile, realFile);
		createSymbolicLinkOrSkip(aliasDir, realDir);
		createSymbolicLinkOrSkip(innerLink, realFile);
		createSymbolicLinkOrSkip(aliasDirForInner, realDir);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		connector.delete(new ItemId("alias.txt"), false);
		assertFalse(Files.exists(aliasFile, LinkOption.NOFOLLOW_LINKS));
		assertEquals("real content", Files.readString(realFile));
		assertTrue(connector.findByPath(StoragePath.of("alias.txt")).isEmpty());
		assertTrue(connector.findByPath(StoragePath.of("real.txt")).isPresent());

		connector.delete(new ItemId("alias-dir"), true);
		assertFalse(Files.exists(aliasDir, LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isDirectory(realDir, LinkOption.NOFOLLOW_LINKS));
		assertEquals("inside content", Files.readString(inside));
		assertTrue(connector.findByPath(StoragePath.of("real-dir/inside.txt")).isPresent());

		connector.delete(new ItemId("alias-dir-2/inner-link.txt"), true);
		assertFalse(Files.exists(innerLink, LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isSymbolicLink(aliasDirForInner));
		assertEquals("real content", Files.readString(realFile));
	}

	@Test
	void deletesFinalExternalAndBrokenSymlinksWithoutTouchingTargets() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path outsideDir = Files.createDirectory(tempDir.resolve("outside"));
		Path outsideFile = Files.writeString(outsideDir.resolve("secret.txt"), "secret");
		Path escapeFile = root.resolve("escape.txt");
		Path escapeDir = root.resolve("escape-dir");
		Path broken = root.resolve("broken.txt");
		createSymbolicLinkOrSkip(escapeFile, outsideFile);
		createSymbolicLinkOrSkip(escapeDir, outsideDir);
		createSymbolicLinkOrSkip(broken, root.resolve("missing-target.txt"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		connector.delete(new ItemId("escape.txt"), false);
		assertFalse(Files.exists(escapeFile, LinkOption.NOFOLLOW_LINKS));
		assertEquals("secret", Files.readString(outsideFile));

		connector.delete(new ItemId("escape-dir"), true);
		assertFalse(Files.exists(escapeDir, LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isDirectory(outsideDir, LinkOption.NOFOLLOW_LINKS));
		assertEquals("secret", Files.readString(outsideFile));

		connector.delete(new ItemId("broken.txt"), true);
		assertFalse(Files.exists(broken, LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	void deletesFinalSymlinkPointingToRootWithoutTouchingRoot() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path file = Files.writeString(root.resolve("keep.txt"), "keep");
		Path aliasRoot = root.resolve("alias-root");
		createSymbolicLinkOrSkip(aliasRoot, root);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		connector.delete(new ItemId("alias-root"), true);

		assertFalse(Files.exists(aliasRoot, LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS));
		assertEquals("keep", Files.readString(file));
		assertTrue(connector.findByPath(StoragePath.of("keep.txt")).isPresent());
	}

	@Test
	void deletesItemThroughInternalSymlinkParentPreservingLink() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path realDir = Files.createDirectory(root.resolve("real-dir"));
		Path file = Files.writeString(realDir.resolve("data.txt"), "data");
		Path aliasDir = root.resolve("alias-dir");
		createSymbolicLinkOrSkip(aliasDir, realDir);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		connector.delete(new ItemId("alias-dir/data.txt"), false);

		assertFalse(Files.exists(file, LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isSymbolicLink(aliasDir));
		assertTrue(Files.isDirectory(realDir, LinkOption.NOFOLLOW_LINKS));
		assertTrue(connector.findById(new ItemId("alias-dir/data.txt")).isEmpty());
	}

	@Test
	void recursiveDeleteUnlinksNestedSymlinksWithoutFollowingTargets() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path outsideDir = Files.createDirectory(tempDir.resolve("outside"));
		Path outsideFile = Files.writeString(outsideDir.resolve("secret.txt"), "secret");
		Path keepDir = Files.createDirectory(root.resolve("keep-dir"));
		Path keepFile = Files.writeString(keepDir.resolve("keep.txt"), "keep");
		Path tree = Files.createDirectory(root.resolve("tree"));
		Path sub = Files.createDirectory(tree.resolve("sub"));
		Files.writeString(tree.resolve("real.txt"), "tree content");
		createSymbolicLinkOrSkip(tree.resolve("internal-file-link.txt"), tree.resolve("real.txt"));
		createSymbolicLinkOrSkip(tree.resolve("internal-dir-link"), sub);
		createSymbolicLinkOrSkip(tree.resolve("internal-keep-dir-link"), keepDir);
		createSymbolicLinkOrSkip(tree.resolve("external-file-link.txt"), outsideFile);
		createSymbolicLinkOrSkip(tree.resolve("external-dir-link"), outsideDir);
		createSymbolicLinkOrSkip(
				tree.resolve("broken-link.txt"), tree.resolve("missing-target.txt"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		connector.delete(new ItemId("tree"), true);

		assertFalse(Files.exists(tree, LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isDirectory(keepDir, LinkOption.NOFOLLOW_LINKS));
		assertEquals("keep", Files.readString(keepFile));
		assertTrue(Files.isDirectory(outsideDir, LinkOption.NOFOLLOW_LINKS));
		assertEquals("secret", Files.readString(outsideFile));
		assertTrue(connector.findByPath(StoragePath.of("keep-dir/keep.txt")).isPresent());
	}

	@Test
	@EnabledOnOs({OS.LINUX, OS.MAC})
	void rejectsUnsupportedSpecialEntryAtTopLevel() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path socketPath = root.resolve("socket");
		try (ServerSocketChannel server = openUnixSocketOrSkip(socketPath)) {
			LocalStorageConnector connector = new LocalStorageConnector(root);

			assertThrows(
					ConnectorIOException.class,
					() -> connector.delete(new ItemId("socket"), false));
			assertThrows(
					ConnectorIOException.class,
					() -> connector.delete(new ItemId("socket"), true));
			assertTrue(Files.exists(socketPath, LinkOption.NOFOLLOW_LINKS));
		}
	}

	@Test
	@EnabledOnOs({OS.LINUX, OS.MAC})
	void recursiveDeleteRemovesNestedSpecialEntryWhileNonRecursiveFails() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path tree = Files.createDirectory(root.resolve("tree"));
		Path socketPath = tree.resolve("socket");
		try (ServerSocketChannel server = openUnixSocketOrSkip(socketPath)) {
			LocalStorageConnector connector = new LocalStorageConnector(root);

			assertThrows(
					ConnectorIOException.class,
					() -> connector.delete(new ItemId("tree"), false));
			assertTrue(Files.exists(socketPath, LinkOption.NOFOLLOW_LINKS));

			connector.delete(new ItemId("tree"), true);
			assertFalse(Files.exists(tree, LinkOption.NOFOLLOW_LINKS));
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
