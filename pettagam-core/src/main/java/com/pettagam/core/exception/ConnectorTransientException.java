package com.pettagam.core.exception;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Retryable connector failure (for example, network timeouts, HTTP 429 throttling, or 5xx errors).
 */
public class ConnectorTransientException extends ConnectorException {

	private final Optional<Duration> retryAfter;

	public ConnectorTransientException(String connectorType, String message) {
		this(connectorType, message, null, Optional.empty());
	}

	public ConnectorTransientException(String connectorType, String message, Throwable cause) {
		this(connectorType, message, cause, Optional.empty());
	}

	public ConnectorTransientException(
			String connectorType,
			String message,
			Throwable cause,
			Optional<Duration> retryAfter) {
		super(connectorType, message, cause);
		Objects.requireNonNull(retryAfter, "retryAfter must not be null");
		if (retryAfter.isPresent() && retryAfter.get().isNegative()) {
			throw new IllegalArgumentException("retryAfter must not be negative");
		}
		this.retryAfter = retryAfter;
	}

	public Optional<Duration> retryAfter() {
		return retryAfter;
	}
}
