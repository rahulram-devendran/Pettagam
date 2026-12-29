package com.pettagam.core.exception;

import com.pettagam.core.connector.ConnectorCapability;
import java.util.Objects;

/**
 * Thrown when an operation requires a {@link ConnectorCapability} not supported by the connector.
 */
public class UnsupportedCapabilityException extends ConnectorException {

	private final ConnectorCapability capability;

	public UnsupportedCapabilityException(String connectorType, ConnectorCapability capability) {
		super(connectorType, "Connector '" + connectorType + "' does not support capability: " + capability);
		this.capability = Objects.requireNonNull(capability, "capability must not be null");
	}

	public ConnectorCapability capability() {
		return capability;
	}
}
