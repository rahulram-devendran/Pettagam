package com.pettagam.core.connector;

import com.pettagam.core.exception.UnsupportedCapabilityException;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable set of {@link ConnectorCapability} flags advertised by a {@link StorageConnector}.
 */
public record ConnectorCapabilities(Set<ConnectorCapability> supported) {

	public ConnectorCapabilities {
		Objects.requireNonNull(supported, "supported capabilities must not be null");
		if (supported.isEmpty()) {
			supported = Set.of();
		} else {
			supported = Collections.unmodifiableSet(EnumSet.copyOf(supported));
		}
	}

	public static ConnectorCapabilities of(ConnectorCapability... capabilities) {
		Objects.requireNonNull(capabilities, "capabilities must not be null");
		EnumSet<ConnectorCapability> set = EnumSet.noneOf(ConnectorCapability.class);
		Collections.addAll(set, capabilities);
		return new ConnectorCapabilities(set);
	}

	public static ConnectorCapabilities of(Collection<ConnectorCapability> capabilities) {
		Objects.requireNonNull(capabilities, "capabilities must not be null");
		if (capabilities.isEmpty()) {
			return new ConnectorCapabilities(Set.of());
		}
		EnumSet<ConnectorCapability> copy = EnumSet.noneOf(ConnectorCapability.class);
		for (ConnectorCapability capability : capabilities) {
			copy.add(Objects.requireNonNull(capability, "capability element must not be null"));
		}
		return new ConnectorCapabilities(copy);
	}

	public boolean supports(ConnectorCapability capability) {
		Objects.requireNonNull(capability, "capability must not be null");
		return supported.contains(capability);
	}

	public void require(String connectorType, ConnectorCapability capability) {
		if (!supports(capability)) {
			throw new UnsupportedCapabilityException(connectorType, capability);
		}
	}
}
