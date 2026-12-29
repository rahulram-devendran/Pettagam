package com.pettagam.core.connector;

import com.pettagam.core.io.ReadableContent;
import com.pettagam.core.io.WriteMode;
import com.pettagam.core.io.WriteRequest;
import com.pettagam.core.model.FileItem;
import com.pettagam.core.model.FolderItem;
import com.pettagam.core.model.ItemId;
import com.pettagam.core.model.MetadataUpdate;
import com.pettagam.core.model.PageRequest;
import com.pettagam.core.model.PageResponse;
import com.pettagam.core.model.StorageItem;
import com.pettagam.core.model.StoragePath;
import java.io.InputStream;
import java.util.Optional;

/**
 * Common Service Provider Interface (SPI) for all Pettagam storage connectors.
 *
 * <p><strong>Connector Lifecycle &amp; Ownership:</strong> {@code StorageConnector} instances are
 * long-lived, thread-safe resources (holding SDK clients, connection pools, or token managers)
 * created, managed, and closed exclusively by the application composition root / connector
 * registry. Individual migration jobs in {@code pettagam-engine} borrow connector references
 * and <strong>must never</strong> call {@link #close()}.
 */
public interface StorageConnector extends AutoCloseable {

	/**
	 * Stable identifier for this connector type (for example, {@code "local"} or {@code "s3"}).
	 */
	String connectorType();

	/**
	 * Capabilities supported by this connector instance.
	 */
	ConnectorCapabilities capabilities();

	/**
	 * Lists direct children of {@code folderPath} using opaque cursor pagination.
	 *
	 * <p><strong>Pagination &amp; Consistency:</strong> Pagination does <strong>not</strong>
	 * guarantee snapshot isolation across pages; concurrent mutations during traversal may appear
	 * or be missed. For Local FS implementations, entries must be sorted deterministically by
	 * {@code name} using {@link String#compareTo(String)} (UTF-16 code-unit ordering,
	 * locale-independent; note that supplementary Unicode characters above {@code U+FFFF} sort by
	 * UTF-16 code units rather than UTF-8 byte order) with a Base64 URL-safe cursor encoding the
	 * last returned entry name; entries inserted or renamed before the cursor during traversal
	 * will not be observed in the current pass.
	 */
	PageResponse<StorageItem> list(StoragePath folderPath, PageRequest pageRequest);

	/**
	 * Looks up a single item by its logical {@link StoragePath}.
	 */
	Optional<StorageItem> findByPath(StoragePath path);

	/**
	 * Looks up a single item by its provider-specific {@link ItemId}, returning
	 * {@link Optional#empty()} if no item exists with that identifier.
	 */
	Optional<StorageItem> findById(ItemId id);

	/**
	 * Opens a streamed read for the file identified by {@code id}.
	 *
	 * <p><strong>Stream Ownership:</strong> The caller owns the returned {@link ReadableContent}
	 * and must close it via {@code try-with-resources} to release the stream and underlying
	 * transport handles.
	 */
	ReadableContent readFile(ItemId id);

	/**
	 * Streams file content from {@code content} into the target location described by
	 * {@code request}.
	 *
	 * <p><strong>Stream Ownership &amp; Retries:</strong> The caller owns and closes
	 * {@code content}; the connector reads until EOF and must not close {@code content}. Because
	 * an {@link InputStream} is single-use, failed writes are not retried internally on the same
	 * stream—the engine must re-open a fresh source stream to retry. Connectors should clean up
	 * temporary staging files or abort incomplete multipart uploads on failure.
	 */
	FileItem writeFile(WriteRequest request, InputStream content);

	/**
	 * Ensures a folder exists at {@code path} (or returns the existing folder).
	 *
	 * <p>Calling {@code createFolder(StoragePath.ROOT)} is idempotent and returns the root
	 * {@link FolderItem} (with empty {@code name}) representing the connector's configured root.
	 */
	FolderItem createFolder(StoragePath path);

	/**
	 * Moves or renames an item to {@code targetPath}.
	 *
	 * <p><strong>Atomicity Note:</strong> {@code move} is not guaranteed to be atomic across all
	 * providers. On object stores such as Amazon S3, a move is executed as {@code CopyObject}
	 * followed by {@code DeleteObject}. If partial completion occurs (for example, copy succeeds
	 * but delete fails), the migration engine recovers idempotently using durable job state.
	 */
	StorageItem move(ItemId id, StoragePath targetPath, WriteMode overwriteMode);

	/**
	 * Updates metadata in place for the file identified by {@code id}.
	 */
	FileItem updateMetadata(ItemId id, MetadataUpdate update);

	/**
	 * Deletes a file or folder.
	 *
	 * <p>For files, {@code recursive} is ignored. For folders, if {@code recursive} is
	 * {@code false} and the folder is non-empty, a
	 * {@link com.pettagam.core.exception.ConnectorIOException} is thrown; if {@code recursive} is
	 * {@code true} and {@link ConnectorCapability#RECURSIVE_DELETE} is not supported, an
	 * {@link com.pettagam.core.exception.UnsupportedCapabilityException} is thrown.
	 */
	void delete(ItemId id, boolean recursive);

	@Override
	default void close() {}
}
