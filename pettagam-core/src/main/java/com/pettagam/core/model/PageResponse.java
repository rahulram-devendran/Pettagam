package com.pettagam.core.model;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable page of listing results with an optional opaque continuation token.
 */
public record PageResponse<T>(List<T> items, Optional<String> nextToken) {

	public PageResponse {
		Objects.requireNonNull(items, "items must not be null");
		Objects.requireNonNull(nextToken, "nextToken must not be null");
		if (nextToken.isPresent() && nextToken.get().isBlank()) {
			throw new IllegalArgumentException("nextToken must not be blank when present");
		}
		items = List.copyOf(items);
	}

	public boolean hasMore() {
		return nextToken.isPresent();
	}
}
