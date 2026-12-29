package com.pettagam.core.exception;

/**
 * Non-retryable storage or stream I/O failure.
 */
public class ConnectorIOException extends ConnectorException {

	public ConnectorIOException(String connectorType, String message) {
		super(connectorType, message);
	}

	public ConnectorIOException(String connectorType, String message, Throwable cause) {
		super(connectorType, message, cause);
	}
}
