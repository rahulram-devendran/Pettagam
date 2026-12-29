package com.pettagam.core.model;

import java.util.Objects;

/**
 * Immutable representation of a file in a storage system.
 */
public record FileItem(
		ItemId id,
		StoragePath path,
		String name,
		FileMetadata metadata) implements StorageItem {

	public FileItem {
		Objects.requireNonNull(id, "id must not be null");
		Objects.requireNonNull(path, "path must not be null");
		Objects.requireNonNull(name, "name must not be null");
		Objects.requireNonNull(metadata, "metadata must not be null");
		if (name.isBlank()) {
			throw new IllegalArgumentException("FileItem name must not be blank");
		}
	}

	@Override
	public ItemType type() {
		return ItemType.FILE;
	}
}
