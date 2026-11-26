package de.cheeseplate.mirrorforge.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** HMAC-SHA256 helpers and secret handling. */
public final class Crypto {
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final int SECRET_BYTES = 32;

	private Crypto() {
	}

	public static byte[] randomBytes(int length) {
		byte[] bytes = new byte[length];
		RANDOM.nextBytes(bytes);
		return bytes;
	}

	/** A new random shared secret, encoded as URL-safe Base64 without padding. */
	public static String generateSecret() {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(SECRET_BYTES));
	}

	/**
	 * Decodes a secret from the config. Throws if it is missing or too short, so a typo
	 * shows up as a clear error instead of a silently weak key.
	 */
	public static byte[] decodeSecret(String encoded) {
		if (encoded == null || encoded.isBlank()) {
			throw new IllegalArgumentException("secret is empty");
		}
		byte[] bytes;
		try {
			bytes = Base64.getUrlDecoder().decode(encoded.trim());
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("secret is not valid Base64", e);
		}
		if (bytes.length < 16) {
			throw new IllegalArgumentException("secret is too short (" + bytes.length + " bytes, need at least 16)");
		}
		return bytes;
	}

	public static byte[] hmac(byte[] key, byte[]... parts) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key, "HmacSHA256"));
			for (byte[] part : parts) {
				mac.update(part);
			}
			return mac.doFinal();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("HmacSHA256 unavailable", e);
		}
	}

	public static byte[] label(String text) {
		return text.getBytes(StandardCharsets.US_ASCII);
	}

	/** Constant-time comparison. */
	public static boolean equal(byte[] a, byte[] b) {
		return MessageDigest.isEqual(a, b);
	}

	static byte[] intBytes(int value) {
		return new byte[] {(byte) (value >>> 24), (byte) (value >>> 16), (byte) (value >>> 8), (byte) value};
	}
}
