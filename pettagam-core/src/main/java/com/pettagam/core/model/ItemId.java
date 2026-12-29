package com.pettagam.core.model;

import java.util.Objects;

/**
 * Opaque, provider-specific identifier for a storage item (for example, an S3 object key,
 * a normalized local relative path, or a cloud drive item ID).
 */
public record ItemId(String value) {

	public ItemId {
		Objects.requireNonNull(value, "ItemId value must not be null");
		if (value.isBlank()) {
			throw new IllegalArgumentException("ItemId value must not be blank");
		}
	}
}
