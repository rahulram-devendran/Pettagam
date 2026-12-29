package com.pettagam.core.change;

import java.util.Objects;

/**
 * Opaque change-feed checkpoint token used by {@link ChangeFeedConnector} to resume
 * incremental change polling.
 *
 * <p>Distinct from listing pagination tokens in {@link com.pettagam.core.model.PageRequest}
 * and {@link com.pettagam.core.model.PageResponse}; only {@code ChangeToken}s are intended to be
 * persisted across sync runs by the migration engine.
 */
public record ChangeToken(String value) {

	public ChangeToken {
		Objects.requireNonNull(value, "ChangeToken value must not be null");
		if (value.isBlank()) {
			throw new IllegalArgumentException("ChangeToken value must not be blank");
		}
	}
}
