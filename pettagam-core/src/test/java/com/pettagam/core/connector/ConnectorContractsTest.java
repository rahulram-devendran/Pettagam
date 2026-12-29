package com.pettagam.core.connector;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pettagam.core.exception.ConnectorException;
import com.pettagam.core.exception.ConnectorTransientException;
import com.pettagam.core.exception.UnsupportedCapabilityException;
import com.pettagam.core.io.ReadableContent;
import com.pettagam.core.io.WriteMode;
import com.pettagam.core.io.WriteRequest;
import com.pettagam.core.model.FileMetadata;
import com.pettagam.core.model.StoragePath;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ConnectorContractsTest {

	@Test
	void capabilitiesCheckAndRequireWorkAsExpected() {
		ConnectorCapabilities caps = ConnectorCapabilities.of(
				ConnectorCapability.HIERARCHICAL_FOLDERS,
				ConnectorCapability.ATOMIC_CREATE_ONLY);

		assertTrue(caps.supports(ConnectorCapability.HIERARCHICAL_FOLDERS));
		assertFalse(caps.supports(ConnectorCapability.CHANGE_FEED));

		assertDoesNotThrow(() -> caps.require("local", ConnectorCapability.ATOMIC_CREATE_ONLY));
		UnsupportedCapabilityException ex = assertThrows(
				UnsupportedCapabilityException.class,
				() -> caps.require("local", ConnectorCapability.CHANGE_FEED));
		assertEquals("local", ex.connectorType());
		assertEquals(ConnectorCapability.CHANGE_FEED, ex.capability());
	}

	@Test
	void capabilitiesHandlesEmptyAndRejectsNullElements() {
		ConnectorCapabilities empty = ConnectorCapabilities.of(List.of());
		assertTrue(empty.supported().isEmpty());
		assertFalse(empty.supports(ConnectorCapability.OVERWRITE));

		assertThrows(NullPointerException.class, () -> ConnectorCapabilities.of((List<ConnectorCapability>) null));
		assertThrows(
				NullPointerException.class,
				() -> ConnectorCapabilities.of(Arrays.asList(ConnectorCapability.OVERWRITE, null)));
	}

	@Test
	void writeRequestRejectsRootPathNegativeLengthAndBlankContentType() {
		assertThrows(IllegalArgumentException.class, () -> new WriteRequest(
				StoragePath.ROOT,
				Optional.of(10L),
				Optional.empty(),
				Map.of(),
				WriteMode.OVERWRITE));

		assertThrows(IllegalArgumentException.class, () -> new WriteRequest(
				StoragePath.of("file.txt"),
				Optional.of(-5L),
				Optional.empty(),
				Map.of(),
				WriteMode.CREATE_ONLY));

		assertThrows(IllegalArgumentException.class, () -> new WriteRequest(
				StoragePath.of("file.txt"),
				Optional.of(5L),
				Optional.of("  "),
				Map.of(),
				WriteMode.CREATE_ONLY));
	}

	@Test
	void readableContentCloseIsIdempotentAndClosesResourceOnce() throws IOException {
		AtomicInteger streamCloses = new AtomicInteger();
		AtomicInteger resourceCloses = new AtomicInteger();

		InputStream stream = new FilterInputStream(InputStream.nullInputStream()) {
			@Override
			public void close() throws IOException {
				streamCloses.incrementAndGet();
				super.close();
			}
		};
		AutoCloseable resource = resourceCloses::incrementAndGet;

		ReadableContent content = new ReadableContent(stream, FileMetadata.empty(), resource);
		content.close();
		content.close();

		assertEquals(1, streamCloses.get());
		assertEquals(1, resourceCloses.get());
	}

	@Test
	void readableContentHandlesSameStreamAndResourceAndSuppressedExceptions() throws IOException {
		AtomicInteger closes = new AtomicInteger();
		InputStream selfResource = new FilterInputStream(InputStream.nullInputStream()) {
			@Override
			public void close() throws IOException {
				closes.incrementAndGet();
				super.close();
			}
		};
		try (ReadableContent same = new ReadableContent(selfResource, FileMetadata.empty(), selfResource)) {
			assertEquals(selfResource, same.stream());
		}
		assertEquals(1, closes.get());

		InputStream failingStream = new FilterInputStream(InputStream.nullInputStream()) {
			@Override
			public void close() throws IOException {
				throw new IOException("stream failure");
			}
		};
		AutoCloseable failingResource = () -> {
			throw new IOException("resource failure");
		};

		ReadableContent failing = new ReadableContent(failingStream, FileMetadata.empty(), failingResource);
		IOException thrown = assertThrows(IOException.class, failing::close);
		assertEquals("stream failure", thrown.getMessage());
		assertEquals(1, thrown.getSuppressed().length);
		assertEquals("resource failure", thrown.getSuppressed()[0].getMessage());
	}

	@Test
	void exceptionsValidateConnectorTypeAndRetryAfter() {
		assertThrows(NullPointerException.class, () -> new ConnectorException(null, "msg"));
		assertThrows(IllegalArgumentException.class, () -> new ConnectorException(" ", "msg"));

		ConnectorTransientException transientEx = new ConnectorTransientException(
				"s3",
				"throttled",
				null,
				Optional.of(Duration.ofSeconds(5)));
		assertEquals("s3", transientEx.connectorType());
		assertEquals(Optional.of(Duration.ofSeconds(5)), transientEx.retryAfter());

		assertThrows(IllegalArgumentException.class, () -> new ConnectorTransientException(
				"s3",
				"bad retry",
				null,
				Optional.of(Duration.ofSeconds(-1))));
	}
}
