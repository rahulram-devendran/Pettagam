package com.pettagam.core.io;

import com.pettagam.core.model.FileMetadata;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Streamed file content returned by a connector along with its metadata.
 *
 * <p><strong>Stream ownership &amp; lifecycle:</strong> The connector opens the underlying
 * {@link InputStream} and any associated transport/SDK resource. The caller (migration engine)
 * owns this {@code ReadableContent} instance and <strong>must</strong> close it (typically via
 * {@code try-with-resources}) to release the stream and underlying connection handles.
 * {@link #close()} is idempotent: subsequent calls have no effect.
 */
public final class ReadableContent implements AutoCloseable {

	private final InputStream stream;
	private final FileMetadata metadata;
	private final AutoCloseable resource;
	private final AtomicBoolean closed = new AtomicBoolean(false);

	public ReadableContent(InputStream stream, FileMetadata metadata) {
		this(stream, metadata, null);
	}

	public ReadableContent(InputStream stream, FileMetadata metadata, AutoCloseable resource) {
		this.stream = Objects.requireNonNull(stream, "stream must not be null");
		this.metadata = Objects.requireNonNull(metadata, "metadata must not be null");
		this.resource = resource;
	}

	public InputStream stream() {
		return stream;
	}

	public FileMetadata metadata() {
		return metadata;
	}

	@Override
	public void close() throws IOException {
		if (!closed.compareAndSet(false, true)) {
			return;
		}
		IOException primaryException = null;
		try {
			stream.close();
		} catch (IOException ex) {
			primaryException = ex;
		}
		if (resource != null && resource != stream) {
			try {
				resource.close();
			} catch (Exception ex) {
				if (primaryException != null) {
					primaryException.addSuppressed(ex);
				} else if (ex instanceof IOException ioEx) {
					primaryException = ioEx;
				} else {
					primaryException = new IOException("Failed to close underlying content resource", ex);
				}
			}
		}
		if (primaryException != null) {
			throw primaryException;
		}
	}
}
