package com.pettagam.core.exception;

import java.util.Objects;

/**
 * Base exception for failures originating from a storage connector.
 */
public class ConnectorException extends PettagamException {

	private final String connectorType;

	public ConnectorException(String connectorType, String message) {
		super(message);
		this.connectorType = requireConnectorType(connectorType);
	}

	public ConnectorException(String connectorType, String message, Throwable cause) {
		super(message, cause);
		this.connectorType = requireConnectorType(connectorType);
	}

	public String connectorType() {
		return connectorType;
	}

	private static String requireConnectorType(String connectorType) {
		Objects.requireNonNull(connectorType, "connectorType must not be null");
		if (connectorType.isBlank()) {
			throw new IllegalArgumentException("connectorType must not be blank");
		}
		return connectorType;
	}
}
