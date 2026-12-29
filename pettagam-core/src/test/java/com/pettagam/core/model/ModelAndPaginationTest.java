package com.pettagam.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pettagam.core.change.ChangeEvent;
import com.pettagam.core.change.ChangeFeedPage;
import com.pettagam.core.change.ChangeToken;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ModelAndPaginationTest {

	@Test
	void itemIdAndChecksumValidateArguments() {
		assertThrows(NullPointerException.class, () -> new ItemId(null));
		assertThrows(IllegalArgumentException.class, () -> new ItemId("  "));
		assertThrows(NullPointerException.class, () -> new Checksum(null, "abc"));
		assertThrows(NullPointerException.class, () -> new Checksum(Checksum.Algorithm.SHA256, null));
		assertThrows(IllegalArgumentException.class, () -> new Checksum(Checksum.Algorithm.SHA256, " "));
	}

	@Test
	void fileMetadataDefensivelyCopiesCustomMetadataAndValidatesFields() {
		Map<String, String> mutable = new HashMap<>();
		mutable.put("author", "deva");

		FileMetadata metadata = new FileMetadata(
				Optional.of(128L),
				Optional.empty(),
				Optional.of(Instant.EPOCH),
				Optional.of("application/pdf"),
				Optional.of("\"etag-1\""),
				Optional.of(new Checksum(Checksum.Algorithm.SHA256, "abc123")),
				mutable);

		mutable.put("author", "mutated");
		assertEquals("deva", metadata.customMetadata().get("author"));
		assertThrows(UnsupportedOperationException.class, () -> metadata.customMetadata().put("k", "v"));

		assertThrows(IllegalArgumentException.class, () -> new FileMetadata(
				Optional.of(-1L),
				Optional.empty(),
				Optional.empty(),
				Optional.empty(),
				Optional.empty(),
				Optional.empty(),
				Map.of()));
		assertThrows(IllegalArgumentException.class, () -> new FileMetadata(
				Optional.empty(),
				Optional.empty(),
				Optional.empty(),
				Optional.of("  "),
				Optional.empty(),
				Optional.empty(),
				Map.of()));
		assertThrows(IllegalArgumentException.class, () -> new FileMetadata(
				Optional.empty(),
				Optional.empty(),
				Optional.empty(),
				Optional.empty(),
				Optional.of("  "),
				Optional.empty(),
				Map.of()));
	}

	@Test
	void metadataUpdateDefensivelyCopiesAndValidatesContentType() {
		Map<String, String> mutable = new HashMap<>();
		mutable.put("tier", "archive");
		MetadataUpdate update = new MetadataUpdate(Optional.of("text/plain"), mutable);
		mutable.put("tier", "hot");

		assertEquals("archive", update.customMetadata().get("tier"));
		assertThrows(UnsupportedOperationException.class, () -> update.customMetadata().put("x", "y"));
		assertThrows(IllegalArgumentException.class, () -> new MetadataUpdate(Optional.of("  "), Map.of()));
	}

	@Test
	void fileAndFolderItemsEnforceNamingRulesAndImmutability() {
		assertThrows(IllegalArgumentException.class, () -> new FileItem(
				new ItemId("id-1"),
				StoragePath.of("a.txt"),
				"  ",
				FileMetadata.empty()));

		FolderItem rootFolder = new FolderItem(
				new ItemId("root"),
				StoragePath.ROOT,
				"",
				Optional.empty(),
				Map.of());
		assertEquals(ItemType.FOLDER, rootFolder.type());

		assertThrows(IllegalArgumentException.class, () -> new FolderItem(
				new ItemId("root"),
				StoragePath.ROOT,
				"root",
				Optional.empty(),
				Map.of()));
		assertThrows(IllegalArgumentException.class, () -> new FolderItem(
				new ItemId("docs"),
				StoragePath.of("docs"),
				"  ",
				Optional.empty(),
				Map.of()));

		Map<String, String> mutable = new HashMap<>();
		mutable.put("k", "v");
		FolderItem folder = new FolderItem(
				new ItemId("docs"),
				StoragePath.of("docs"),
				"docs",
				Optional.empty(),
				mutable);
		mutable.put("k", "changed");
		assertEquals("v", folder.customMetadata().get("k"));
		assertThrows(UnsupportedOperationException.class, () -> folder.customMetadata().put("x", "y"));
	}

	@Test
	void paginationModelsValidateAndCopyItems() {
		PageRequest first = PageRequest.first(50);
		assertEquals(Optional.empty(), first.continuationToken());
		assertEquals(50, first.pageSize());

		PageRequest next = PageRequest.next("v1:ZmlsZS50eHQ", 50);
		assertEquals(Optional.of("v1:ZmlsZS50eHQ"), next.continuationToken());

		assertThrows(IllegalArgumentException.class, () -> PageRequest.first(0));
		assertThrows(IllegalArgumentException.class, () -> PageRequest.next("   ", 10));

		List<String> items = new ArrayList<>(List.of("a", "b"));
		PageResponse<String> page = new PageResponse<>(items, Optional.of("next"));
		items.add("c");
		assertEquals(List.of("a", "b"), page.items());
		assertThrows(UnsupportedOperationException.class, () -> page.items().add("d"));
		assertTrue(page.hasMore());

		assertThrows(IllegalArgumentException.class, () -> new PageResponse<>(List.of("a"), Optional.of(" ")));

		PageResponse<String> lastPage = new PageResponse<>(List.of("c"), Optional.empty());
		assertFalse(lastPage.hasMore());
	}

	@Test
	void sealedStorageItemSupportsExhaustivePatternMatching() {
		StorageItem file = new FileItem(
				new ItemId("id-1"),
				StoragePath.of("docs/readme.md"),
				"readme.md",
				FileMetadata.empty());
		StorageItem folder = new FolderItem(
				new ItemId("id-2"),
				StoragePath.of("docs"),
				"docs",
				Optional.empty(),
				Map.of());

		assertEquals("FILE:readme.md", describe(file));
		assertEquals("FOLDER:docs", describe(folder));
	}

	@Test
	void changeFeedPagePreservesCheckpointTokenEvenWhenNoMoreEvents() {
		ChangeToken token = new ChangeToken("chg-42");
		FileItem item = new FileItem(
				new ItemId("id-1"),
				StoragePath.of("a.txt"),
				"a.txt",
				FileMetadata.empty());
		ChangeEvent event = new ChangeEvent.ItemCreated(item.id(), item, Instant.EPOCH);

		ChangeFeedPage page = new ChangeFeedPage(List.of(event), token, false);
		assertFalse(page.hasMore());
		assertEquals(token, page.nextToken());
		assertEquals(1, page.events().size());
		assertThrows(IllegalArgumentException.class, () -> new ChangeToken(" "));
	}

	private static String describe(StorageItem item) {
		return switch (item) {
			case FileItem f -> "FILE:" + f.name();
			case FolderItem d -> "FOLDER:" + d.name();
		};
	}
}
