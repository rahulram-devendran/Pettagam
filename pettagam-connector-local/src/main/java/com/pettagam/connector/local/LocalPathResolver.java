package com.pettagam.connector.local;

import com.pettagam.core.exception.ConnectorConfigurationException;
import com.pettagam.core.exception.ConnectorIOException;
import com.pettagam.core.model.StoragePath;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;

/**
 * Validates and resolves logical {@link StoragePath} instances against a canonical local root
 * directory while guarding against path traversal and symbolic-link escapes.
 *
 * <p><strong>TOCTOU limitation:</strong> Standard Java NIO cannot perform atomic
 * {@code openat(..., O_NOFOLLOW)} across arbitrary path hierarchies. If an external process
 * concurrently replaces an existing directory inside the root with a symbolic link between
 * resolution and the subsequent filesystem operation, a time-of-check to time-of-use window
 * remains.
 */
final class LocalPathResolver {

	static final String CONNECTOR_TYPE = "local";
	private static final boolean IS_WINDOWS =
			System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

	private final Path rootDirectory;

	LocalPathResolver(Path rootDirectory, boolean createIfMissing) {
		Objects.requireNonNull(rootDirectory, "rootDirectory must not be null");
		this.rootDirectory = initializeRoot(rootDirectory, createIfMissing);
	}

	Path rootDirectory() {
		return rootDirectory;
	}

	/**
	 * Resolves {@code storagePath} to a {@link Path} guaranteed to reside within
	 * {@link #rootDirectory} at the time of resolution.
	 *
	 * <p>Each existing path component (including intermediate directories) is checked with
	 * {@link LinkOption#NOFOLLOW_LINKS} and resolved via {@link Path#toRealPath(LinkOption...)} to
	 * ensure no symbolic link points outside {@link #rootDirectory}—even when the final component
	 * does not yet exist.
	 */
	Path resolve(StoragePath storagePath) {
		Objects.requireNonNull(storagePath, "storagePath must not be null");
		if (storagePath.isRoot()) {
			return rootDirectory;
		}

		Path current = rootDirectory;
		for (String segment : storagePath.segments()) {
			validateSegment(segment, storagePath);

			Path next;
			try {
				next = current.resolve(segment).normalize();
			} catch (InvalidPathException ex) {
				throw new ConnectorIOException(
						CONNECTOR_TYPE,
						"Invalid local path segment '" + segment + "' in: " + storagePath.value(),
						ex);
			}
			if (!next.startsWith(rootDirectory)) {
				throw new ConnectorIOException(
						CONNECTOR_TYPE,
						"Resolved path escapes configured root directory: " + storagePath.value());
			}

			if (Files.exists(next, LinkOption.NOFOLLOW_LINKS)) {
				try {
					Path real = next.toRealPath();
					if (!real.startsWith(rootDirectory)) {
						throw new ConnectorIOException(
								CONNECTOR_TYPE,
								"Path escapes configured root directory via symbolic link: "
										+ storagePath.value());
					}
					current = real;
				} catch (IOException ex) {
					throw new ConnectorIOException(
							CONNECTOR_TYPE,
							"Failed to resolve real path within root for: " + storagePath.value(),
							ex);
				}
			} else {
				current = next;
			}
		}

		if (!current.startsWith(rootDirectory)) {
			throw new ConnectorIOException(
					CONNECTOR_TYPE,
					"Resolved path escapes configured root directory: " + storagePath.value());
		}
		return current;
	}

	private static Path initializeRoot(Path rawRoot, boolean createIfMissing) {
		Path normalized = rawRoot.toAbsolutePath().normalize();
		try {
			if (createIfMissing && Files.notExists(normalized, LinkOption.NOFOLLOW_LINKS)) {
				Files.createDirectories(normalized);
			}
			if (Files.notExists(normalized, LinkOption.NOFOLLOW_LINKS)) {
				throw new ConnectorConfigurationException(
						CONNECTOR_TYPE,
						"Configured root directory does not exist: " + normalized);
			}
			Path canonicalRoot = normalized.toRealPath();
			if (!Files.isDirectory(canonicalRoot)) {
				throw new ConnectorConfigurationException(
						CONNECTOR_TYPE,
						"Configured root path is not a directory: " + canonicalRoot);
			}
			if (!Files.isReadable(canonicalRoot)) {
				throw new ConnectorConfigurationException(
						CONNECTOR_TYPE,
						"Configured root directory is not readable: " + canonicalRoot);
			}
			return canonicalRoot;
		} catch (ConnectorConfigurationException ex) {
			throw ex;
		} catch (IOException ex) {
			throw new ConnectorConfigurationException(
					CONNECTOR_TYPE,
					"Failed to initialize local root directory: " + normalized,
					ex);
		}
	}

	private static void validateSegment(String segment, StoragePath fullPath) {
		if (segment == null || segment.isEmpty() || segment.isBlank()) {
			throw new ConnectorIOException(
					CONNECTOR_TYPE, "Invalid empty or blank path segment in: " + fullPath.value());
		}
		if (".".equals(segment) || "..".equals(segment)) {
			throw new ConnectorIOException(
					CONNECTOR_TYPE, "Path traversal segment is not allowed: " + fullPath.value());
		}
		if (segment.indexOf('\0') >= 0 || segment.indexOf('/') >= 0 || segment.indexOf('\\') >= 0) {
			throw new ConnectorIOException(
					CONNECTOR_TYPE, "Invalid character in path segment: " + fullPath.value());
		}
		if (IS_WINDOWS && segment.indexOf(':') >= 0) {
			throw new ConnectorIOException(
					CONNECTOR_TYPE, "Invalid ':' character in Windows path segment: " + fullPath.value());
		}
	}
}
