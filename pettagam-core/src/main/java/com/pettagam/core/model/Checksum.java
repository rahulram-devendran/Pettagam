package com.pettagam.core.model;

import java.util.Objects;

/**
 * Verified content digest for a file. Provider-specific ETags or version tokens that are
 * not guaranteed to be cryptographic content hashes must not be represented as {@code Checksum}.
 */
public record Checksum(Algorithm algorithm, String value) {

	public enum Algorithm {
		MD5,
		SHA1,
		SHA256,
		CRC32C,
		OTHER
	}

	public Checksum {
		Objects.requireNonNull(algorithm, "Checksum algorithm must not be null");
		Objects.requireNonNull(value, "Checksum value must not be null");
		if (value.isBlank()) {
			throw new IllegalArgumentException("Checksum value must not be blank");
		}
	}
}
