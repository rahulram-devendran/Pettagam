package com.pettagam.core.exception;

/**
 * Authentication or authorization failure against a storage provider (e.g., HTTP 401/403).
 */
public class ConnectorAuthenticationException extends ConnectorException {

	public ConnectorAuthenticationException(String connectorType, String message) {
		super(connectorType, message);
	}

	public ConnectorAuthenticationException(String connectorType, String message, Throwable cause) {
		super(connectorType, message, cause);
	}
}
