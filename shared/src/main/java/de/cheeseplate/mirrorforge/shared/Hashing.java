package de.cheeseplate.mirrorforge.shared;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

public final class Hashing {
	private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
	private static final Pattern SAFE_NAME = Pattern.compile("[^a-zA-Z0-9._ -]");

	private Hashing() {
	}

	public static String sha256(byte[] data) {
		return HexFormat.of().formatHex(digest().digest(data));
	}

	public static String sha256(Path file) throws IOException {
		MessageDigest md = digest();
		try (InputStream in = Files.newInputStream(file)) {
			byte[] buffer = new byte[64 * 1024];
			int n;
			while ((n = in.read(buffer)) > 0) {
				md.update(buffer, 0, n);
			}
		}
		return HexFormat.of().formatHex(md.digest());
	}

	public static boolean isSha256(String value) {
		return value != null && SHA256.matcher(value).matches();
	}

	/** Makes a string safe to use as a single file or folder name. */
	public static String safeFileName(String name) {
		String cleaned = SAFE_NAME.matcher(name).replaceAll("_").trim();
		while (cleaned.startsWith(".")) {
			cleaned = cleaned.substring(1);
		}
		if (cleaned.isEmpty()) {
			cleaned = "unnamed";
		}
		return cleaned.length() > 80 ? cleaned.substring(0, 80) : cleaned;
	}

	public static String lower(String s) {
		return s.toLowerCase(Locale.ROOT);
	}

	private static MessageDigest digest() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
