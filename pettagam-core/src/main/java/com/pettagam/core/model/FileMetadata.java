package com.pettagam.core.model;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable metadata for a file item.
 *
 * <p>{@code eTag} holds a provider-specific entity/version tag and must not be assumed to be
 * a verified content checksum; verified content digests belong in {@code checksum}.
 */
public record FileMetadata(
		Optional<Long> sizeBytes,
		Optional<Instant> createdAt,
		Optional<Instant> lastModifiedAt,
		Optional<String> contentType,
		Optional<String> eTag,
		Optional<Checksum> checksum,
		Map<String, String> customMetadata) {

	public FileMetadata {
		Objects.requireNonNull(sizeBytes, "sizeBytes must not be null");
		Objects.requireNonNull(createdAt, "createdAt must not be null");
		Objects.requireNonNull(lastModifiedAt, "lastModifiedAt must not be null");
		Objects.requireNonNull(contentType, "contentType must not be null");
		Objects.requireNonNull(eTag, "eTag must not be null");
		Objects.requireNonNull(checksum, "checksum must not be null");
		Objects.requireNonNull(customMetadata, "customMetadata must not be null");
		if (sizeBytes.isPresent() && sizeBytes.get() < 0) {
			throw new IllegalArgumentException("sizeBytes must be >= 0");
		}
		if (contentType.isPresent() && contentType.get().isBlank()) {
			throw new IllegalArgumentException("contentType must not be blank when present");
		}
		if (eTag.isPresent() && eTag.get().isBlank()) {
			throw new IllegalArgumentException("eTag must not be blank when present");
		}
		customMetadata = Map.copyOf(customMetadata);
	}

	public static FileMetadata empty() {
		return new FileMetadata(
				Optional.empty(),
				Optional.empty(),
				Optional.empty(),
				Optional.empty(),
				Optional.empty(),
				Optional.empty(),
				Map.of());
	}
}
