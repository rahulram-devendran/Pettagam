package com.pettagam.core.exception;

/**
 * Base unchecked exception for all Pettagam core domain and connector errors.
 */
public class PettagamException extends RuntimeException {

	public PettagamException(String message) {
		super(message);
	}

	public PettagamException(String message, Throwable cause) {
		super(message, cause);
	}
}
