package com.pettagam.connector.local;

import com.pettagam.core.exception.ConnectorIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;

/**
 * Encodes and decodes opaque keyset pagination cursors for {@link LocalStorageConnector#list}.
 *
 * <p>Token format: {@code v1:<base64url-utf8(lastReturnedEntryName)>}.
 */
final class LocalCursorCodec {

	private static final String VERSION_PREFIX = "v1:";
	private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
	private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

	private LocalCursorCodec() {}

	static String encode(String entryName) {
		Objects.requireNonNull(entryName, "entryName must not be null");
		if (entryName.isEmpty()) {
			throw new IllegalArgumentException("entryName must not be empty");
		}
		return VERSION_PREFIX
				+ ENCODER.encodeToString(entryName.getBytes(StandardCharsets.UTF_8));
	}

	static String decode(String token) {
		Objects.requireNonNull(token, "token must not be null");
		if (!token.startsWith(VERSION_PREFIX)) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Unsupported or malformed continuation token version");
		}
		String payload = token.substring(VERSION_PREFIX.length());
		if (payload.isEmpty()) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Malformed continuation token: empty cursor");
		}
		try {
			byte[] decoded = DECODER.decode(payload);
			String entryName = StandardCharsets.UTF_8
					.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(decoded))
					.toString();
			if (entryName.isEmpty()) {
				throw new ConnectorIOException(
						LocalPathResolver.CONNECTOR_TYPE,
						"Malformed continuation token: empty entry name");
			}
			return entryName;
		} catch (IllegalArgumentException | CharacterCodingException ex) {
			throw new ConnectorIOException(
					LocalPathResolver.CONNECTOR_TYPE,
					"Malformed continuation token",
					ex);
		}
	}
}
