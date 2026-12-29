package com.pettagam.core.change;

import java.util.Optional;

/**
 * Optional extension interface for {@link com.pettagam.core.connector.StorageConnector}
 * implementations that advertise {@link com.pettagam.core.connector.ConnectorCapability#CHANGE_FEED}.
 */
public interface ChangeFeedConnector {

	/**
	 * Polls incremental changes starting from {@code changeToken} (or establishes an initial
	 * baseline/page when {@code changeToken} is empty).
	 */
	ChangeFeedPage pollChanges(Optional<ChangeToken> changeToken, int maxEvents);
}
