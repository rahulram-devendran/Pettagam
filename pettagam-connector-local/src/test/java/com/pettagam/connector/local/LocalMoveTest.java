package com.pettagam.connector.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pettagam.core.exception.ConnectorIOException;
import com.pettagam.core.exception.ItemAlreadyExistsException;
import com.pettagam.core.exception.ItemNotFoundException;
import com.pettagam.core.io.ReadableContent;
import com.pettagam.core.io.WriteMode;
import com.pettagam.core.model.FileItem;
import com.pettagam.core.model.FolderItem;
import com.pettagam.core.model.ItemId;
import com.pettagam.core.model.ItemType;
import com.pettagam.core.model.PageRequest;
import com.pettagam.core.model.StorageItem;
import com.pettagam.core.model.StoragePath;
import java.io.IOException;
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
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class LocalMoveTest {

	@TempDir
	Path tempDir;

	@Test
	void renamesFileAndPreservesContentMetadataAndLogicalIdentity() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path source = Files.writeString(root.resolve("note.txt"), "Pettagam move test\n");
		BasicFileAttributes sourceAttrs = Files.readAttributes(
				source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		StoragePath destinationPath = StoragePath.of("renamed.txt");
		StorageItem moved = connector.move(
				new ItemId("note.txt"), destinationPath, WriteMode.CREATE_ONLY);

		FileItem item = (FileItem) moved;
		assertEquals(new ItemId("renamed.txt"), item.id());
		assertEquals(destinationPath, item.path());
		assertEquals("renamed.txt", item.name());
		assertEquals(ItemType.FILE, item.type());
		assertEquals(Optional.of(sourceAttrs.size()), item.metadata().sizeBytes());
		assertTrue(item.metadata().createdAt().isPresent());
		assertTrue(item.metadata().lastModifiedAt().isPresent());
		assertTrue(item.metadata().contentType().isEmpty());
		assertTrue(item.metadata().customMetadata().isEmpty());

		assertFalse(Files.exists(root.resolve("note.txt"), LinkOption.NOFOLLOW_LINKS));
		Path destination = root.resolve("renamed.txt");
		assertTrue(Files.isRegularFile(destination, LinkOption.NOFOLLOW_LINKS));
		assertEquals("Pettagam move test\n", Files.readString(destination, StandardCharsets.UTF_8));
		try (ReadableContent content = connector.readFile(new ItemId("renamed.txt"))) {
			assertEquals(
					"Pettagam move test\n",
					new String(content.stream().readAllBytes(), StandardCharsets.UTF_8));
		}

		assertTrue(connector.findByPath(StoragePath.of("note.txt")).isEmpty());
		assertTrue(connector.findById(new ItemId("note.txt")).isEmpty());
		assertEquals(Optional.of(item), connector.findByPath(destinationPath));
		assertEquals(Optional.of(item), connector.findById(new ItemId("renamed.txt")));
		assertEquals(
				List.of(item),
				connector.list(StoragePath.ROOT, PageRequest.first(10)).items());
	}

	@Test
	void relocatesFileIntoExistingFolder() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.createDirectory(root.resolve("docs"));
		Files.writeString(root.resolve("report.txt"), "report content");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		StoragePath destinationPath = StoragePath.of("docs/report.txt");
		FileItem moved = (FileItem) connector.move(
				new ItemId("report.txt"), destinationPath, WriteMode.CREATE_ONLY);

		assertEquals(new ItemId("docs/report.txt"), moved.id());
		assertEquals(destinationPath, moved.path());
		assertEquals("report.txt", moved.name());
		assertFalse(Files.exists(root.resolve("report.txt"), LinkOption.NOFOLLOW_LINKS));
		assertEquals(
				"report content",
				Files.readString(root.resolve("docs/report.txt"), StandardCharsets.UTF_8));
		assertEquals(Optional.of(moved), connector.findByPath(destinationPath));
	}

	@Test
	void movesEmptyFolderAndMatchesLookupAndList() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.createDirectory(root.resolve("empty-src"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		StoragePath destinationPath = StoragePath.of("empty-moved");
		StorageItem moved = connector.move(
				new ItemId("empty-src"), destinationPath, WriteMode.CREATE_ONLY);

		FolderItem item = (FolderItem) moved;
		assertEquals(new ItemId("empty-moved"), item.id());
		assertEquals(destinationPath, item.path());
		assertEquals("empty-moved", item.name());
		assertEquals(ItemType.FOLDER, item.type());
		assertTrue(item.lastModifiedAt().isPresent());
		assertTrue(item.customMetadata().isEmpty());

		assertFalse(Files.exists(root.resolve("empty-src"), LinkOption.NOFOLLOW_LINKS));
		Path destination = root.resolve("empty-moved");
		assertTrue(Files.isDirectory(destination, LinkOption.NOFOLLOW_LINKS));
		assertTrue(connector.list(destinationPath, PageRequest.first(10)).items().isEmpty());
		assertEquals(Optional.of(item), connector.findByPath(destinationPath));
		assertEquals(Optional.of(item), connector.findById(new ItemId("empty-moved")));
		assertEquals(
				List.of(item),
				connector.list(StoragePath.ROOT, PageRequest.first(10)).items());
	}

	@Test
	void movesNonEmptyFolderTreeAndKeepsNestedContent() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path docs = Files.createDirectories(root.resolve("docs/2026"));
		Files.writeString(docs.resolve("note.txt"), "nested content");
		Files.createDirectory(root.resolve("docs/archive"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		StoragePath destinationPath = StoragePath.of("moved-docs");
		FolderItem moved = (FolderItem) connector.move(
				new ItemId("docs"), destinationPath, WriteMode.CREATE_ONLY);

		assertEquals(new ItemId("moved-docs"), moved.id());
		assertEquals(destinationPath, moved.path());
		assertEquals("moved-docs", moved.name());
		assertEquals(ItemType.FOLDER, moved.type());
		assertFalse(Files.exists(root.resolve("docs"), LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isDirectory(root.resolve("moved-docs/2026"), LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isDirectory(root.resolve("moved-docs/archive"), LinkOption.NOFOLLOW_LINKS));
		assertEquals(
				"nested content",
				Files.readString(root.resolve("moved-docs/2026/note.txt"), StandardCharsets.UTF_8));

		StoragePath nestedPath = StoragePath.of("moved-docs/2026/note.txt");
		FileItem nested = (FileItem) connector.findByPath(nestedPath).orElseThrow();
		assertEquals(new ItemId("moved-docs/2026/note.txt"), nested.id());
		assertEquals(nestedPath, nested.path());
		assertEquals(Optional.of(nested), connector.findById(new ItemId("moved-docs/2026/note.txt")));
		assertTrue(connector.findByPath(StoragePath.of("docs/2026/note.txt")).isEmpty());
		assertTrue(connector.findById(new ItemId("docs/2026/note.txt")).isEmpty());
		assertEquals(Optional.of(moved), connector.findByPath(destinationPath));
		assertEquals(Optional.of(moved), connector.findById(new ItemId("moved-docs")));
		assertEquals(
				List.of(moved),
				connector.list(StoragePath.ROOT, PageRequest.first(10)).items());
	}

	@Test
	void overwriteCreatesMissingDestinationsForFileAndFolder() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("source.txt"), "file payload");
		Path sourceFolder = Files.createDirectory(root.resolve("source-dir"));
		Files.writeString(sourceFolder.resolve("inside.txt"), "inside");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		FileItem movedFile = (FileItem) connector.move(
				new ItemId("source.txt"), StoragePath.of("created.txt"), WriteMode.OVERWRITE);
		assertEquals(new ItemId("created.txt"), movedFile.id());
		assertEquals("file payload", Files.readString(root.resolve("created.txt")));
		assertFalse(Files.exists(root.resolve("source.txt"), LinkOption.NOFOLLOW_LINKS));

		FolderItem movedFolder = (FolderItem) connector.move(
				new ItemId("source-dir"), StoragePath.of("created-dir"), WriteMode.OVERWRITE);
		assertEquals(new ItemId("created-dir"), movedFolder.id());
		assertEquals("inside", Files.readString(root.resolve("created-dir/inside.txt")));
		assertFalse(Files.exists(root.resolve("source-dir"), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	void overwriteReplacesRegularFileAndRemovesSource() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("source.txt"), "replacement content");
		Files.writeString(root.resolve("target.txt"), "original content");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		StoragePath destinationPath = StoragePath.of("target.txt");
		StorageItem moved = connector.move(
				new ItemId("source.txt"), destinationPath, WriteMode.OVERWRITE);

		FileItem item = (FileItem) moved;
		assertEquals(new ItemId("target.txt"), item.id());
		assertEquals(destinationPath, item.path());
		assertEquals("target.txt", item.name());
		assertEquals(
				Optional.of((long) "replacement content".length()),
				item.metadata().sizeBytes());
		assertFalse(Files.exists(root.resolve("source.txt"), LinkOption.NOFOLLOW_LINKS));
		assertEquals(
				"replacement content",
				Files.readString(root.resolve("target.txt"), StandardCharsets.UTF_8));
		assertEquals(Optional.of(item), connector.findByPath(destinationPath));
		assertEquals(Optional.of(item), connector.findById(new ItemId("target.txt")));
		assertEquals(
				List.of(item),
				connector.list(StoragePath.ROOT, PageRequest.first(10)).items());
	}

	@Test
	void createOnlyRejectsExistingDestinationsWithoutChangingEitherSide() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("source.txt"), "source payload");
		Files.writeString(root.resolve("target.txt"), "target payload");
		Path sourceFolder = Files.createDirectory(root.resolve("source-dir"));
		Files.writeString(sourceFolder.resolve("source-child.txt"), "source child");
		Path targetFolder = Files.createDirectory(root.resolve("target-dir"));
		Files.writeString(targetFolder.resolve("target-child.txt"), "target child");
		Files.writeString(root.resolve("file-source.txt"), "file source");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(
				ItemAlreadyExistsException.class,
				() -> connector.move(
						new ItemId("source.txt"),
						StoragePath.of("target.txt"),
						WriteMode.CREATE_ONLY));
		assertEquals("source payload", Files.readString(root.resolve("source.txt")));
		assertEquals("target payload", Files.readString(root.resolve("target.txt")));

		assertThrows(
				ItemAlreadyExistsException.class,
				() -> connector.move(
						new ItemId("source-dir"),
						StoragePath.of("target-dir"),
						WriteMode.CREATE_ONLY));
		assertEquals("source child", Files.readString(sourceFolder.resolve("source-child.txt")));
		assertEquals("target child", Files.readString(targetFolder.resolve("target-child.txt")));

		assertThrows(
				ItemAlreadyExistsException.class,
				() -> connector.move(
						new ItemId("file-source.txt"),
						StoragePath.of("target-dir"),
						WriteMode.CREATE_ONLY));
		assertEquals("file source", Files.readString(root.resolve("file-source.txt")));
		assertEquals("target child", Files.readString(targetFolder.resolve("target-child.txt")));
	}

	@Test
	void overwriteRejectsExistingFoldersAndTypeConflictsWithoutMutation() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path sourceFolder = Files.createDirectory(root.resolve("source-dir"));
		Files.writeString(sourceFolder.resolve("inside.txt"), "source inside");
		Files.createDirectory(root.resolve("empty-target"));
		Path nonEmptyTarget = Files.createDirectory(root.resolve("non-empty-target"));
		Files.writeString(nonEmptyTarget.resolve("keep.txt"), "keep target");
		Path folderTarget = Files.createDirectory(root.resolve("folder-target"));
		Files.writeString(root.resolve("file-source.txt"), "file source");
		Files.writeString(root.resolve("existing-file.txt"), "existing file");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("source-dir"),
						StoragePath.of("empty-target"),
						WriteMode.OVERWRITE));
		assertTrue(Files.isDirectory(root.resolve("empty-target"), LinkOption.NOFOLLOW_LINKS));
		assertEquals("source inside", Files.readString(sourceFolder.resolve("inside.txt")));

		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("source-dir"),
						StoragePath.of("non-empty-target"),
						WriteMode.OVERWRITE));
		assertEquals("keep target", Files.readString(nonEmptyTarget.resolve("keep.txt")));
		assertEquals("source inside", Files.readString(sourceFolder.resolve("inside.txt")));

		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("file-source.txt"),
						StoragePath.of("folder-target"),
						WriteMode.OVERWRITE));
		assertTrue(Files.isDirectory(folderTarget, LinkOption.NOFOLLOW_LINKS));
		assertEquals("file source", Files.readString(root.resolve("file-source.txt")));

		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("source-dir"),
						StoragePath.of("existing-file.txt"),
						WriteMode.OVERWRITE));
		assertEquals("existing file", Files.readString(root.resolve("existing-file.txt")));
		assertEquals("source inside", Files.readString(sourceFolder.resolve("inside.txt")));
	}

	@Test
	void samePathMoveHonorsWriteModeAndReturnsMappedLogicalItem() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path file = Files.writeString(root.resolve("note.txt"), "unchanged file");
		Path folder = Files.createDirectory(root.resolve("folder"));
		Files.writeString(folder.resolve("keep.txt"), "unchanged child");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		StoragePath filePath = StoragePath.of("note.txt");
		StorageItem existingFile = connector.findByPath(filePath).orElseThrow();
		assertThrows(
				ItemAlreadyExistsException.class,
				() -> connector.move(
						new ItemId("note.txt"), filePath, WriteMode.CREATE_ONLY));
		assertEquals("unchanged file", Files.readString(file));
		assertEquals(Optional.of(existingFile), connector.findByPath(filePath));

		StorageItem movedFile = connector.move(
				new ItemId("note.txt"), filePath, WriteMode.OVERWRITE);
		assertEquals(existingFile, movedFile);
		assertEquals(new ItemId("note.txt"), movedFile.id());
		assertEquals(filePath, movedFile.path());
		assertEquals("unchanged file", Files.readString(file));

		StoragePath folderPath = StoragePath.of("folder");
		StorageItem existingFolder = connector.findByPath(folderPath).orElseThrow();
		assertThrows(
				ItemAlreadyExistsException.class,
				() -> connector.move(
						new ItemId("folder"), folderPath, WriteMode.CREATE_ONLY));
		assertEquals("unchanged child", Files.readString(folder.resolve("keep.txt")));

		StorageItem movedFolder = connector.move(
				new ItemId("folder"), folderPath, WriteMode.OVERWRITE);
		assertEquals(existingFolder, movedFolder);
		assertEquals(new ItemId("folder"), movedFolder.id());
		assertEquals(folderPath, movedFolder.path());
		assertEquals("unchanged child", Files.readString(folder.resolve("keep.txt")));
	}

	@Test
	void rejectsMovingRootAndMovingToRoot() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path file = Files.writeString(root.resolve("note.txt"), "keep");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		for (WriteMode mode : WriteMode.values()) {
			assertThrows(
					ConnectorIOException.class,
					() -> connector.move(new ItemId("/"), StoragePath.of("root-moved"), mode));
			assertEquals("keep", Files.readString(file));
			assertFalse(Files.exists(root.resolve("root-moved"), LinkOption.NOFOLLOW_LINKS));

			assertThrows(
					ConnectorIOException.class,
					() -> connector.move(new ItemId("note.txt"), StoragePath.ROOT, mode));
			assertEquals("keep", Files.readString(file));
			assertTrue(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS));
		}
	}

	@Test
	void rejectsMovingFolderIntoItselfOrDescendant() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path docs = Files.createDirectory(root.resolve("docs"));
		Path existing = Files.createDirectory(docs.resolve("existing"));
		Files.writeString(existing.resolve("keep.txt"), "keep");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		StoragePath directChild = StoragePath.of("docs/child");
		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("docs"), directChild, WriteMode.OVERWRITE));
		assertTrue(Files.isDirectory(docs, LinkOption.NOFOLLOW_LINKS));
		assertFalse(Files.exists(root.resolve("docs/child"), LinkOption.NOFOLLOW_LINKS));

		StoragePath nestedChild = StoragePath.of("docs/existing/child");
		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("docs"), nestedChild, WriteMode.CREATE_ONLY));
		assertTrue(Files.isDirectory(existing, LinkOption.NOFOLLOW_LINKS));
		assertEquals("keep", Files.readString(existing.resolve("keep.txt")));
		assertFalse(Files.exists(root.resolve("docs/existing/child"), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	void rejectsMissingSourceAndMissingOrNonDirectoryDestinationParent() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path source = Files.writeString(root.resolve("source.txt"), "source content");
		Path parentFile = Files.writeString(root.resolve("parent-file.txt"), "parent content");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(
				ItemNotFoundException.class,
				() -> connector.move(
						new ItemId("missing.txt"),
						StoragePath.of("target.txt"),
						WriteMode.CREATE_ONLY));
		assertFalse(Files.exists(root.resolve("target.txt"), LinkOption.NOFOLLOW_LINKS));
		assertEquals("source content", Files.readString(source));

		assertThrows(
				ItemNotFoundException.class,
				() -> connector.move(
						new ItemId("missing-dir/missing.txt"),
						StoragePath.of("target.txt"),
						WriteMode.CREATE_ONLY));
		assertFalse(Files.exists(root.resolve("target.txt"), LinkOption.NOFOLLOW_LINKS));

		assertThrows(
				ItemNotFoundException.class,
				() -> connector.move(
						new ItemId("source.txt"),
						StoragePath.of("missing-dir/target.txt"),
						WriteMode.OVERWRITE));
		assertThrows(
				ItemNotFoundException.class,
				() -> connector.move(
						new ItemId("source.txt"),
						StoragePath.of("missing/deeper/target.txt"),
						WriteMode.CREATE_ONLY));
		assertFalse(Files.exists(root.resolve("missing-dir"), LinkOption.NOFOLLOW_LINKS));
		assertFalse(Files.exists(root.resolve("missing"), LinkOption.NOFOLLOW_LINKS));
		assertEquals("source content", Files.readString(source));

		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("source.txt"),
						StoragePath.of("parent-file.txt/target.txt"),
						WriteMode.OVERWRITE));
		assertEquals("source content", Files.readString(source));
		assertEquals("parent content", Files.readString(parentFile));
		assertFalse(Files.exists(root.resolve("parent-file.txt/target.txt"), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	void rejectsNullArgumentsInvalidIdsAndInvalidPaths() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path source = Files.writeString(root.resolve("note.txt"), "keep");
		LocalStorageConnector connector = new LocalStorageConnector(root);
		ItemId sourceId = new ItemId("note.txt");
		StoragePath targetPath = StoragePath.of("moved.txt");

		assertThrows(
				NullPointerException.class,
				() -> connector.move(null, targetPath, WriteMode.CREATE_ONLY));
		assertThrows(
				NullPointerException.class,
				() -> connector.move(sourceId, null, WriteMode.CREATE_ONLY));
		assertThrows(
				NullPointerException.class,
				() -> connector.move(sourceId, targetPath, null));

		for (String rawId : List.of(
				"../outside.txt",
				"docs/../../outside.txt",
				"bad//name.txt",
				".",
				"///",
				"/note.txt/")) {
			assertThrows(
					ConnectorIOException.class,
					() -> connector.move(
							new ItemId(rawId), targetPath, WriteMode.CREATE_ONLY));
		}

		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						sourceId, StoragePath.of("bad\0name.txt"), WriteMode.OVERWRITE));
		assertEquals("keep", Files.readString(source));
		assertFalse(Files.exists(root.resolve("moved.txt"), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	void rejectsSymbolicLinkSourcesWithoutMovingLinksOrTargets() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path realFile = Files.writeString(root.resolve("real.txt"), "real content");
		Path realDir = Files.createDirectory(root.resolve("real-dir"));
		Files.writeString(realDir.resolve("inside.txt"), "inside content");
		Path aliasFile = root.resolve("alias.txt");
		Path aliasDir = root.resolve("alias-dir");
		createSymbolicLinkOrSkip(aliasFile, realFile);
		createSymbolicLinkOrSkip(aliasDir, realDir);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		for (WriteMode mode : WriteMode.values()) {
			assertThrows(
					ConnectorIOException.class,
					() -> connector.move(
							new ItemId("alias.txt"),
							StoragePath.of("moved.txt"),
							mode));
			assertTrue(Files.isSymbolicLink(aliasFile));
			assertEquals("real content", Files.readString(realFile));
			assertFalse(Files.exists(root.resolve("moved.txt"), LinkOption.NOFOLLOW_LINKS));

			assertThrows(
					ConnectorIOException.class,
					() -> connector.move(
							new ItemId("alias-dir"),
							StoragePath.of("moved-dir"),
							mode));
			assertTrue(Files.isSymbolicLink(aliasDir));
			assertTrue(Files.isDirectory(realDir, LinkOption.NOFOLLOW_LINKS));
			assertEquals("inside content", Files.readString(realDir.resolve("inside.txt")));
			assertFalse(Files.exists(root.resolve("moved-dir"), LinkOption.NOFOLLOW_LINKS));
		}
	}

	@Test
	void rejectsExternalAndBrokenSymbolicLinks() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path outsideDir = Files.createDirectory(tempDir.resolve("outside"));
		Path outsideFile = Files.writeString(outsideDir.resolve("secret.txt"), "secret");
		Path source = Files.writeString(root.resolve("source.txt"), "source content");
		Path escapeFile = root.resolve("escape.txt");
		Path escapeDir = root.resolve("escape-dir");
		Path broken = root.resolve("broken.txt");
		createSymbolicLinkOrSkip(escapeFile, outsideFile);
		createSymbolicLinkOrSkip(escapeDir, outsideDir);
		createSymbolicLinkOrSkip(broken, root.resolve("missing-target.txt"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("escape.txt"),
						StoragePath.of("moved.txt"),
						WriteMode.CREATE_ONLY));
		assertTrue(Files.isSymbolicLink(escapeFile));
		assertEquals("secret", Files.readString(outsideFile));
		assertFalse(Files.exists(root.resolve("moved.txt"), LinkOption.NOFOLLOW_LINKS));

		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("broken.txt"),
						StoragePath.of("moved.txt"),
						WriteMode.CREATE_ONLY));
		assertTrue(Files.isSymbolicLink(broken));
		assertFalse(Files.exists(root.resolve("moved.txt"), LinkOption.NOFOLLOW_LINKS));

		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("source.txt"),
						StoragePath.of("escape-dir/moved.txt"),
						WriteMode.CREATE_ONLY));
		assertFalse(Files.exists(outsideDir.resolve("moved.txt"), LinkOption.NOFOLLOW_LINKS));
		assertEquals("source content", Files.readString(source));

		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("source.txt"),
						StoragePath.of("broken.txt"),
						WriteMode.OVERWRITE));
		assertTrue(Files.isSymbolicLink(broken));
		assertEquals("source content", Files.readString(source));
	}

	@Test
	void movesThroughInternalDestinationSymlinkUsingLogicalDestination() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path realDir = Files.createDirectory(root.resolve("real-dir"));
		Path aliasDir = root.resolve("alias-dir");
		createSymbolicLinkOrSkip(aliasDir, realDir);
		Files.writeString(root.resolve("source.txt"), "payload");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		StoragePath destinationPath = StoragePath.of("alias-dir/moved.txt");
		FileItem moved = (FileItem) connector.move(
				new ItemId("source.txt"), destinationPath, WriteMode.CREATE_ONLY);

		assertEquals(new ItemId("alias-dir/moved.txt"), moved.id());
		assertEquals(destinationPath, moved.path());
		assertEquals("moved.txt", moved.name());
		assertFalse(Files.exists(root.resolve("source.txt"), LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.exists(realDir.resolve("moved.txt"), LinkOption.NOFOLLOW_LINKS));
		assertEquals("payload", Files.readString(realDir.resolve("moved.txt")));
		assertTrue(Files.isSymbolicLink(aliasDir));
		assertEquals(Optional.of(moved), connector.findByPath(destinationPath));
		assertEquals(Optional.of(moved), connector.findById(new ItemId("alias-dir/moved.txt")));
		assertEquals(
				List.of(moved),
				connector.list(StoragePath.of("alias-dir"), PageRequest.first(10)).items());
	}

	@Test
	void overwritesInternalDestinationSymlinkTargetAndPreservesLink() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path realTarget = Files.writeString(root.resolve("real-target.txt"), "old content");
		Path aliasTarget = root.resolve("alias-target.txt");
		createSymbolicLinkOrSkip(aliasTarget, realTarget);
		Files.writeString(root.resolve("source.txt"), "new content");
		LocalStorageConnector connector = new LocalStorageConnector(root);
		StoragePath destinationPath = StoragePath.of("alias-target.txt");

		assertThrows(
				ItemAlreadyExistsException.class,
				() -> connector.move(
						new ItemId("source.txt"), destinationPath, WriteMode.CREATE_ONLY));
		assertTrue(Files.isSymbolicLink(aliasTarget));
		assertEquals("old content", Files.readString(realTarget));
		assertEquals("new content", Files.readString(root.resolve("source.txt")));

		FileItem moved = (FileItem) connector.move(
				new ItemId("source.txt"), destinationPath, WriteMode.OVERWRITE);

		assertEquals(new ItemId("alias-target.txt"), moved.id());
		assertEquals(destinationPath, moved.path());
		assertEquals("alias-target.txt", moved.name());
		assertTrue(Files.isSymbolicLink(aliasTarget));
		assertEquals("new content", Files.readString(realTarget));
		assertFalse(Files.exists(root.resolve("source.txt"), LinkOption.NOFOLLOW_LINKS));
		assertEquals(Optional.of(moved), connector.findByPath(destinationPath));
		assertEquals(Optional.of(moved), connector.findById(new ItemId("alias-target.txt")));
	}

	@Test
	void sameResolvedPathThroughInternalSymlinkHonorsWriteMode() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path realFile = Files.writeString(root.resolve("real.txt"), "same content");
		Path aliasFile = root.resolve("alias.txt");
		createSymbolicLinkOrSkip(aliasFile, realFile);
		LocalStorageConnector connector = new LocalStorageConnector(root);
		StoragePath aliasPath = StoragePath.of("alias.txt");

		assertThrows(
				ItemAlreadyExistsException.class,
				() -> connector.move(
						new ItemId("real.txt"), aliasPath, WriteMode.CREATE_ONLY));
		assertTrue(Files.isSymbolicLink(aliasFile));
		assertEquals("same content", Files.readString(realFile));

		StorageItem moved = connector.move(
				new ItemId("real.txt"), aliasPath, WriteMode.OVERWRITE);
		assertEquals(new ItemId("alias.txt"), moved.id());
		assertEquals(aliasPath, moved.path());
		assertEquals("alias.txt", moved.name());
		assertTrue(Files.isSymbolicLink(aliasFile));
		assertEquals("same content", Files.readString(realFile));
		assertEquals(Optional.of(moved), connector.findByPath(aliasPath));
	}

	@Test
	void rejectsMovingFolderIntoResolvedDescendantThroughSymlinkAlias() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path docs = Files.createDirectory(root.resolve("docs"));
		Path aliasDocs = root.resolve("alias-docs");
		createSymbolicLinkOrSkip(aliasDocs, docs);
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("docs"),
						StoragePath.of("alias-docs/moved"),
						WriteMode.CREATE_ONLY));
		assertTrue(Files.isDirectory(docs, LinkOption.NOFOLLOW_LINKS));
		assertTrue(Files.isSymbolicLink(aliasDocs));
		assertFalse(Files.exists(root.resolve("docs/moved"), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	@EnabledOnOs({OS.LINUX, OS.MAC})
	void rejectsUnsupportedSpecialSourceEntries() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path socketPath = root.resolve("socket");
		try (ServerSocketChannel server = openUnixSocketOrSkip(socketPath)) {
			LocalStorageConnector connector = new LocalStorageConnector(root);

			for (WriteMode mode : WriteMode.values()) {
				assertThrows(
						ConnectorIOException.class,
						() -> connector.move(
								new ItemId("socket"),
								StoragePath.of("moved"),
								mode));
				assertTrue(Files.exists(socketPath, LinkOption.NOFOLLOW_LINKS));
				assertFalse(Files.exists(root.resolve("moved"), LinkOption.NOFOLLOW_LINKS));
			}
		}
	}

	@Test
	void createOnlyUsesNoAtomicOrReplaceOptions() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("source.txt"), "source content");
		List<List<CopyOption>> calls = new ArrayList<>();
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					Files.move(source, destination, options);
				});

		connector.move(
				new ItemId("source.txt"),
				StoragePath.of("target.txt"),
				WriteMode.CREATE_ONLY);

		assertEquals(1, calls.size());
		assertEquals(List.of(), calls.get(0));
		assertEquals("source content", Files.readString(root.resolve("target.txt")));
		assertFalse(Files.exists(root.resolve("source.txt"), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	void overwriteAttemptsAtomicReplace() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("source.txt"), "replacement");
		Files.writeString(root.resolve("target.txt"), "original");
		List<List<CopyOption>> calls = new ArrayList<>();
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					Files.move(source, destination, options);
				});

		FileItem moved = (FileItem) connector.move(
				new ItemId("source.txt"),
				StoragePath.of("target.txt"),
				WriteMode.OVERWRITE);

		assertEquals(1, calls.size());
		assertTrue(calls.get(0).contains(StandardCopyOption.ATOMIC_MOVE));
		assertTrue(calls.get(0).contains(StandardCopyOption.REPLACE_EXISTING));
		assertEquals("replacement", Files.readString(root.resolve("target.txt")));
		assertFalse(Files.exists(root.resolve("source.txt"), LinkOption.NOFOLLOW_LINKS));
		assertEquals(new ItemId("target.txt"), moved.id());
	}

	@Test
	void overwriteAtomicMoveNotSupportedFallsBackToNonAtomicReplace() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("source.txt"), "replacement");
		Files.writeString(root.resolve("target.txt"), "original");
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

		connector.move(
				new ItemId("source.txt"),
				StoragePath.of("target.txt"),
				WriteMode.OVERWRITE);

		assertEquals(2, calls.size());
		assertTrue(calls.get(0).contains(StandardCopyOption.ATOMIC_MOVE));
		assertTrue(calls.get(0).contains(StandardCopyOption.REPLACE_EXISTING));
		assertEquals(List.of(StandardCopyOption.REPLACE_EXISTING), calls.get(1));
		assertEquals("replacement", Files.readString(root.resolve("target.txt")));
		assertFalse(Files.exists(root.resolve("source.txt"), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	void overwriteUnsupportedOperationFallsBackToNonAtomicReplace() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("source.txt"), "replacement");
		Files.writeString(root.resolve("target.txt"), "original");
		List<List<CopyOption>> calls = new ArrayList<>();
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (source, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						throw new UnsupportedOperationException("atomic move unsupported");
					}
					Files.move(source, destination, options);
				});

		connector.move(
				new ItemId("source.txt"),
				StoragePath.of("target.txt"),
				WriteMode.OVERWRITE);

		assertEquals(2, calls.size());
		assertTrue(calls.get(0).contains(StandardCopyOption.ATOMIC_MOVE));
		assertTrue(calls.get(0).contains(StandardCopyOption.REPLACE_EXISTING));
		assertEquals(List.of(StandardCopyOption.REPLACE_EXISTING), calls.get(1));
		assertEquals("replacement", Files.readString(root.resolve("target.txt")));
		assertFalse(Files.exists(root.resolve("source.txt"), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	void createOnlyFileAlreadyExistsRaceMapsToAlreadyExistsAndPreservesSource()
			throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path source = Files.writeString(root.resolve("source.txt"), "source content");
		List<List<CopyOption>> calls = new ArrayList<>();
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (sourcePath, destination, options) -> {
					calls.add(List.of(options));
					Files.writeString(destination, "raced destination");
					throw new FileAlreadyExistsException(
							destination.toString(), null, "destination raced into existence");
				});

		assertThrows(
				ItemAlreadyExistsException.class,
				() -> connector.move(
						new ItemId("source.txt"),
						StoragePath.of("target.txt"),
						WriteMode.CREATE_ONLY));

		assertEquals(1, calls.size());
		assertEquals(List.of(), calls.get(0));
		assertEquals("source content", Files.readString(source));
		assertEquals("raced destination", Files.readString(root.resolve("target.txt")));
	}

	@Test
	void createOnlyMoveFailureIsMappedToConnectorIOException() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path source = Files.writeString(root.resolve("source.txt"), "source content");
		IOException moveFailure = new IOException("simulated source move failure");
		List<List<CopyOption>> calls = new ArrayList<>();
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (sourcePath, destination, options) -> {
					calls.add(List.of(options));
					throw moveFailure;
				});

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("source.txt"),
						StoragePath.of("target.txt"),
						WriteMode.CREATE_ONLY));

		assertSame(moveFailure, failure.getCause());
		assertEquals(1, calls.size());
		assertEquals(List.of(), calls.get(0));
		assertEquals("source content", Files.readString(source));
		assertFalse(Files.exists(root.resolve("target.txt"), LinkOption.NOFOLLOW_LINKS));
	}

	@Test
	void overwriteArbitraryAtomicMoveFailureDoesNotFallBack() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path source = Files.writeString(root.resolve("source.txt"), "source content");
		Path target = Files.writeString(root.resolve("target.txt"), "target content");
		IOException atomicFailure = new IOException("simulated atomic move failure");
		List<List<CopyOption>> calls = new ArrayList<>();
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (sourcePath, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						throw atomicFailure;
					}
					throw new AssertionError("non-atomic fallback must not be attempted");
				});

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("source.txt"),
						StoragePath.of("target.txt"),
						WriteMode.OVERWRITE));

		assertSame(atomicFailure, failure.getCause());
		assertEquals(1, calls.size());
		assertTrue(calls.get(0).contains(StandardCopyOption.ATOMIC_MOVE));
		assertTrue(calls.get(0).contains(StandardCopyOption.REPLACE_EXISTING));
		assertEquals("source content", Files.readString(source));
		assertEquals("target content", Files.readString(target));
	}

	@Test
	void overwriteFallbackUnsupportedOperationIsMappedToConnectorIOException() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path source = Files.writeString(root.resolve("source.txt"), "source content");
		Path target = Files.writeString(root.resolve("target.txt"), "target content");
		AtomicMoveNotSupportedException atomicFailure =
				new AtomicMoveNotSupportedException(
						source.toString(), target.toString(), "atomic unsupported");
		UnsupportedOperationException fallbackFailure =
				new UnsupportedOperationException("fallback move unsupported");
		List<List<CopyOption>> calls = new ArrayList<>();
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (sourcePath, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						throw atomicFailure;
					}
					throw fallbackFailure;
				});

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("source.txt"),
						StoragePath.of("target.txt"),
						WriteMode.OVERWRITE));

		assertSame(fallbackFailure, failure.getCause());
		assertEquals(1, failure.getCause().getSuppressed().length);
		assertSame(atomicFailure, failure.getCause().getSuppressed()[0]);
		assertEquals(2, calls.size());
		assertTrue(calls.get(0).contains(StandardCopyOption.ATOMIC_MOVE));
		assertTrue(calls.get(0).contains(StandardCopyOption.REPLACE_EXISTING));
		assertEquals(List.of(StandardCopyOption.REPLACE_EXISTING), calls.get(1));
		assertEquals("source content", Files.readString(source));
		assertEquals("target content", Files.readString(target));
	}

	@Test
	void overwriteFallbackFailureIsMappedAndRetainsAtomicFailure() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path source = Files.writeString(root.resolve("source.txt"), "source content");
		Path target = Files.writeString(root.resolve("target.txt"), "target content");
		AtomicMoveNotSupportedException atomicFailure =
				new AtomicMoveNotSupportedException(
						source.toString(), target.toString(), "atomic unsupported");
		FileSystemException fallbackFailure = new FileSystemException("simulated cross-device failure");
		List<List<CopyOption>> calls = new ArrayList<>();
		LocalStorageConnector connector =
				new LocalStorageConnector(root, false, (sourcePath, destination, options) -> {
					calls.add(List.of(options));
					if (List.of(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
						throw atomicFailure;
					}
					throw fallbackFailure;
				});

		ConnectorIOException failure = assertThrows(
				ConnectorIOException.class,
				() -> connector.move(
						new ItemId("source.txt"),
						StoragePath.of("target.txt"),
						WriteMode.OVERWRITE));

		assertSame(fallbackFailure, failure.getCause());
		assertEquals(1, failure.getCause().getSuppressed().length);
		assertSame(atomicFailure, failure.getCause().getSuppressed()[0]);
		assertEquals(2, calls.size());
		assertEquals(List.of(StandardCopyOption.REPLACE_EXISTING), calls.get(1));
		assertEquals("source content", Files.readString(source));
		assertEquals("target content", Files.readString(target));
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
