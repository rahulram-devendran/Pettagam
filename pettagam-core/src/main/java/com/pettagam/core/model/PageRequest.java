package com.pettagam.core.model;

import java.util.Objects;
import java.util.Optional;

/**
 * Pagination request using an opaque listing continuation token.
 *
 * <p>Listing continuation tokens are distinct from {@code ChangeToken}s used by change feeds
 * and must not be persisted for incremental synchronization.
 */
public record PageRequest(Optional<String> continuationToken, int pageSize) {

	public PageRequest {
		Objects.requireNonNull(continuationToken, "continuationToken must not be null");
		if (continuationToken.isPresent() && continuationToken.get().isBlank()) {
			throw new IllegalArgumentException("continuationToken must not be blank when present");
		}
		if (pageSize <= 0) {
			throw new IllegalArgumentException("pageSize must be > 0");
		}
	}

	public static PageRequest first(int pageSize) {
		return new PageRequest(Optional.empty(), pageSize);
	}

	public static PageRequest next(String continuationToken, int pageSize) {
		return new PageRequest(Optional.of(continuationToken), pageSize);
	}
}
