package com.pettagam.core.io;

import com.pettagam.core.model.StoragePath;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Parameters for streaming a file write into a {@link com.pettagam.core.connector.StorageConnector}.
 */
public record WriteRequest(
		StoragePath targetPath,
		Optional<Long> contentLength,
		Optional<String> contentType,
		Map<String, String> customMetadata,
		WriteMode writeMode) {

	public WriteRequest {
		Objects.requireNonNull(targetPath, "targetPath must not be null");
		Objects.requireNonNull(contentLength, "contentLength must not be null");
		Objects.requireNonNull(contentType, "contentType must not be null");
		Objects.requireNonNull(customMetadata, "customMetadata must not be null");
		Objects.requireNonNull(writeMode, "writeMode must not be null");
		if (targetPath.isRoot()) {
			throw new IllegalArgumentException("targetPath must not be root");
		}
		if (contentLength.isPresent() && contentLength.get() < 0) {
			throw new IllegalArgumentException("contentLength must be >= 0");
		}
		if (contentType.isPresent() && contentType.get().isBlank()) {
			throw new IllegalArgumentException("contentType must not be blank when present");
		}
		customMetadata = Map.copyOf(customMetadata);
	}
}
