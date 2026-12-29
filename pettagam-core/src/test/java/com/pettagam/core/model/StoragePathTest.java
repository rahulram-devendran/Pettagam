package com.pettagam.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class StoragePathTest {

	@Test
	void normalizesSlashesAndRoot() {
		assertTrue(StoragePath.ROOT.isRoot());
		assertEquals("", StoragePath.of("/").value());
		assertEquals("", StoragePath.of("///").value());
		assertEquals("reports/2026/q1.pdf", StoragePath.of("/reports\\2026/q1.pdf/").value());
		assertEquals("file.txt", StoragePath.of("file.txt").value());
		assertEquals(Optional.of(StoragePath.ROOT), StoragePath.of("file.txt").parent());
	}

	@Test
	void preservesLegitimateSpacesInFilenames() {
		StoragePath spaced = StoragePath.of("/dir / file .txt");
		assertEquals("dir / file .txt", spaced.value());
		assertEquals(" file .txt", spaced.name());
		assertEquals(List.of("dir ", " file .txt"), spaced.segments());
	}

	@Test
	void resolvesParentNameAndSegments() {
		StoragePath path = StoragePath.ROOT.resolve("reports").resolve("2026/q1.pdf");
		assertFalse(path.isRoot());
		assertEquals("reports/2026/q1.pdf", path.value());
		assertEquals("q1.pdf", path.name());
		assertEquals(List.of("reports", "2026", "q1.pdf"), path.segments());
		assertEquals(Optional.of(StoragePath.of("reports/2026")), path.parent());
		assertEquals(Optional.of(StoragePath.ROOT), StoragePath.of("reports").parent());
		assertEquals(Optional.empty(), StoragePath.ROOT.parent());
	}

	@Test
	void rejectsTraversalEmptyAndWhitespaceOnlySegments() {
		assertThrows(IllegalArgumentException.class, () -> StoragePath.of("../secret.txt"));
		assertThrows(IllegalArgumentException.class, () -> StoragePath.of("reports/../secret.txt"));
		assertThrows(IllegalArgumentException.class, () -> StoragePath.of("reports/./q1.pdf"));
		assertThrows(IllegalArgumentException.class, () -> StoragePath.of("reports//q1.pdf"));
		assertThrows(IllegalArgumentException.class, () -> StoragePath.of("reports/   /q1.pdf"));
		assertThrows(IllegalArgumentException.class, () -> StoragePath.of("   "));
		assertThrows(NullPointerException.class, () -> StoragePath.of(null));
	}
}
