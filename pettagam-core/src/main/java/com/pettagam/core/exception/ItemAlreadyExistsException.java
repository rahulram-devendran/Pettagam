package com.pettagam.core.exception;

/**
 * Thrown when a target already exists under {@link com.pettagam.core.io.WriteMode#CREATE_ONLY}.
 */
public class ItemAlreadyExistsException extends ConnectorException {

	public ItemAlreadyExistsException(String connectorType, String message) {
		super(connectorType, message);
	}

	public ItemAlreadyExistsException(String connectorType, String message, Throwable cause) {
		super(connectorType, message, cause);
	}
}
