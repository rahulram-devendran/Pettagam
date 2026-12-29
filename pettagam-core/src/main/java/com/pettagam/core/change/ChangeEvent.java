package com.pettagam.core.change;

import com.pettagam.core.model.ItemId;
import com.pettagam.core.model.StorageItem;
import com.pettagam.core.model.StoragePath;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Incremental change event emitted by a {@link ChangeFeedConnector}.
 */
public sealed interface ChangeEvent
		permits ChangeEvent.ItemCreated,
				ChangeEvent.ItemModified,
				ChangeEvent.ItemDeleted,
				ChangeEvent.ItemMovedOrRenamed {

	ItemId itemId();

	Instant occurredAt();

	record ItemCreated(ItemId itemId, StorageItem item, Instant occurredAt) implements ChangeEvent {
		public ItemCreated {
			Objects.requireNonNull(itemId, "itemId must not be null");
			Objects.requireNonNull(item, "item must not be null");
			Objects.requireNonNull(occurredAt, "occurredAt must not be null");
		}
	}

	record ItemModified(ItemId itemId, StorageItem item, Instant occurredAt) implements ChangeEvent {
		public ItemModified {
			Objects.requireNonNull(itemId, "itemId must not be null");
			Objects.requireNonNull(item, "item must not be null");
			Objects.requireNonNull(occurredAt, "occurredAt must not be null");
		}
	}

	record ItemDeleted(ItemId itemId, Optional<StoragePath> lastKnownPath, Instant occurredAt)
			implements ChangeEvent {
		public ItemDeleted {
			Objects.requireNonNull(itemId, "itemId must not be null");
			Objects.requireNonNull(lastKnownPath, "lastKnownPath must not be null");
			Objects.requireNonNull(occurredAt, "occurredAt must not be null");
		}
	}

	record ItemMovedOrRenamed(
			ItemId itemId,
			Optional<StoragePath> previousPath,
			StorageItem currentItem,
			Instant occurredAt) implements ChangeEvent {
		public ItemMovedOrRenamed {
			Objects.requireNonNull(itemId, "itemId must not be null");
			Objects.requireNonNull(previousPath, "previousPath must not be null");
			Objects.requireNonNull(currentItem, "currentItem must not be null");
			Objects.requireNonNull(occurredAt, "occurredAt must not be null");
		}
	}
}
