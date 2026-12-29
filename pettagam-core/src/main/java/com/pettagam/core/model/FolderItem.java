package com.pettagam.core.model;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable representation of a folder or virtual prefix in a storage system.
 *
 * <p><strong>Root-folder naming rule:</strong> When {@code path.isRoot()} is {@code true},
 * {@code name} must be empty ({@code ""}). For all non-root folders, {@code name} must be
 * non-blank.
 */
public record FolderItem(
		ItemId id,
		StoragePath path,
		String name,
		Optional<Instant> lastModifiedAt,
		Map<String, String> customMetadata) implements StorageItem {

	public FolderItem {
		Objects.requireNonNull(id, "id must not be null");
		Objects.requireNonNull(path, "path must not be null");
		Objects.requireNonNull(name, "name must not be null");
		Objects.requireNonNull(lastModifiedAt, "lastModifiedAt must not be null");
		Objects.requireNonNull(customMetadata, "customMetadata must not be null");
		if (path.isRoot()) {
			if (!name.isEmpty()) {
				throw new IllegalArgumentException("Root FolderItem name must be empty");
			}
		} else if (name.isBlank()) {
			throw new IllegalArgumentException("FolderItem name must not be blank");
		}
		customMetadata = Map.copyOf(customMetadata);
	}

	@Override
	public ItemType type() {
		return ItemType.FOLDER;
	}
}
