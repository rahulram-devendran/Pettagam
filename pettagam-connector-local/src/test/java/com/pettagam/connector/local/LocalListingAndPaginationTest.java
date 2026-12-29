package com.pettagam.connector.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pettagam.core.exception.ConnectorIOException;
import com.pettagam.core.exception.ItemNotFoundException;
import com.pettagam.core.model.FileItem;
import com.pettagam.core.model.FolderItem;
import com.pettagam.core.model.ItemId;
import com.pettagam.core.model.PageRequest;
import com.pettagam.core.model.PageResponse;
import com.pettagam.core.model.StorageItem;
import com.pettagam.core.model.StoragePath;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalListingAndPaginationTest {

	@TempDir
	Path tempDir;

	@Test
	void listsEmptyDirectory() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("empty"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		PageResponse<StorageItem> page = connector.list(StoragePath.ROOT, PageRequest.first(10));
		assertTrue(page.items().isEmpty());
		assertFalse(page.hasMore());
		assertTrue(page.nextToken().isEmpty());
	}

	@Test
	void listsFilesAndFoldersNonRecursivelyWithMetadataAndIds() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("vault"));
		Files.writeString(root.resolve("alpha.txt"), "hello");
		Path docs = Files.createDirectory(root.resolve("docs"));
		Files.writeString(docs.resolve("nested.txt"), "inside docs");

		LocalStorageConnector connector = new LocalStorageConnector(root);
		PageResponse<StorageItem> rootPage = connector.list(StoragePath.ROOT, PageRequest.first(10));

		assertFalse(rootPage.hasMore());
		assertEquals(2, rootPage.items().size());

		FileItem file = (FileItem) rootPage.items().get(0);
		assertEquals("alpha.txt", file.name());
		assertEquals(StoragePath.of("alpha.txt"), file.path());
		assertEquals(new ItemId("alpha.txt"), file.id());
		assertEquals(5L, file.metadata().sizeBytes().orElseThrow());
		assertTrue(file.metadata().lastModifiedAt().isPresent());
		assertTrue(file.metadata().createdAt().isPresent());

		FolderItem folder = (FolderItem) rootPage.items().get(1);
		assertEquals("docs", folder.name());
		assertEquals(StoragePath.of("docs"), folder.path());
		assertEquals(new ItemId("docs"), folder.id());
		assertTrue(folder.lastModifiedAt().isPresent());

		PageResponse<StorageItem> docsPage = connector.list(StoragePath.of("docs"), PageRequest.first(10));
		assertEquals(1, docsPage.items().size());
		assertEquals("nested.txt", docsPage.items().getFirst().name());
		assertEquals(new ItemId("docs/nested.txt"), docsPage.items().getFirst().id());
	}

	@Test
	void sortsDeterministicallyWithSpacesAndUnicodeAcrossPagesWithoutDuplicates() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("paged"));
		List<String> expectedNames = new ArrayList<>(List.of(
				" spaced.txt",
				"a-file.txt",
				"b-file.txt",
				"café.txt",
				"z-file.txt",
				"பெட்டகம்.txt"));
		for (String name : expectedNames) {
			Files.writeString(root.resolve(name), name);
		}
		expectedNames.sort(String::compareTo);

		LocalStorageConnector connector = new LocalStorageConnector(root);

		List<String> collectedNames = new ArrayList<>();
		PageResponse<StorageItem> page1 = connector.list(StoragePath.ROOT, PageRequest.first(2));
		assertEquals(2, page1.items().size());
		assertTrue(page1.hasMore());
		page1.items().forEach(i -> collectedNames.add(i.name()));

		PageResponse<StorageItem> page2 = connector.list(
				StoragePath.ROOT, PageRequest.next(page1.nextToken().orElseThrow(), 2));
		assertEquals(2, page2.items().size());
		assertTrue(page2.hasMore());
		page2.items().forEach(i -> collectedNames.add(i.name()));

		// Exact final page (2 remaining items for pageSize=2 -> hasMore must be false)
		PageResponse<StorageItem> page3 = connector.list(
				StoragePath.ROOT, PageRequest.next(page2.nextToken().orElseThrow(), 2));
		assertEquals(2, page3.items().size());
		assertFalse(page3.hasMore());
		assertTrue(page3.nextToken().isEmpty());
		page3.items().forEach(i -> collectedNames.add(i.name()));

		assertEquals(expectedNames, collectedNames);
		assertEquals(Set.copyOf(expectedNames), new HashSet<>(collectedNames));
	}

	@Test
	void rejectsMalformedAndUnsupportedTokens() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("tokens"));
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(ConnectorIOException.class, () -> connector.list(StoragePath.ROOT, PageRequest.next("bad", 5)));
		assertThrows(ConnectorIOException.class, () -> connector.list(StoragePath.ROOT, PageRequest.next("v2:YWJj", 5)));
		assertThrows(ConnectorIOException.class, () -> connector.list(StoragePath.ROOT, PageRequest.next("v1:", 5)));
		assertThrows(ConnectorIOException.class, () -> connector.list(StoragePath.ROOT, PageRequest.next("v1:!!!", 5)));
		assertThrows(ConnectorIOException.class, () -> connector.list(StoragePath.ROOT, PageRequest.next("v1:_w", 5)));
	}

	@Test
	void rejectsMissingDirectoryAndRegularFileTarget() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Files.writeString(root.resolve("file.txt"), "content");
		LocalStorageConnector connector = new LocalStorageConnector(root);

		assertThrows(
				ItemNotFoundException.class,
				() -> connector.list(StoragePath.of("missing"), PageRequest.first(10)));
		assertThrows(
				ConnectorIOException.class,
				() -> connector.list(StoragePath.of("file.txt"), PageRequest.first(10)));
	}

	@Test
	void handlesInternalSymlinksAndRejectsEscapingSymlinks() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path realFile = Files.writeString(root.resolve("real.txt"), "data");
		Path outsideFile = Files.writeString(tempDir.resolve("outside.txt"), "secret");

		Path internalLink = root.resolve("alias.txt");
		try {
			Files.createSymbolicLink(internalLink, realFile);
		} catch (UnsupportedOperationException | IOException ex) {
			Assumptions.assumeTrue(false, "OS/user does not permit creating symbolic links: " + ex.getMessage());
			return;
		}

		LocalStorageConnector connector = new LocalStorageConnector(root);
		PageResponse<StorageItem> internalPage = connector.list(StoragePath.ROOT, PageRequest.first(10));
		assertEquals(2, internalPage.items().size());
		assertEquals(List.of("alias.txt", "real.txt"), internalPage.items().stream().map(StorageItem::name).toList());

		Files.createSymbolicLink(root.resolve("escape.txt"), outsideFile);
		assertThrows(ConnectorIOException.class, () -> connector.list(StoragePath.ROOT, PageRequest.first(10)));
	}
}
