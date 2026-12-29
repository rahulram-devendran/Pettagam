package com.pettagam.core.exception;

/**
 * Thrown when a requested file or folder does not exist.
 */
public class ItemNotFoundException extends ConnectorException {

	public ItemNotFoundException(String connectorType, String message) {
		super(connectorType, message);
	}

	public ItemNotFoundException(String connectorType, String message, Throwable cause) {
		super(connectorType, message, cause);
	}
}
