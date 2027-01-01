package com.pettagam.connector.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pettagam.core.connector.ConnectorCapability;
import com.pettagam.core.exception.UnsupportedCapabilityException;
import com.pettagam.core.model.FileItem;
import com.pettagam.core.model.ItemId;
import com.pettagam.core.model.MetadataUpdate;
import com.pettagam.core.model.StoragePath;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalUpdateMetadataTest {

	@TempDir
	Path tempDir;

	@Test
	void reportsUnsupportedCapabilityForExistingFileWithoutMutatingFile() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		Path file = Files.writeString(root.resolve("note.txt"), "persisted content");
		LocalStorageConnector connector = new LocalStorageConnector(root);
		MetadataUpdate update = new MetadataUpdate(
				Optional.of("text/plain"),
				Map.of("author", "tester"));

		UnsupportedCapabilityException failure = assertThrows(
				UnsupportedCapabilityException.class,
				() -> connector.updateMetadata(new ItemId("note.txt"), update));

		assertEquals(ConnectorCapability.UPDATE_METADATA, failure.capability());
		assertEquals("local", failure.connectorType());
		assertTrue(Files.exists(file, LinkOption.NOFOLLOW_LINKS));
		assertEquals(
				"persisted content",
				Files.readString(file, StandardCharsets.UTF_8));
		FileItem item = (FileItem) connector.findByPath(StoragePath.of("note.txt")).orElseThrow();
		assertTrue(item.metadata().contentType().isEmpty());
		assertTrue(item.metadata().customMetadata().isEmpty());
	}

	@Test
	void reportsUnsupportedCapabilityBeforeInspectingArgumentsOrIds() throws IOException {
		Path root = Files.createDirectory(tempDir.resolve("root"));
		LocalStorageConnector connector = new LocalStorageConnector(root);
		MetadataUpdate update = new MetadataUpdate(Optional.empty(), Map.of());

		for (ItemId id : List.of(
				new ItemId("/"),
				new ItemId("missing.txt"),
				new ItemId("../outside.txt"))) {
			UnsupportedCapabilityException failure = assertThrows(
					UnsupportedCapabilityException.class,
					() -> connector.updateMetadata(id, update));
			assertEquals(ConnectorCapability.UPDATE_METADATA, failure.capability());
		}

		assertThrows(
				UnsupportedCapabilityException.class,
				() -> connector.updateMetadata(null, update));
		assertThrows(
				UnsupportedCapabilityException.class,
				() -> connector.updateMetadata(new ItemId("missing.txt"), null));
		assertThrows(
				UnsupportedCapabilityException.class,
				() -> connector.updateMetadata(null, null));
	}
}
