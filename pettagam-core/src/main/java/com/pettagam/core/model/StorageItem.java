package com.pettagam.core.model;

/**
 * Common sealed hierarchy for files and folders exposed by a storage connector.
 */
public sealed interface StorageItem permits FileItem, FolderItem {

	ItemId id();

	StoragePath path();

	String name();

	ItemType type();
}
