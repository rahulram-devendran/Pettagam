package com.pettagam.connector.local;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pettagam.core.exception.ConnectorIOException;
import com.pettagam.core.exception.ItemNotFoundException;
import com.pettagam.core.io.ReadableContent;
import com.pettagam.core.model.FileItem;
import com.pettagam.core.model.FileMetadata;
import com.pettagam.core.model.ItemId;
import com.pettagam.core.model.PageRequest;
import com.pettagam.core.model.StorageItem;
import com.pettagam.core.model.StoragePath;
import java.io.IOException;
import java.io.InputStream;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.TestAbortedException;

class LocalReadFileTest {

	@TempDir
	Path tempDir;

	@Test
	void readsNormalTextFile() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path docs = Files.createDirectories(root.resolve("docs/2026"));
		Files.writeString(docs.resolve("note.txt"), "Pettagam readFile test\n", StandardCharsets.UTF_8);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		try (ReadableContent content = connector.readFile(new ItemId("docs/2026/note.txt"))) {
			assertEquals(
					"Pettagam readFile test\n",
					new String(content.stream().readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	@Test
	void readsBinaryFileExactly() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		byte[] expected = new byte[] {
				0x00, 0x01, 0x02, 0x7f, (byte) 0x80, (byte) 0xff, '\r', '\n', 0x00, 0x42
		};
		Files.write(root.resolve("data.bin"), expected);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		try (ReadableContent content = connector.readFile(new ItemId("data.bin"))) {
			assertArrayEquals(expected, content.stream().readAllBytes());
		}
	}

	@Test
	void readsEmptyFile() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.createFile(root.resolve("empty.bin"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		try (ReadableContent content = connector.readFile(new ItemId("empty.bin"))) {
			assertEquals(-1, content.stream().read());
			assertArrayEquals(new byte[0], content.stream().readAllBytes());
			assertEquals(Optional.of(0L), content.metadata().sizeBytes());
		}
	}

	@Test
	void rejectsMissingFiles() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ItemNotFoundException.class, () -> connector.readFile(new ItemId("missing.txt")));
		assertThrows(
				ItemNotFoundException.class,
				() -> connector.readFile(new ItemId("missing-dir/missing.txt")));
	}

	@Test
	void rejectsDirectories() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.createDirectory(root.resolve("folder"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class, () -> connector.readFile(new ItemId("folder")));
		assertThrows(ConnectorIOException.class, () -> connector.readFile(new ItemId("////")));
	}

	@Test
	void readsInternalSymbolicLinks() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path realDir = Files.createDirectory(root.resolve("real-dir"));
		Path realFile = Files.writeString(realDir.resolve("data.txt"), "linked data");
		createSymbolicLinkOrSkip(root.resolve("alias.txt"), realFile);
		createSymbolicLinkOrSkip(root.resolve("alias-dir"), realDir);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		try (ReadableContent content = connector.readFile(new ItemId("alias.txt"))) {
			assertEquals("linked data", new String(content.stream().readAllBytes(), StandardCharsets.UTF_8));
			assertEquals(Optional.of((long) "linked data".length()), content.metadata().sizeBytes());
		}
		try (ReadableContent content = connector.readFile(new ItemId("alias-dir/data.txt"))) {
			assertEquals("linked data", new String(content.stream().readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	@Test
	void rejectsExternalSymbolicLinks() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path outsideDir = Files.createDirectory(tempDir.resolve("outside"));
		Path outsideFile = Files.writeString(outsideDir.resolve("secret.txt"), "secret");
		createSymbolicLinkOrSkip(root.resolve("escape.txt"), outsideFile);
		createSymbolicLinkOrSkip(root.resolve("escape-dir"), outsideDir);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class, () -> connector.readFile(new ItemId("escape.txt")));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.readFile(new ItemId("escape-dir/secret.txt")));
	}

	@Test
	void rejectsBrokenSymbolicLinks() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		createSymbolicLinkOrSkip(root.resolve("broken.txt"), root.resolve("missing-target.txt"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class, () -> connector.readFile(new ItemId("broken.txt")));
	}

	@Test
	void rejectsNullAndMalformedItemIds() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(tempDir.resolve("outside.txt"), "secret");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(NullPointerException.class, () -> connector.readFile(null));
		assertThrows(ConnectorIOException.class, () -> connector.readFile(new ItemId("../outside.txt")));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.readFile(new ItemId("docs/../../outside.txt")));
		assertThrows(ConnectorIOException.class, () -> connector.readFile(new ItemId("bad//name.txt")));
		assertThrows(ConnectorIOException.class, () -> connector.readFile(new ItemId(".")));
	}

	@Test
	@EnabledOnOs({OS.LINUX, OS.MAC})
	void rejectsUnsupportedSpecialFileTypes() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path socketPath = root.resolve("socket");
		try (ServerSocketChannel server = openUnixSocketOrSkip(socketPath)) {
			LocalStorageConnector connector = new LocalStorageConnector(root);
			assertThrows(ConnectorIOException.class, () -> connector.readFile(new ItemId("socket")));
		}
	}

	@Test
	void returnsMetadataConsistentWithList() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path file = Files.write(root.resolve("metadata.bin"), new byte[] {1, 2, 3, 4});
		LocalStorageConnector connector = new LocalStorageConnector(root);
		FileItem listed = (FileItem) connector.list(StoragePath.ROOT, PageRequest.first(10))
				.items()
				.getFirst();

		try (ReadableContent content = connector.readFile(listed.id())) {
			FileMetadata metadata = content.metadata();
			assertEquals(listed.metadata(), metadata);
			assertEquals(Optional.of(4L), metadata.sizeBytes());
			assertEquals("metadata.bin", listed.name());
			assertTrue(metadata.lastModifiedAt().isPresent());
			assertTrue(metadata.contentType().isEmpty());
			assertTrue(metadata.eTag().isEmpty());
			assertTrue(metadata.checksum().isEmpty());
			assertTrue(metadata.customMetadata().isEmpty());

			BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
			assertEquals(attrs.lastModifiedTime().toInstant(), metadata.lastModifiedAt().orElseThrow());
			Optional<Instant> expectedCreated = attrs.creationTime() != null
					? Optional.of(attrs.creationTime().toInstant())
					: Optional.empty();
			assertEquals(expectedCreated, metadata.createdAt());
		}
	}

	@Test
	void closesStreamAndCloseIsIdempotent() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("file.txt"), "closable");
		LocalStorageConnector connector = new LocalStorageConnector(root);
		ReadableContent content = connector.readFile(new ItemId("file.txt"));

		try {
			InputStream stream = content.stream();
			assertEquals('c', stream.read());
			content.close();
			assertThrows(IOException.class, stream::read);
			assertDoesNotThrow(content::close);
		} finally {
			content.close();
		}
	}

	@Test
	void supportsPartialStreamConsumption() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		byte[] bytes = new byte[64 * 1024];
		for (int i = 0; i < bytes.length; i++) {
			bytes[i] = (byte) (i % 251);
		}
		Files.write(root.resolve("large.bin"), bytes);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		try (ReadableContent content = connector.readFile(new ItemId("large.bin"))) {
			byte[] prefix = content.stream().readNBytes(128);
			assertArrayEquals(Arrays.copyOf(bytes, 128), prefix);
			assertEquals(Optional.of((long) bytes.length), content.metadata().sizeBytes());
		}
	}

	@Test
	void rethrowsArbitrarySymbolicLinkIoFailures() {
		IOException failure = new FileSystemException(
				tempDir.resolve("link").toString(), null, "No space left on device");
		IOException thrown = assertThrows(
				IOException.class,
				() -> createSymbolicLinkOrSkip(
						tempDir.resolve("link"), tempDir.resolve("target"), (link, target) -> {
							throw failure;
						}));
		assertSame(failure, thrown);
	}

	@Test
	void skipsOnlyForUnsupportedOrPlatformRestrictedSymlinkCreation() {
		assertThrows(
				TestAbortedException.class,
				() -> createSymbolicLinkOrSkip(
						tempDir.resolve("link"), tempDir.resolve("target"), (link, target) -> {
							throw new UnsupportedOperationException("symbolic links unsupported");
						}));
		assertThrows(
				TestAbortedException.class,
				() -> createSymbolicLinkOrSkip(
						tempDir.resolve("link"), tempDir.resolve("target"), (link, target) -> {
							throw new FileSystemException(
									link.toString(), null, "A required privilege is not held by the client");
						}));
		assertThrows(
				TestAbortedException.class,
				() -> createSymbolicLinkOrSkip(
						tempDir.resolve("link"), tempDir.resolve("target"), (link, target) -> {
							throw new FileSystemException(
									link.toString(), null, "Operation not supported");
						}));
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

	@Test
	void rethrowsUnexpectedUnixDomainSocketFailuresAndClosesChannel() throws IOException {
		ServerSocketChannel channel = ServerSocketChannel.open();
		IOException failure = new FileSystemException(
				tempDir.resolve("socket").toString(), null, "No space left on device");
		IOException thrown = assertThrows(
				IOException.class,
				() -> openUnixSocketOrSkip(
						tempDir.resolve("socket"), () -> channel, (server, socketPath) -> {
							throw failure;
						}));
		assertSame(failure, thrown);
		assertFalse(channel.isOpen());
	}

	@Test
	void skipsOnlyForUnsupportedOrRestrictedUnixDomainSockets() throws IOException {
		assertThrows(
				TestAbortedException.class,
				() -> openUnixSocketOrSkip(
						tempDir.resolve("socket"), () -> {
							throw new UnsupportedOperationException("Unix domain sockets unsupported");
						}, (server, socketPath) -> {}));

		ServerSocketChannel restricted = ServerSocketChannel.open();
		assertThrows(
				TestAbortedException.class,
				() -> openUnixSocketOrSkip(
						tempDir.resolve("socket"), () -> restricted, (server, socketPath) -> {
							throw new FileSystemException(
									socketPath.toString(),
									null,
									"Address family not supported by protocol");
						}));
		assertFalse(restricted.isOpen());
	}

	private static ServerSocketChannel openUnixSocketOrSkip(Path socketPath) throws IOException {
		return openUnixSocketOrSkip(
				socketPath,
				() -> ServerSocketChannel.open(StandardProtocolFamily.UNIX),
				(server, path) -> server.bind(UnixDomainSocketAddress.of(path)));
	}

	private static ServerSocketChannel openUnixSocketOrSkip(
			Path socketPath, UnixChannelOpener opener, UnixSocketBinder binder) throws IOException {
		ServerSocketChannel server = null;
		try {
			server = opener.open();
			binder.bind(server, socketPath);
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
		} catch (RuntimeException | Error ex) {
			closeOnSetupFailure(server, ex);
			throw ex;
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

	@FunctionalInterface
	private interface UnixChannelOpener {
		ServerSocketChannel open() throws IOException;
	}

	@FunctionalInterface
	private interface UnixSocketBinder {
		void bind(ServerSocketChannel server, Path socketPath) throws IOException;
	}
}
