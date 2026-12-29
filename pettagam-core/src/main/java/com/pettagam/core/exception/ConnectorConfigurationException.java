package com.pettagam.core.exception;

/**
 * Invalid connector configuration (e.g., missing root directory, invalid bucket/prefix, or path escape).
 */
public class ConnectorConfigurationException extends ConnectorException {

	public ConnectorConfigurationException(String connectorType, String message) {
		super(connectorType, message);
	}

	public ConnectorConfigurationException(String connectorType, String message, Throwable cause) {
		super(connectorType, message, cause);
	}
}
