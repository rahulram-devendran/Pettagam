package com.pettagam.core.connector;

/**
 * Feature flags describing what a {@link StorageConnector} natively supports.
 */
public enum ConnectorCapability {

	/**
	 * Provider maintains a true hierarchical directory tree (as opposed to prefix-simulated folders).
	 */
	HIERARCHICAL_FOLDERS,

	/**
	 * Provider persists empty folders natively.
	 */
	EMPTY_FOLDERS,

	/**
	 * Provider supports arbitrary key/value custom metadata on files.
	 */
	CUSTOM_METADATA,

	/**
	 * Provider populates verified content digests in {@link com.pettagam.core.model.FileMetadata#checksum()}.
	 */
	CONTENT_CHECKSUM,

	/**
	 * Provider populates opaque entity/version tags in {@link com.pettagam.core.model.FileMetadata#eTag()}.
	 * An ETag is not guaranteed to be a content checksum.
	 */
	ETAG,

	/**
	 * Provider supports replacing existing files under {@link com.pettagam.core.io.WriteMode#OVERWRITE}.
	 */
	OVERWRITE,

	/**
	 * Provider guarantees atomic create-if-absent semantics under
	 * {@link com.pettagam.core.io.WriteMode#CREATE_ONLY} without a check-then-act race
	 * (for example, {@code StandardOpenOption.CREATE_NEW} or {@code If-None-Match: *}).
	 * Connectors that can only emulate create-only via a separate existence check must not advertise this.
	 */
	ATOMIC_CREATE_ONLY,

	/**
	 * Provider supports streaming writes when {@link com.pettagam.core.io.WriteRequest#contentLength()}
	 * is empty (for example, via multipart upload or direct file streaming).
	 */
	UNKNOWN_LENGTH_STREAM_WRITE,

	/**
	 * Provider natively supports deleting non-empty folders when {@code recursive == true}.
	 */
	RECURSIVE_DELETE,

	/**
	 * Provider supports {@link StorageConnector#move} (either natively or via copy-then-delete).
	 */
	MOVE_RENAME,

	/**
	 * Provider supports in-place metadata updates via {@link StorageConnector#updateMetadata}.
	 */
	UPDATE_METADATA,

	/**
	 * Provider supports incremental change tracking via
	 * {@link com.pettagam.core.change.ChangeFeedConnector}.
	 */
	CHANGE_FEED
}
