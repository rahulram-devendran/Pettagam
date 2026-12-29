package com.pettagam.core.change;

import java.util.List;
import java.util.Objects;

/**
 * Page of incremental change events returned by {@link ChangeFeedConnector#pollChanges}.
 *
 * <p>{@code nextToken} is always present—even when {@code hasMore} is {@code false}—so the
 * migration engine can persist the latest checkpoint and resume from it on subsequent polls.
 * {@code hasMore == false} indicates that the provider has reached the end of currently
 * available changes.
 */
public record ChangeFeedPage(List<ChangeEvent> events, ChangeToken nextToken, boolean hasMore) {

	public ChangeFeedPage {
		Objects.requireNonNull(events, "events must not be null");
		Objects.requireNonNull(nextToken, "nextToken must not be null");
		events = List.copyOf(events);
	}
}
