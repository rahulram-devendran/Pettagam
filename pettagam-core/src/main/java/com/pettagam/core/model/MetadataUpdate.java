package com.pettagam.core.model;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Request payload for in-place metadata updates on a file.
 */
public record MetadataUpdate(
		Optional<String> contentType,
		Map<String, String> customMetadata) {

	public MetadataUpdate {
		Objects.requireNonNull(contentType, "contentType must not be null");
		Objects.requireNonNull(customMetadata, "customMetadata must not be null");
		if (contentType.isPresent() && contentType.get().isBlank()) {
			throw new IllegalArgumentException("contentType must not be blank when present");
		}
		customMetadata = Map.copyOf(customMetadata);
	}
}
