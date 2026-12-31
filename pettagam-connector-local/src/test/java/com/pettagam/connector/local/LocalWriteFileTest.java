package com.pettagam.connector.local;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pettagam.core.exception.ConnectorIOException;
import com.pettagam.core.exception.ItemAlreadyExistsException;
import com.pettagam.core.exception.ItemNotFoundException;
import com.pettagam.core.io.ReadableContent;
import com.pettagam.core.io.WriteMode;
import com.pettagam.core.io.WriteRequest;
import com.pettagam.core.model.FileItem;
import com.pettagam.core.model.PageRequest;
import com.pettagam.core.model.StoragePath;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.ServerSocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.TestAbortedException;

class LocalWriteFileTest {

	@TempDir
	Path tempDir;

	@Test
	void writesTextFileAndReturnsLogicalItem() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path docs = Files.createDirectories(root.resolve("docs"));
		LocalStorageConnector connector = new LocalStorageConnector(root);
		byte[] bytes = "Pettagam writeFile test\n".getBytes(StandardCharsets.UTF_8);

		FileItem item = connector.writeFile(
				request("docs/note.txt", bytes.length, WriteMode.CREATE_ONLY),
				new ByteArrayInputStream(bytes));

		assertEquals("docs/note.txt", item.id().value());
		assertEquals(StoragePath.of("docs/note.txt"), item.path());
		assertEquals("note.txt", item.name());
		assertEquals(Optional.of((long) bytes.length), item.metadata().sizeBytes());
		assertTrue(item.metadata().createdAt().isPresent());
		assertTrue(item.metadata().lastModifiedAt().isPresent());
		assertEquals(
				"Pettagam writeFile test\n",
				Files.readString(docs.resolve("note.txt"), StandardCharsets.UTF_8));
		try (ReadableContent content = connector.readFile(item.id())) {
			assertArrayEquals(bytes, content.stream().readAllBytes());
		}
	}

	@Test
	void writesBinaryFileExactlyWithUnknownContentLength() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);
		byte[] bytes = new byte[200_000];
		for (int i = 0; i < bytes.length; i++) {
			bytes[i] = (byte) ((i * 31 + i / 7) % 256);
		}

		FileItem item = connector.writeFile(
				request("data.bin", Optional.empty(), WriteMode.CREATE_ONLY),
				new ByteArrayInputStream(bytes));

		assertEquals(Optional.of((long) bytes.length), item.metadata().sizeBytes());
		assertArrayEquals(bytes, Files.readAllBytes(root.resolve("data.bin")));
	}

	@Test
	void writesEmptyFile() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		FileItem item = connector.writeFile(
				request("empty.bin", 0L, WriteMode.CREATE_ONLY),
				new ByteArrayInputStream(new byte[0]));

		assertEquals(Optional.of(0L), item.metadata().sizeBytes());
		assertEquals(0L, Files.size(root.resolve("empty.bin")));
		try (ReadableContent content = connector.readFile(item.id())) {
			assertEquals(-1, content.stream().read());
		}
	}

	@Test
	void createOnlyRejectsExistingTargetWithoutReadingOrClosingStream() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path existing = Files.writeString(root.resolve("existing.txt"), "keep");
		LocalStorageConnector connector = new LocalStorageConnector(root);
		TrackingInputStream stream = new TrackingInputStream(
				new ByteArrayInputStream("replacement".getBytes(StandardCharsets.UTF_8)));

		assertThrows(
				ItemAlreadyExistsException.class,
				() -> connector.writeFile(
						request("existing.txt", 11L, WriteMode.CREATE_ONLY), stream));

		assertEquals("keep", Files.readString(existing));
		assertFalse(stream.wasReadAttempted());
		assertFalse(stream.isClosed());
	}

	@Test
	void overwriteReplacesExistingFileIncludingShorterAndEmptyContent() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = Files.writeString(root.resolve("file.bin"), "long initial content");
		LocalStorageConnector connector = new LocalStorageConnector(root);
		String[] replacements = {
				"short",
				"a much longer replacement content than the original file",
				""
		};

		for (String replacement : replacements) {
			byte[] bytes = replacement.getBytes(StandardCharsets.UTF_8);
			FileItem item = connector.writeFile(
					request("file.bin", bytes.length, WriteMode.OVERWRITE),
					new ByteArrayInputStream(bytes));

			assertEquals(StoragePath.of("file.bin"), item.path());
			assertEquals(Optional.of((long) bytes.length), item.metadata().sizeBytes());
			assertArrayEquals(bytes, Files.readAllBytes(target));
		}
	}

	@Test
	void overwriteCreatesMissingTarget() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);
		byte[] bytes = "created by overwrite".getBytes(StandardCharsets.UTF_8);

		FileItem item = connector.writeFile(
				request("created.txt", bytes.length, WriteMode.OVERWRITE),
				new ByteArrayInputStream(bytes));

		assertEquals("created.txt", item.name());
		assertArrayEquals(bytes, Files.readAllBytes(root.resolve("created.txt")));
	}

	@Test
	void fileAlreadyExistsDuringAtomicMoveFallsBackToNonAtomicReplace() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = Files.writeString(root.resolve("target.txt"), "original");
		List<List<CopyOption>> calls = new ArrayList<>();
		FileAlreadyExistsException atomicFailure =
				new FileAlreadyExistsException(target.toString(), null, "target exists");
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						throw atomicFailure;
					}
					Files.move(source, destination, options);
				});
		byte[] replacement = "replacement content".getBytes(StandardCharsets.UTF_8);
		TrackingInputStream stream =
				new TrackingInputStream(new ByteArrayInputStream(replacement));

		FileItem item = connector.writeFile(
				request("target.txt", replacement.length, WriteMode.OVERWRITE), stream);

		assertEquals(2, calls.size());
		assertTrue(calls.get(0).contains(StandardCopyOption.ATOMIC_MOVE));
		assertTrue(calls.get(0).contains(StandardCopyOption.REPLACE_EXISTING));
		assertEquals(List.of(StandardCopyOption.REPLACE_EXISTING), calls.get(1));
		assertEquals(StoragePath.of("target.txt"), item.path());
		assertArrayEquals(replacement, Files.readAllBytes(target));
		assertEquals(List.of("target.txt"), directoryEntryNames(root));
		assertFalse(stream.isClosed());
	}

	@Test
	void atomicMoveNotSupportedStillFallsBackToNonAtomicReplace() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = Files.writeString(root.resolve("target.txt"), "original");
		List<List<CopyOption>> calls = new ArrayList<>();
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						throw new AtomicMoveNotSupportedException(
								source.toString(), destination.toString(), "unsupported");
					}
					Files.move(source, destination, options);
				});
		byte[] replacement = "replacement".getBytes(StandardCharsets.UTF_8);

		connector.writeFile(
				request("target.txt", replacement.length, WriteMode.OVERWRITE),
				new ByteArrayInputStream(replacement));

		assertEquals(2, calls.size());
		assertTrue(calls.get(0).contains(StandardCopyOption.ATOMIC_MOVE));
		assertEquals(List.of(StandardCopyOption.REPLACE_EXISTING), calls.get(1));
		assertArrayEquals(replacement, Files.readAllBytes(target));
		assertEquals(List.of("target.txt"), directoryEntryNames(root));
	}

	@Test
	void unsupportedOperationStillFallsBackToNonAtomicReplace() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = Files.writeString(root.resolve("target.txt"), "original");
		List<List<CopyOption>> calls = new ArrayList<>();
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						throw new UnsupportedOperationException("atomic move unsupported");
					}
					Files.move(source, destination, options);
				});
		byte[] replacement = "replacement".getBytes(StandardCharsets.UTF_8);

		connector.writeFile(
				request("target.txt", replacement.length, WriteMode.OVERWRITE),
				new ByteArrayInputStream(replacement));

		assertEquals(2, calls.size());
		assertTrue(calls.get(0).contains(StandardCopyOption.ATOMIC_MOVE));
		assertEquals(List.of(StandardCopyOption.REPLACE_EXISTING), calls.get(1));
		assertArrayEquals(replacement, Files.readAllBytes(target));
		assertEquals(List.of("target.txt"), directoryEntryNames(root));
	}

	@Test
	void arbitraryAtomicMoveIOExceptionDoesNotFallBack() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = Files.writeString(root.resolve("target.txt"), "original");
		List<List<CopyOption>> calls = new ArrayList<>();
		IOException atomicFailure = new IOException("simulated atomic move failure");
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						throw atomicFailure;
					}
					throw new AssertionError("non-atomic fallback must not be attempted");
				});
		byte[] replacement = "replacement".getBytes(StandardCharsets.UTF_8);

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("target.txt", replacement.length, WriteMode.OVERWRITE),
						new ByteArrayInputStream(replacement)));

		assertSame(atomicFailure, failure.getCause());
		assertEquals(1, calls.size());
		assertEquals("original", Files.readString(target));
		assertEquals(List.of("target.txt"), directoryEntryNames(root));
	}

	@Test
	void fileAlreadyExistsFallbackRequiresExistingRegularTarget() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = root.resolve("target.txt");
		Files.writeString(target, "original");
		List<List<CopyOption>> calls = new ArrayList<>();
		FileAlreadyExistsException atomicFailure =
				new FileAlreadyExistsException(target.toString(), null, "target exists");
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						Files.delete(destination);
						Files.createDirectory(destination);
						throw atomicFailure;
					}
					throw new AssertionError("non-atomic fallback must not be attempted");
				});
		byte[] replacement = "replacement".getBytes(StandardCharsets.UTF_8);

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("target.txt", replacement.length, WriteMode.OVERWRITE),
						new ByteArrayInputStream(replacement)));

		assertSame(atomicFailure, failure.getCause());
		assertEquals(1, calls.size());
		assertTrue(Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS));
		assertEquals(List.of("target.txt"), directoryEntryNames(root));
	}

	@Test
	void fileAlreadyExistsFallbackRequiresExistingTarget() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = root.resolve("target.txt");
		Files.writeString(target, "original");
		List<List<CopyOption>> calls = new ArrayList<>();
		FileAlreadyExistsException atomicFailure =
				new FileAlreadyExistsException(target.toString(), null, "target exists");
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						Files.delete(destination);
						throw atomicFailure;
					}
					throw new AssertionError("non-atomic fallback must not be attempted");
				});
		byte[] replacement = "replacement".getBytes(StandardCharsets.UTF_8);

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("target.txt", replacement.length, WriteMode.OVERWRITE),
						new ByteArrayInputStream(replacement)));

		assertSame(atomicFailure, failure.getCause());
		assertEquals(1, calls.size());
		assertFalse(Files.exists(target, LinkOption.NOFOLLOW_LINKS));
		assertEquals(List.of(), directoryEntryNames(root));
	}

	@Test
	void fileAlreadyExistsFallbackRequiresExistingRegularStaging() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = Files.writeString(root.resolve("target.txt"), "original");
		List<List<CopyOption>> calls = new ArrayList<>();
		AtomicReference<Path> stagingRef = new AtomicReference<>();
		FileAlreadyExistsException atomicFailure =
				new FileAlreadyExistsException(target.toString(), null, "target exists");
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						stagingRef.set(source);
						Files.delete(source);
						Files.createDirectory(source);
						throw atomicFailure;
					}
					throw new AssertionError("non-atomic fallback must not be attempted");
				});
		byte[] replacement = "replacement".getBytes(StandardCharsets.UTF_8);

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("target.txt", replacement.length, WriteMode.OVERWRITE),
						new ByteArrayInputStream(replacement)));

		assertSame(atomicFailure, failure.getCause());
		assertEquals(1, calls.size());
		assertEquals("original", Files.readString(target));
		assertTrue(Files.isDirectory(stagingRef.get(), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	void fileAlreadyExistsFallbackRequiresUnchangedStagingIdentity() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = Files.writeString(root.resolve("target.txt"), "original");
		List<List<CopyOption>> calls = new ArrayList<>();
		AtomicReference<Path> stagingRef = new AtomicReference<>();
		FileAlreadyExistsException atomicFailure =
				new FileAlreadyExistsException(target.toString(), null, "target exists");
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						stagingRef.set(source);
						Path replacement =
								Files.createTempFile(source.getParent(), ".replacement-", ".tmp");
						Files.writeString(
								replacement, "tampered", StandardCharsets.UTF_8);
						Files.move(
								replacement,
								source,
								StandardCopyOption.REPLACE_EXISTING);
						throw atomicFailure;
					}
					throw new AssertionError("non-atomic fallback must not be attempted");
				});
		byte[] replacement = "replacement".getBytes(StandardCharsets.UTF_8);

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("target.txt", replacement.length, WriteMode.OVERWRITE),
						new ByteArrayInputStream(replacement)));

		assertSame(atomicFailure, failure.getCause());
		assertEquals(1, calls.size());
		assertEquals("original", Files.readString(target));
		assertEquals("tampered", Files.readString(stagingRef.get(), StandardCharsets.UTF_8));
		assertEquals(2, directoryEntryNames(root).size());
	}

	@Test
	void fileAlreadyExistsFallbackFailureIsPrimaryAndRetainsAtomicFailure()
			throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = Files.writeString(root.resolve("target.txt"), "original");
		List<List<CopyOption>> calls = new ArrayList<>();
		FileAlreadyExistsException atomicFailure =
				new FileAlreadyExistsException(target.toString(), null, "target exists");
		IOException fallbackFailure = new IOException("simulated fallback failure");
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						throw atomicFailure;
					}
					throw fallbackFailure;
				});
		byte[] replacement = "replacement".getBytes(StandardCharsets.UTF_8);

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("target.txt", replacement.length, WriteMode.OVERWRITE),
						new ByteArrayInputStream(replacement)));

		assertEquals(2, calls.size());
		assertSame(fallbackFailure, failure.getCause());
		assertEquals(1, failure.getCause().getSuppressed().length);
		assertSame(atomicFailure, failure.getCause().getSuppressed()[0]);
		assertEquals("original", Files.readString(target));
		assertEquals(List.of("target.txt"), directoryEntryNames(root));
	}

	@Test
	void contentFingerprintVerificationIsRepeatableAndNonDestructive() throws IOException {
		byte[] content = "fingerprint content".getBytes(StandardCharsets.UTF_8);
		Path file = Files.write(tempDir.resolve("fingerprint.bin"), content);
		LocalStorageConnector.ContentFingerprint fingerprint =
				new LocalStorageConnector.ContentFingerprint();
		fingerprint.update(content, 0, content.length);
		BasicFileAttributes attrs = Files.readAttributes(
				file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);

		assertTrue(fingerprint.matches(file, attrs));
		assertTrue(fingerprint.matches(file, attrs));

		Files.writeString(file, "different", StandardCharsets.UTF_8);
		BasicFileAttributes changedAttrs = Files.readAttributes(
				file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		assertFalse(fingerprint.matches(file, changedAttrs));
		assertFalse(fingerprint.matches(file, changedAttrs));
	}

	@Test
	void fileIdentityVerifiesFileKeyAndContentFingerprint() throws IOException {
		byte[] content = "identity content".getBytes(StandardCharsets.UTF_8);
		Path file = Files.write(tempDir.resolve("identity.bin"), content);
		LocalStorageConnector.FileIdentity identity =
				LocalStorageConnector.FileIdentity.capture(
						new TestBasicFileAttributes("file-key", content.length));
		identity.contentFingerprint().update(content, 0, content.length);

		assertTrue(identity.matches(
				file, new TestBasicFileAttributes("file-key", content.length)));
		assertFalse(identity.matches(
				file, new TestBasicFileAttributes("other-key", content.length)));
		assertFalse(identity.matches(
				file, new TestBasicFileAttributes(null, content.length)));

		Files.writeString(
				file,
				"different content",
				StandardCharsets.UTF_8,
				StandardOpenOption.TRUNCATE_EXISTING,
				StandardOpenOption.WRITE);
		assertFalse(identity.matches(
				file, new TestBasicFileAttributes("file-key", Files.size(file))));

		Path noKeyFile = Files.write(tempDir.resolve("identity-nokey.bin"), content);
		LocalStorageConnector.FileIdentity noKeyIdentity =
				LocalStorageConnector.FileIdentity.capture(
						new TestBasicFileAttributes(null, content.length));
		noKeyIdentity.contentFingerprint().update(content, 0, content.length);
		assertTrue(noKeyIdentity.matches(
				noKeyFile, new TestBasicFileAttributes(null, content.length)));
		assertFalse(noKeyIdentity.matches(
				noKeyFile, new TestBasicFileAttributes("file-key", content.length)));
	}

	@Test
	void rejectsMissingParentWithoutCreatingDirectories() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(
				ItemNotFoundException.class,
				() -> connector.writeFile(
						request("missing/child.txt", 1L, WriteMode.CREATE_ONLY),
						new ByteArrayInputStream(new byte[] {1})));
		assertThrows(
				ItemNotFoundException.class,
				() -> connector.writeFile(
						request("missing-overwrite/child.txt", 1L, WriteMode.OVERWRITE),
						new ByteArrayInputStream(new byte[] {1})));

		assertFalse(Files.exists(root.resolve("missing"), LinkOption.NOFOLLOW_LINKS));
		assertFalse(Files.exists(root.resolve("missing-overwrite"), LinkOption.NOFOLLOW_LINKS));
		assertEquals(List.of(), directoryEntryNames(root));
	}

	@Test
	void rejectsParentThatIsNotDirectory() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path parentFile = Files.writeString(root.resolve("parent.txt"), "parent");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("parent.txt/child.txt", 1L, WriteMode.CREATE_ONLY),
						new ByteArrayInputStream(new byte[] {1})));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("parent.txt/child.txt", 1L, WriteMode.OVERWRITE),
						new ByteArrayInputStream(new byte[] {1})));

		assertEquals("parent", Files.readString(parentFile));
		assertEquals(List.of("parent.txt"), directoryEntryNames(root));
	}

	@Test
	void rejectsDirectoryTargetsInBothModesWithoutStagingLeftovers() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path directory = Files.createDirectory(root.resolve("folder"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("folder", 1L, WriteMode.CREATE_ONLY),
						new ByteArrayInputStream(new byte[] {1})));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("folder", 1L, WriteMode.OVERWRITE),
						new ByteArrayInputStream(new byte[] {1})));

		assertTrue(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS));
		assertEquals(List.of("folder"), directoryEntryNames(root));
	}

	@Test
	void rejectsNullRequestAndContent() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);
		WriteRequest request = request("file.txt", 1L, WriteMode.CREATE_ONLY);

		assertThrows(
				NullPointerException.class,
				() -> connector.writeFile(null, InputStream.nullInputStream()));
		assertThrows(NullPointerException.class, () -> connector.writeFile(request, null));
		assertEquals(List.of(), directoryEntryNames(root));
	}

	@Test
	void rejectsMalformedPaths() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		for (WriteMode mode : WriteMode.values()) {
			assertThrows(
					ConnectorIOException.class,
					() -> connector.writeFile(
							request("bad\0name.txt", 1L, mode),
							new ByteArrayInputStream(new byte[] {1})));
		}

		assertTrue(directoryEntryNames(root).isEmpty());
	}

	@Test
	void rejectsExternalAndBrokenSymbolicLinks() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path outsideDir = Files.createDirectory(tempDir.resolve("outside"));
		Path outsideFile = Files.writeString(outsideDir.resolve("secret.txt"), "secret");
		createSymbolicLinkOrSkip(root.resolve("escape.txt"), outsideFile);
		createSymbolicLinkOrSkip(root.resolve("escape-dir"), outsideDir);
		createSymbolicLinkOrSkip(root.resolve("broken.txt"), root.resolve("missing.txt"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		for (WriteMode mode : WriteMode.values()) {
			assertThrows(
					ConnectorIOException.class,
					() -> connector.writeFile(
							request("escape.txt", 1L, mode),
							new ByteArrayInputStream(new byte[] {1})));
			assertThrows(
					ConnectorIOException.class,
					() -> connector.writeFile(
							request("escape-dir/new.txt", 1L, mode),
							new ByteArrayInputStream(new byte[] {1})));
			assertThrows(
					ConnectorIOException.class,
					() -> connector.writeFile(
							request("broken.txt", 1L, mode),
							new ByteArrayInputStream(new byte[] {1})));
		}

		assertEquals("secret", Files.readString(outsideFile));
		assertEquals(List.of("secret.txt"), directoryEntryNames(outsideDir));
	}

	@Test
	void followsInternalSymbolicLinksWithoutReplacingTheLink() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path realFile = Files.writeString(root.resolve("real.txt"), "old");
		Path alias = root.resolve("alias.txt");
		createSymbolicLinkOrSkip(alias, realFile);
		LocalStorageConnector connector = new LocalStorageConnector(root);
		byte[] replacement = "new content".getBytes(StandardCharsets.UTF_8);

		FileItem item = connector.writeFile(
				request("alias.txt", replacement.length, WriteMode.OVERWRITE),
				new ByteArrayInputStream(replacement));

		assertEquals(StoragePath.of("alias.txt"), item.path());
		assertEquals("alias.txt", item.name());
		assertTrue(Files.isSymbolicLink(alias));
		assertArrayEquals(replacement, Files.readAllBytes(realFile));
		assertThrows(
				ItemAlreadyExistsException.class,
				() -> connector.writeFile(
						request("alias.txt", 1L, WriteMode.CREATE_ONLY),
						new ByteArrayInputStream(new byte[] {1})));
		assertArrayEquals(replacement, Files.readAllBytes(realFile));
	}

	@Test
	void rejectsContentShorterThanDeclaredLengthAndCleansUp() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path existing = Files.writeString(root.resolve("existing.txt"), "original");
		LocalStorageConnector connector = new LocalStorageConnector(root);
		byte[] bytes = "abc".getBytes(StandardCharsets.UTF_8);

		TrackingInputStream createStream = new TrackingInputStream(new ByteArrayInputStream(bytes));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("short.txt", 5L, WriteMode.CREATE_ONLY), createStream));
		assertFalse(Files.exists(root.resolve("short.txt"), LinkOption.NOFOLLOW_LINKS));
		assertFalse(createStream.isClosed());

		TrackingInputStream overwriteStream =
				new TrackingInputStream(new ByteArrayInputStream(bytes));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("existing.txt", 9L, WriteMode.OVERWRITE), overwriteStream));
		assertEquals("original", Files.readString(existing));
		assertEquals(List.of("existing.txt"), directoryEntryNames(root));
		assertFalse(overwriteStream.isClosed());
	}

	@Test
	void rejectsContentLongerThanDeclaredLengthAndCleansUp() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path existing = Files.writeString(root.resolve("existing.txt"), "original");
		LocalStorageConnector connector = new LocalStorageConnector(root);
		byte[] bytes = "abcdef".getBytes(StandardCharsets.UTF_8);

		TrackingInputStream createStream = new TrackingInputStream(new ByteArrayInputStream(bytes));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("long.txt", 4L, WriteMode.CREATE_ONLY), createStream));
		assertFalse(Files.exists(root.resolve("long.txt"), LinkOption.NOFOLLOW_LINKS));
		assertFalse(createStream.isClosed());

		TrackingInputStream overwriteStream =
				new TrackingInputStream(new ByteArrayInputStream(bytes));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("existing.txt", 4L, WriteMode.OVERWRITE), overwriteStream));
		assertEquals("original", Files.readString(existing));
		assertEquals(List.of("existing.txt"), directoryEntryNames(root));
		assertFalse(overwriteStream.isClosed());
	}

	@Test
	void returnsRequestedMetadataForImmediateItemOnly() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);
		byte[] bytes = "metadata".getBytes(StandardCharsets.UTF_8);
		Map<String, String> customMetadata = Map.of("author", "alice", "retention", "7d");
		WriteRequest request = new WriteRequest(
				StoragePath.of("meta.txt"),
				Optional.of((long) bytes.length),
				Optional.of("text/plain"),
				customMetadata,
				WriteMode.CREATE_ONLY);

		FileItem item = connector.writeFile(request, new ByteArrayInputStream(bytes));

		assertEquals(Optional.of("text/plain"), item.metadata().contentType());
		assertEquals(customMetadata, item.metadata().customMetadata());
		assertTrue(item.metadata().eTag().isEmpty());
		assertTrue(item.metadata().checksum().isEmpty());

		try (ReadableContent content = connector.readFile(item.id())) {
			assertTrue(content.metadata().contentType().isEmpty());
			assertTrue(content.metadata().customMetadata().isEmpty());
			assertEquals(item.metadata().sizeBytes(), content.metadata().sizeBytes());
			assertEquals(item.metadata().createdAt(), content.metadata().createdAt());
			assertEquals(item.metadata().lastModifiedAt(), content.metadata().lastModifiedAt());
		}
		FileItem listed = (FileItem) connector.list(
						StoragePath.ROOT, PageRequest.first(10))
				.items()
				.getFirst();
		assertTrue(listed.metadata().contentType().isEmpty());
		assertTrue(listed.metadata().customMetadata().isEmpty());
		assertEquals(listed.metadata().sizeBytes(), item.metadata().sizeBytes());
	}

	@Test
	void returnedMetadataMatchesListWhenRequestMetadataIsEmpty() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);
		byte[] bytes = new byte[] {0, 1, 2, 3};

		FileItem item = connector.writeFile(
				request("plain.bin", bytes.length, WriteMode.CREATE_ONLY),
				new ByteArrayInputStream(bytes));
		FileItem listed = (FileItem) connector.list(
						StoragePath.ROOT, PageRequest.first(10))
				.items()
				.getFirst();

		assertEquals(listed.metadata(), item.metadata());
	}

	@Test
	void keepsCallerStreamOpenAfterSuccessAndStreamFailures() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);
		byte[] bytes = "content".getBytes(StandardCharsets.UTF_8);

		TrackingInputStream successStream = new TrackingInputStream(new ByteArrayInputStream(bytes));
		connector.writeFile(
				request("success.txt", bytes.length, WriteMode.CREATE_ONLY), successStream);
		assertTrue(successStream.wasReadAttempted());
		assertFalse(successStream.isClosed());

		FailingInputStream createFailure =
				new FailingInputStream("partial".getBytes(StandardCharsets.UTF_8));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("failed-create.txt", Optional.empty(), WriteMode.CREATE_ONLY),
						createFailure));
		assertTrue(createFailure.wasReadAttempted());
		assertFalse(createFailure.isClosed());

		Files.writeString(root.resolve("existing.txt"), "original");
		FailingInputStream overwriteFailure =
				new FailingInputStream("partial".getBytes(StandardCharsets.UTF_8));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("existing.txt", Optional.empty(), WriteMode.OVERWRITE),
						overwriteFailure));
		assertTrue(overwriteFailure.wasReadAttempted());
		assertFalse(overwriteFailure.isClosed());
	}

	@Test
	void failedCreateOnlyStreamCleansUpPartialTarget() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);
		FailingInputStream stream =
				new FailingInputStream("partial content".getBytes(StandardCharsets.UTF_8));

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("partial.txt", Optional.empty(), WriteMode.CREATE_ONLY), stream));

		assertInstanceOf(IOException.class, failure.getCause());
		assertFalse(Files.exists(root.resolve("partial.txt"), LinkOption.NOFOLLOW_LINKS));
		assertEquals(List.of(), directoryEntryNames(root));
		assertFalse(stream.isClosed());
	}

	@Test
	void failedOverwriteStagingPreservesExistingTargetAndCleansUp() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = Files.writeString(root.resolve("target.txt"), "original");
		LocalStorageConnector connector = new LocalStorageConnector(root);
		FailingInputStream stream =
				new FailingInputStream("partial content".getBytes(StandardCharsets.UTF_8));

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("target.txt", Optional.empty(), WriteMode.OVERWRITE), stream));

		assertInstanceOf(IOException.class, failure.getCause());
		assertEquals("original", Files.readString(target));
		assertEquals(List.of("target.txt"), directoryEntryNames(root));
		assertFalse(stream.isClosed());

		FailingInputStream missingTargetStream =
				new FailingInputStream("partial content".getBytes(StandardCharsets.UTF_8));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("missing.txt", Optional.empty(), WriteMode.OVERWRITE),
						missingTargetStream));
		assertFalse(Files.exists(root.resolve("missing.txt"), LinkOption.NOFOLLOW_LINKS));
		assertEquals(List.of("target.txt"), directoryEntryNames(root));
	}

	@Test
	void identityGuardedCleanupDoesNotDeleteReplacementFile() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = root.resolve("target.txt");
		Path replacement = root.resolve("replacement.tmp");
		Files.writeString(replacement, "replacement content", StandardCharsets.UTF_8);
		LocalStorageConnector connector = new LocalStorageConnector(root);
		InputStream disruptive = new InputStream() {
			private boolean triggered;

			@Override
			public int read() throws IOException {
				byte[] single = new byte[1];
				int read = read(single, 0, 1);
				return read == -1 ? -1 : single[0] & 0xff;
			}

			@Override
			public int read(byte[] buffer, int offset, int length) throws IOException {
				if (!triggered) {
					triggered = true;
					Files.move(replacement, target, StandardCopyOption.REPLACE_EXISTING);
					throw new IOException("simulated failure after replacement");
				}
				return -1;
			}
		};

		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("target.txt", Optional.empty(), WriteMode.CREATE_ONLY), disruptive));

		assertTrue(Files.exists(target, LinkOption.NOFOLLOW_LINKS));
		assertEquals("replacement content", Files.readString(target, StandardCharsets.UTF_8));
		assertEquals(List.of("target.txt"), directoryEntryNames(root));
	}

	@Test
	void identityGuardedCleanupDoesNotDeleteFileModifiedInPlace() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path target = root.resolve("target.txt");
		LocalStorageConnector connector = new LocalStorageConnector(root);
		InputStream disruptive = new InputStream() {
			private boolean triggered;

			@Override
			public int read() throws IOException {
				byte[] single = new byte[1];
				int read = read(single, 0, 1);
				return read == -1 ? -1 : single[0] & 0xff;
			}

			@Override
			public int read(byte[] buffer, int offset, int length) throws IOException {
				if (!triggered) {
					triggered = true;
					Files.writeString(
							target,
							"modified in place",
							StandardCharsets.UTF_8,
							StandardOpenOption.TRUNCATE_EXISTING,
							StandardOpenOption.WRITE);
					throw new IOException("simulated failure after in-place modification");
				}
				return -1;
			}
		};

		assertThrows(
				ConnectorIOException.class,
				() -> connector.writeFile(
						request("target.txt", Optional.empty(), WriteMode.CREATE_ONLY),
						disruptive));

		assertTrue(Files.exists(target, LinkOption.NOFOLLOW_LINKS));
		assertEquals("modified in place", Files.readString(target, StandardCharsets.UTF_8));
		assertEquals(List.of("target.txt"), directoryEntryNames(root));
	}

	@Test
	void concurrentCreateOnlyAllowsExactlyOneWinner() throws Exception {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);
		int writers = 8;
		CountDownLatch ready = new CountDownLatch(writers);
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(writers);
		List<Future<WriteOutcome>> futures = new ArrayList<>();
		byte[][] payloads = new byte[writers][];
		try {
			for (int i = 0; i < writers; i++) {
				int index = i;
				byte[] payload = ("writer-" + i + "-" + "x".repeat(1024 + i))
						.getBytes(StandardCharsets.UTF_8);
				payloads[i] = payload;
				WriteRequest request = request(
						"contested.txt", payload.length, WriteMode.CREATE_ONLY);
				futures.add(executor.submit(() -> {
					ready.countDown();
					start.await();
					try {
						FileItem item = connector.writeFile(
								request, new ByteArrayInputStream(payload));
						return new WriteOutcome(index, item, false);
					} catch (ItemAlreadyExistsException ex) {
						return new WriteOutcome(index, null, true);
					}
				}));
			}

			assertTrue(ready.await(5, TimeUnit.SECONDS));
			start.countDown();

			int successes = 0;
			int alreadyExists = 0;
			int winner = -1;
			for (Future<WriteOutcome> future : futures) {
				WriteOutcome outcome = future.get(10, TimeUnit.SECONDS);
				if (outcome.alreadyExists()) {
					alreadyExists++;
				} else {
					successes++;
					winner = outcome.index();
				}
			}

			assertEquals(1, successes);
			assertEquals(writers - 1, alreadyExists);
			assertArrayEquals(payloads[winner], Files.readAllBytes(root.resolve("contested.txt")));
			assertEquals(List.of("contested.txt"), directoryEntryNames(root));
		} finally {
			executor.shutdownNow();
			assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
		}
	}

	@Test
	@EnabledOnOs({OS.LINUX, OS.MAC})
	void rejectsUnsupportedSpecialFileTypes() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path socketPath = root.resolve("socket");
		try (ServerSocketChannel server = openUnixSocketOrSkip(socketPath)) {
			LocalStorageConnector connector = new LocalStorageConnector(root);

			assertThrows(
					ConnectorIOException.class,
					() -> connector.writeFile(
							request("socket", Optional.empty(), WriteMode.CREATE_ONLY),
							new ByteArrayInputStream(new byte[0])));
			assertThrows(
					ConnectorIOException.class,
					() -> connector.writeFile(
							request("socket", Optional.empty(), WriteMode.OVERWRITE),
							new ByteArrayInputStream(new byte[0])));

			assertTrue(Files.exists(socketPath, LinkOption.NOFOLLOW_LINKS));
			assertEquals(List.of("socket"), directoryEntryNames(root));
		}
	}

	private static WriteRequest request(String path, long contentLength, WriteMode mode) {
		return request(path, Optional.of(contentLength), mode);
	}

	private static WriteRequest request(String path, Optional<Long> contentLength, WriteMode mode) {
		return new WriteRequest(
				StoragePath.of(path), contentLength, Optional.empty(), Map.of(), mode);
	}

	private static List<String> directoryEntryNames(Path directory) throws IOException {
		try (Stream<Path> entries = Files.list(directory)) {
			return entries
					.map(path -> path.getFileName().toString())
					.sorted()
					.toList();
		}
	}

	private record WriteOutcome(int index, FileItem item, boolean alreadyExists) {
	}

	private static final class TestBasicFileAttributes implements BasicFileAttributes {

		private final Object fileKey;
		private final long size;

		TestBasicFileAttributes(Object fileKey, long size) {
			this.fileKey = fileKey;
			this.size = size;
		}

		@Override
		public FileTime lastModifiedTime() {
			return null;
		}

		@Override
		public FileTime lastAccessTime() {
			return null;
		}

		@Override
		public FileTime creationTime() {
			return null;
		}

		@Override
		public boolean isRegularFile() {
			return true;
		}

		@Override
		public boolean isDirectory() {
			return false;
		}

		@Override
		public boolean isSymbolicLink() {
			return false;
		}

		@Override
		public boolean isOther() {
			return false;
		}

		@Override
		public long size() {
			return size;
		}

		@Override
		public Object fileKey() {
			return fileKey;
		}
	}

	private static final class TrackingInputStream extends FilterInputStream {

		private boolean closed;
		private boolean readAttempted;

		TrackingInputStream(InputStream delegate) {
			super(delegate);
		}

		@Override
		public int read() throws IOException {
			readAttempted = true;
			return super.read();
		}

		@Override
		public int read(byte[] buffer, int offset, int length) throws IOException {
			readAttempted = true;
			return super.read(buffer, offset, length);
		}

		@Override
		public void close() throws IOException {
			closed = true;
			super.close();
		}

		boolean isClosed() {
			return closed;
		}

		boolean wasReadAttempted() {
			return readAttempted;
		}
	}

	private static final class FailingInputStream extends InputStream {

		private final byte[] prefix;
		private int position;
		private boolean closed;
		private boolean readAttempted;

		FailingInputStream(byte[] prefix) {
			this.prefix = prefix;
		}

		@Override
		public int read() throws IOException {
			byte[] single = new byte[1];
			int read = read(single, 0, 1);
			return read == -1 ? -1 : single[0] & 0xff;
		}

		@Override
		public int read(byte[] buffer, int offset, int length) throws IOException {
			readAttempted = true;
			if (position < prefix.length) {
				int count = Math.min(length, prefix.length - position);
				System.arraycopy(prefix, position, buffer, offset, count);
				position += count;
				return count;
			}
			throw new IOException("simulated stream failure");
		}

		@Override
		public void close() {
			closed = true;
		}

		boolean isClosed() {
			return closed;
		}

		boolean wasReadAttempted() {
			return readAttempted;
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
