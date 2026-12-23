package de.cheeseplate.mirrorforge.core;

/**
 * Constants of the MirrorLink wire protocol.
 *
 * <p>Connection flow (the survival server is always the client, the mirror is the server):
 * <pre>
 *   mirror   -> HELLO     magic, protocol version, server nonce
 *   survival -> AUTH      protocol version, data version, client nonce, HMAC proof
 *   mirror   -> AUTH_OK   HMAC proof of the mirror   (or AUTH_FAIL with a reason)
 *   ... from here on every frame carries a sequence number and an HMAC ...
 *   survival -> CHUNK     one chunk or entity chunk
 *   mirror   -> ACK       chunk stored durably on the mirror
 *   both     -> PING/PONG keep-alive
 *   mirror   -> CHUNK_REQUEST  please (re)send these chunks (for the base of project zones)
 *   mirror   -> SYNC_REQUEST   save, then send these chunks and their entities (/mirror-sync)
 *   survival -> LIB_REQUEST    library question of a player on survival
 *   mirror   -> LIB_RESPONSE   the answer, with the same request id
 *   both     -> CHAT           a chat line or game event of the sending server (or from Discord)
 *   both     -> CARPET         changed Carpet rules and /log subscriptions (all of them after connecting)
 * </pre>
 *
 * <p>World data still only flows from survival to the mirror: a chunk request only names
 * positions, and survival answers with normal CHUNK frames.
 */
public final class Protocol {
	private Protocol() {
	}

	/** "MFRG" */
	public static final int MAGIC = 0x4D465247;
	public static final int VERSION = 2;

	/** Upper bound for a single frame. Chunk NBT is compressed and usually far below 1 MiB. */
	public static final int MAX_FRAME_BYTES = 16 * 1024 * 1024;
	public static final int NONCE_BYTES = 32;
	public static final int MAC_BYTES = 32;

	public static final int HANDSHAKE_TIMEOUT_MS = 10_000;
	/** A connection without any frame for this long is considered dead. */
	public static final int READ_TIMEOUT_MS = 45_000;
	public static final int PING_INTERVAL_MS = 15_000;

	// Handshake frames (not authenticated)
	public static final byte HELLO = 1;
	public static final byte AUTH = 2;
	public static final byte AUTH_OK = 3;
	public static final byte AUTH_FAIL = 4;

	// Session frames (authenticated)
	public static final byte PING = 10;
	public static final byte PONG = 11;
	public static final byte CHUNK = 20;
	public static final byte ACK = 21;
	public static final byte CHUNK_REQUEST = 22;
	/**
	 * Like {@link #CHUNK_REQUEST}, for {@code /mirror-sync}: survival saves its loaded chunks
	 * first and sends chunks and entity chunks. Same payload as a chunk request.
	 */
	public static final byte SYNC_REQUEST = 23;
	public static final byte LIB_REQUEST = 30;
	public static final byte LIB_RESPONSE = 31;
	/** Older versions ignore unknown frames, so chat needs no new protocol version. */
	public static final byte CHAT = 40;
	/** Same as for chat: older versions ignore it. */
	public static final byte CARPET = 41;
}
