package com.pettagam.connector.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pettagam.core.connector.ConnectorCapabilities;
import com.pettagam.core.connector.ConnectorCapability;
import com.pettagam.core.exception.ConnectorConfigurationException;
import com.pettagam.core.exception.ConnectorIOException;
import com.pettagam.core.io.WriteMode;
import com.pettagam.core.io.WriteRequest;
import com.pettagam.core.model.ItemId;
import com.pettagam.core.model.MetadataUpdate;
import com.pettagam.core.model.StoragePath;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class LocalStorageConnectorTest {

	@TempDir
	Path tempDir;

	@Test
	void initializesWithExistingRootAndConservativeCapabilities() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("vault"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertEquals("local", connector.connectorType());
		assertEquals(root.toRealPath(), connector.rootDirectory());

		ConnectorCapabilities caps = connector.capabilities();
		assertTrue(caps.supports(ConnectorCapability.HIERARCHICAL_FOLDERS));
		assertTrue(caps.supports(ConnectorCapability.EMPTY_FOLDERS));

		assertFalse(caps.supports(ConnectorCapability.OVERWRITE));
		assertFalse(caps.supports(ConnectorCapability.ATOMIC_CREATE_ONLY));
		assertFalse(caps.supports(ConnectorCapability.UNKNOWN_LENGTH_STREAM_WRITE));
		assertFalse(caps.supports(ConnectorCapability.RECURSIVE_DELETE));
		assertFalse(caps.supports(ConnectorCapability.MOVE_RENAME));
		assertFalse(caps.supports(ConnectorCapability.CUSTOM_METADATA));
		assertFalse(caps.supports(ConnectorCapability.CONTENT_CHECKSUM));
		assertFalse(caps.supports(ConnectorCapability.ETAG));
		assertFalse(caps.supports(ConnectorCapability.UPDATE_METADATA));
		assertFalse(caps.supports(ConnectorCapability.CHANGE_FEED));
	}

	@Test
	void createsMissingRootOnlyWhenConfigured() throws IOException {
		Path missing = tempDir.resolve("nested/new-root");

		assertThrows(ConnectorConfigurationException.class, () -> new LocalStorageConnector(missing));
		assertFalse(Files.exists(missing));

		LocalStorageConnector connector = new LocalStorageConnector(missing, true);
		assertTrue(Files.isDirectory(connector.rootDirectory()));
		assertEquals(missing.toRealPath(), connector.rootDirectory());
	}

	@Test
	void rejectsRegularFileAsRoot() throws IOException {
		Path file = Files.writeString(tempDir.resolve("not-a-dir.txt"), "hello");

		assertThrows(ConnectorConfigurationException.class, () -> new LocalStorageConnector(file));
		assertThrows(ConnectorConfigurationException.class, () -> new LocalStorageConnector(file, true));
	}

	@Test
	void resolvesRootNestedAndSpacedPathsSafely() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.createDirectories(root.resolve("reports/2026"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertEquals(connector.rootDirectory(), connector.resolvePath(StoragePath.ROOT));
		assertEquals(
				connector.rootDirectory().resolve("reports/2026/q1.pdf"),
				connector.resolvePath(StoragePath.of("reports/2026/q1.pdf")));

		StoragePath spaced = StoragePath.of(" dir with spaces/ leading and internal spaces.txt");
		Path resolvedSpaced = connector.resolvePath(spaced);
		assertTrue(resolvedSpaced.startsWith(connector.rootDirectory()));
		assertEquals(" dir with spaces", resolvedSpaced.getParent().getFileName().toString());
		assertEquals(" leading and internal spaces.txt", resolvedSpaced.getFileName().toString());
	}

	@Test
	void rejectsTraversalAndInvalidCharacters() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(IllegalArgumentException.class, () -> StoragePath.of("../outside.txt"));
		assertThrows(IllegalArgumentException.class, () -> StoragePath.of("sub/../../outside.txt"));
		assertThrows(ConnectorIOException.class, () -> connector.resolvePath(StoragePath.of("bad\0name.txt")));
	}

	@Test
	void blocksSymbolicLinkEscapesIncludingNonExistentTargets() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path outsideDir = Files.createDirectory(tempDir.resolve("outside"));
		Path outsideFile = Files.writeString(outsideDir.resolve("secret.txt"), "secret");

		Path linkToOutsideDir = root.resolve("escape-dir");
		Path linkToOutsideFile = root.resolve("escape-file.txt");
		Path brokenEscapeLink = root.resolve("broken-escape");

		try {
			Files.createSymbolicLink(linkToOutsideDir, outsideDir);
			Files.createSymbolicLink(linkToOutsideFile, outsideFile);
			Files.createSymbolicLink(brokenEscapeLink, outsideDir.resolve("missing.txt"));
		} catch (UnsupportedOperationException | IOException ex) {
			Assumptions.assumeTrue(false, "OS/user does not permit creating symbolic links: " + ex.getMessage());
			return;
		}

		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class, () -> connector.resolvePath(StoragePath.of("escape-file.txt")));
		assertThrows(ConnectorIOException.class, () -> connector.resolvePath(StoragePath.of("escape-dir/secret.txt")));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.resolvePath(StoragePath.of("escape-dir/new-sub/does-not-exist.txt")));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.resolvePath(StoragePath.of("broken-escape/anything.txt")));
	}

	@Test
	void allowsSymbolicLinksThatRemainInsideRoot() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path internalDir = Files.createDirectory(root.resolve("real-dir"));
		Path internalLink = root.resolve("alias-dir");

		try {
			Files.createSymbolicLink(internalLink, internalDir);
		} catch (UnsupportedOperationException | IOException ex) {
			Assumptions.assumeTrue(false, "OS/user does not permit creating symbolic links: " + ex.getMessage());
			return;
		}

		LocalStorageConnector connector = new LocalStorageConnector(root);
		Path resolved = connector.resolvePath(StoragePath.of("alias-dir/future.txt"));
		assertTrue(resolved.startsWith(connector.rootDirectory()));
		assertEquals(internalDir.toRealPath().resolve("future.txt"), resolved);
	}

	@Test
	void blocksNestedSymbolicLinkEscapes() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path internalDir = Files.createDirectory(root.resolve("internal"));
		Path internalLink = root.resolve("alias");
		Path outsideDir = Files.createDirectory(tempDir.resolve("outside"));
		Files.writeString(outsideDir.resolve("secret.txt"), "secret");
		Path nestedEscapeLink = internalDir.resolve("escape");

		try {
			Files.createSymbolicLink(internalLink, internalDir);
			Files.createSymbolicLink(nestedEscapeLink, outsideDir);
		} catch (UnsupportedOperationException | IOException ex) {
			Assumptions.assumeTrue(false, "OS/user does not permit creating symbolic links: " + ex.getMessage());
			return;
		}

		LocalStorageConnector connector = new LocalStorageConnector(root);
		assertThrows(
				ConnectorIOException.class,
				() -> connector.resolvePath(StoragePath.of("alias/escape/secret.txt")));
	}

	@Test
	void rejectsNullArguments() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(NullPointerException.class, () -> new LocalStorageConnector(null));
		assertThrows(NullPointerException.class, () -> new LocalStorageConnector(null, true));
		assertThrows(NullPointerException.class, () -> connector.resolvePath(null));
	}

	@Test
	void unimplementedOperationsThrowUnsupportedOperationException() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);
		ItemId id = new ItemId("file.txt");
		StoragePath path = StoragePath.of("file.txt");

		assertThrows(UnsupportedOperationException.class, () -> connector.findByPath(path));
		assertThrows(UnsupportedOperationException.class, () -> connector.findById(id));
		assertThrows(UnsupportedOperationException.class, () -> connector.readFile(id));
		assertThrows(UnsupportedOperationException.class, () -> connector.writeFile(
				new WriteRequest(path, Optional.empty(), Optional.empty(), Map.of(), WriteMode.OVERWRITE),
				InputStream.nullInputStream()));
		assertThrows(UnsupportedOperationException.class, () -> connector.createFolder(path));
		assertThrows(UnsupportedOperationException.class, () -> connector.move(id, path, WriteMode.OVERWRITE));
		assertThrows(UnsupportedOperationException.class, () -> connector.updateMetadata(
				id, new MetadataUpdate(Optional.empty(), Map.of())));
		assertThrows(UnsupportedOperationException.class, () -> connector.delete(id, false));
	}

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void rejectsWindowsColonAndTrailingSpaceSegments() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class, () -> connector.resolvePath(StoragePath.of("C:secret.txt")));
		assertThrows(ConnectorIOException.class, () -> connector.resolvePath(StoragePath.of("file.txt:ads")));
		assertThrows(ConnectorIOException.class, () -> connector.resolvePath(StoragePath.of("trailing.txt ")));
	}

	@Test
	@DisabledOnOs(OS.WINDOWS)
	void preservesColonFilenamesOnNonWindows() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		Path resolved = connector.resolvePath(StoragePath.of("report:2026.txt"));
		assertTrue(resolved.startsWith(connector.rootDirectory()));
		assertEquals("report:2026.txt", resolved.getFileName().toString());
	}
}
