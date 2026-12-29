package com.pettagam.core.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Logical, provider-independent relative path using {@code '/'} as the segment separator.
 *
 * <p>This type enforces syntactic normalization only (trimming leading/trailing separators,
 * collapsing/rejecting empty segments, and rejecting {@code "."} and {@code ".."} segments).
 * It does <strong>not</strong> guarantee OS filesystem security (such as symlink escape,
 * Windows reserved device names, drive letters, or case-folding behavior). Each connector
 * must independently validate and translate {@code StoragePath} into its native path or key
 * representation (for example, the Local connector must enforce canonical root containment).
 */
public record StoragePath(String value) {

	public static final StoragePath ROOT = new StoragePath("");

	public StoragePath {
		Objects.requireNonNull(value, "StoragePath value must not be null");
		value = normalize(value);
	}

	public static StoragePath of(String path) {
		return new StoragePath(path);
	}

	public boolean isRoot() {
		return value.isEmpty();
	}

	public String name() {
		if (isRoot()) {
			return "";
		}
		int lastSlash = value.lastIndexOf('/');
		return lastSlash < 0 ? value : value.substring(lastSlash + 1);
	}

	public Optional<StoragePath> parent() {
		if (isRoot()) {
			return Optional.empty();
		}
		int lastSlash = value.lastIndexOf('/');
		if (lastSlash < 0) {
			return Optional.of(ROOT);
		}
		return Optional.of(new StoragePath(value.substring(0, lastSlash)));
	}

	public StoragePath resolve(String child) {
		Objects.requireNonNull(child, "child path must not be null");
		String normalizedChild = normalize(child);
		if (normalizedChild.isEmpty()) {
			return this;
		}
		return isRoot()
				? new StoragePath(normalizedChild)
				: new StoragePath(value + "/" + normalizedChild);
	}

	public List<String> segments() {
		if (isRoot()) {
			return List.of();
		}
		return List.of(value.split("/"));
	}

	private static String normalize(String raw) {
		String slashed = raw.replace('\\', '/');
		int start = 0;
		int end = slashed.length();
		while (start < end && slashed.charAt(start) == '/') {
			start++;
		}
		while (end > start && slashed.charAt(end - 1) == '/') {
			end--;
		}
		String stripped = slashed.substring(start, end);
		if (stripped.isEmpty()) {
			return "";
		}

		String[] rawSegments = stripped.split("/", -1);
		List<String> valid = new ArrayList<>(rawSegments.length);
		for (String segment : rawSegments) {
			if (segment.isEmpty() || segment.isBlank()) {
				throw new IllegalArgumentException("StoragePath must not contain empty or blank segments: " + raw);
			}
			if (".".equals(segment) || "..".equals(segment)) {
				throw new IllegalArgumentException("StoragePath must not contain '.' or '..' segments: " + raw);
			}
			valid.add(segment);
		}
		return String.join("/", valid);
	}
}
