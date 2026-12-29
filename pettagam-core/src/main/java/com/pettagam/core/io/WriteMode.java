package com.pettagam.core.io;

/**
 * Conflict-handling mode for write and move operations.
 */
public enum WriteMode {
	/**
	 * Create only if the target does not already exist; fail with
	 * {@link com.pettagam.core.exception.ItemAlreadyExistsException} otherwise.
	 */
	CREATE_ONLY,

	/**
	 * Create the target if absent, or replace its content and metadata if it already exists.
	 */
	OVERWRITE
}
