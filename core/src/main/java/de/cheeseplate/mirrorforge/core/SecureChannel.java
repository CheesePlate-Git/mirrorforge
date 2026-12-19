package de.cheeseplate.mirrorforge.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * A framed, authenticated connection between MirrorLink (client) and MirrorForge (server).
 *
 * <p>Both sides prove knowledge of the shared secret with a challenge/response, without sending it.
 * Afterwards every frame carries a per-direction sequence number and an HMAC over its content, so
 * frames can neither be forged, altered, replayed nor reordered. The content itself is not encrypted:
 * chunk data is not secret, only its integrity matters.
 *
 * <p>Wire format of a session frame: {@code int length, byte type, long seq, payload, 32 byte mac}.
 */
public final class SecureChannel implements Closeable {
	private static final byte DIR_CLIENT_TO_SERVER = 1;
	private static final byte DIR_SERVER_TO_CLIENT = 2;

	private final Socket socket;
	private final DataInputStream in;
	private final DataOutputStream out;
	private final byte[] sessionKey;
	private final byte sendDirection;
	private final byte receiveDirection;
	private final int remoteDataVersion;
	private long sendSeq;
	private long receiveSeq;

	private SecureChannel(Socket socket, DataInputStream in, DataOutputStream out, byte[] sessionKey, boolean isClient, int remoteDataVersion) {
		this.socket = socket;
		this.in = in;
		this.out = out;
		this.sessionKey = sessionKey;
		this.sendDirection = isClient ? DIR_CLIENT_TO_SERVER : DIR_SERVER_TO_CLIENT;
		this.receiveDirection = isClient ? DIR_SERVER_TO_CLIENT : DIR_CLIENT_TO_SERVER;
		this.remoteDataVersion = remoteDataVersion;
	}

	/** Thrown when the other side fails or refuses authentication. The message is safe to show to admins. */
	public static final class AuthException extends IOException {
		public AuthException(String message) {
			super(message);
		}
	}

	public record Frame(byte type, byte[] payload) {
	}

	// ------------------------------------------------------------------ handshake

	/** Runs the client side of the handshake on a freshly connected socket (survival server). */
	public static SecureChannel connectAsClient(Socket socket, byte[] secret, int dataVersion) throws IOException {
		socket.setSoTimeout(Protocol.HANDSHAKE_TIMEOUT_MS);
		DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
		DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

		Frame hello = readPlainFrame(in);
		if (hello.type() != Protocol.HELLO) {
			throw new IOException("expected HELLO, got frame type " + hello.type());
		}
		DataInputStream helloData = payloadReader(hello.payload());
		if (helloData.readInt() != Protocol.MAGIC) {
			throw new AuthException("the other side is not a MirrorForge server (wrong host or port?)");
		}
		int serverVersion = helloData.readInt();
		if (serverVersion != Protocol.VERSION) {
			throw new AuthException("protocol version mismatch: mirror uses " + serverVersion + ", this server uses " + Protocol.VERSION + ". Update both mods to the same version.");
		}
		byte[] serverNonce = helloData.readNBytes(Protocol.NONCE_BYTES);
		byte[] clientNonce = Crypto.randomBytes(Protocol.NONCE_BYTES);

		byte[] proof = Crypto.hmac(secret, Crypto.label("mirrorlink-client"), serverNonce, clientNonce,
			Crypto.intBytes(Protocol.VERSION), Crypto.intBytes(dataVersion));
		ByteArrayOutputStream authBytes = new ByteArrayOutputStream();
		DataOutputStream auth = new DataOutputStream(authBytes);
		auth.writeInt(Protocol.VERSION);
		auth.writeInt(dataVersion);
		auth.write(clientNonce);
		auth.write(proof);
		writePlainFrame(out, Protocol.AUTH, authBytes.toByteArray());

		Frame reply = readPlainFrame(in);
		if (reply.type() == Protocol.AUTH_FAIL) {
			throw new AuthException("mirror refused the connection: " + new String(reply.payload(), StandardCharsets.UTF_8));
		}
		if (reply.type() != Protocol.AUTH_OK) {
			throw new IOException("expected AUTH_OK, got frame type " + reply.type());
		}
		DataInputStream okData = payloadReader(reply.payload());
		int mirrorDataVersion = okData.readInt();
		byte[] serverProof = okData.readNBytes(Protocol.MAC_BYTES);
		byte[] expected = Crypto.hmac(secret, Crypto.label("mirrorforge-server"), clientNonce, serverNonce, Crypto.intBytes(mirrorDataVersion));
		if (!Crypto.equal(serverProof, expected)) {
			throw new AuthException("the mirror does not know the shared secret");
		}

		byte[] sessionKey = Crypto.hmac(secret, Crypto.label("session"), serverNonce, clientNonce);
		socket.setSoTimeout(Protocol.READ_TIMEOUT_MS);
		return new SecureChannel(socket, in, out, sessionKey, true, mirrorDataVersion);
	}

	/**
	 * Runs the server side of the handshake on an accepted socket (mirror). On failure an AUTH_FAIL
	 * frame is sent and an {@link AuthException} thrown.
	 */
	public static SecureChannel acceptAsServer(Socket socket, byte[] secret, int dataVersion) throws IOException {
		socket.setSoTimeout(Protocol.HANDSHAKE_TIMEOUT_MS);
		DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
		DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

		byte[] serverNonce = Crypto.randomBytes(Protocol.NONCE_BYTES);
		ByteArrayOutputStream helloBytes = new ByteArrayOutputStream();
		DataOutputStream hello = new DataOutputStream(helloBytes);
		hello.writeInt(Protocol.MAGIC);
		hello.writeInt(Protocol.VERSION);
		hello.write(serverNonce);
		writePlainFrame(out, Protocol.HELLO, helloBytes.toByteArray());

		Frame authFrame = readPlainFrame(in);
		if (authFrame.type() != Protocol.AUTH) {
			throw new IOException("expected AUTH, got frame type " + authFrame.type());
		}
		DataInputStream auth = payloadReader(authFrame.payload());
		int clientVersion = auth.readInt();
		int clientDataVersion = auth.readInt();
		byte[] clientNonce = auth.readNBytes(Protocol.NONCE_BYTES);
		byte[] proof = auth.readNBytes(Protocol.MAC_BYTES);

		if (clientVersion != Protocol.VERSION) {
			fail(out, "protocol version mismatch: survival uses " + clientVersion + ", mirror uses " + Protocol.VERSION + ". Update both mods to the same version.");
		}
		byte[] expected = Crypto.hmac(secret, Crypto.label("mirrorlink-client"), serverNonce, clientNonce,
			Crypto.intBytes(clientVersion), Crypto.intBytes(clientDataVersion));
		if (!Crypto.equal(proof, expected)) {
			fail(out, "wrong secret");
		}
		if (clientDataVersion != dataVersion) {
			fail(out, "Minecraft version mismatch: survival has data version " + clientDataVersion + ", mirror has " + dataVersion + ". Both servers must run the same Minecraft version.");
		}

		byte[] serverProof = Crypto.hmac(secret, Crypto.label("mirrorforge-server"), clientNonce, serverNonce, Crypto.intBytes(dataVersion));
		ByteArrayOutputStream okBytes = new ByteArrayOutputStream();
		DataOutputStream ok = new DataOutputStream(okBytes);
		ok.writeInt(dataVersion);
		ok.write(serverProof);
		writePlainFrame(out, Protocol.AUTH_OK, okBytes.toByteArray());

		byte[] sessionKey = Crypto.hmac(secret, Crypto.label("session"), serverNonce, clientNonce);
		socket.setSoTimeout(Protocol.READ_TIMEOUT_MS);
		return new SecureChannel(socket, in, out, sessionKey, false, clientDataVersion);
	}

	private static void fail(DataOutputStream out, String reason) throws IOException {
		try {
			writePlainFrame(out, Protocol.AUTH_FAIL, reason.getBytes(StandardCharsets.UTF_8));
		} catch (IOException ignored) {
			// the reason is still reported locally
		}
		throw new AuthException(reason);
	}

	// ------------------------------------------------------------------ session frames

	public synchronized void send(byte type, byte[] payload) throws IOException {
		long seq = sendSeq++;
		byte[] mac = frameMac(sendDirection, type, seq, payload);
		out.writeInt(1 + 8 + payload.length + Protocol.MAC_BYTES);
		out.writeByte(type);
		out.writeLong(seq);
		out.write(payload);
		out.write(mac);
		out.flush();
	}

	/** Blocks until the next frame arrives. Only one thread may call this. */
	public Frame receive() throws IOException {
		int length = in.readInt();
		if (length < 1 + 8 + Protocol.MAC_BYTES || length > Protocol.MAX_FRAME_BYTES) {
			throw new IOException("invalid frame length " + length);
		}
		byte type = in.readByte();
		long seq = in.readLong();
		byte[] payload = in.readNBytes(length - 1 - 8 - Protocol.MAC_BYTES);
		byte[] mac = in.readNBytes(Protocol.MAC_BYTES);
		if (mac.length != Protocol.MAC_BYTES) {
			throw new EOFException("connection closed inside a frame");
		}
		if (!Crypto.equal(mac, frameMac(receiveDirection, type, seq, payload))) {
			throw new IOException("frame signature invalid, closing connection");
		}
		if (seq != receiveSeq) {
			throw new IOException("frame out of order (expected " + receiveSeq + ", got " + seq + ")");
		}
		receiveSeq++;
		return new Frame(type, payload);
	}

	private byte[] frameMac(byte direction, byte type, long seq, byte[] payload) {
		byte[] header = new byte[] {direction, type,
			(byte) (seq >>> 56), (byte) (seq >>> 48), (byte) (seq >>> 40), (byte) (seq >>> 32),
			(byte) (seq >>> 24), (byte) (seq >>> 16), (byte) (seq >>> 8), (byte) seq};
		return Crypto.hmac(sessionKey, header, payload);
	}

	public int remoteDataVersion() {
		return remoteDataVersion;
	}

	public String remoteAddress() {
		return String.valueOf(socket.getRemoteSocketAddress());
	}

	public boolean isClosed() {
		return socket.isClosed();
	}

	@Override
	public void close() {
		try {
			socket.close();
		} catch (IOException ignored) {
			// nothing useful to do
		}
	}

	// ------------------------------------------------------------------ plain frames

	private static void writePlainFrame(DataOutputStream out, byte type, byte[] payload) throws IOException {
		out.writeInt(1 + payload.length);
		out.writeByte(type);
		out.write(payload);
		out.flush();
	}

	private static Frame readPlainFrame(DataInputStream in) throws IOException {
		int length = in.readInt();
		// Handshake frames are tiny; a large length means the other side speaks another protocol.
		if (length < 1 || length > 4096) {
			throw new AuthException("unexpected data from the other side (is this really a MirrorForge port?)");
		}
		byte type = in.readByte();
		byte[] payload = in.readNBytes(length - 1);
		if (payload.length != length - 1) {
			throw new EOFException("connection closed during handshake");
		}
		return new Frame(type, payload);
	}

	private static DataInputStream payloadReader(byte[] payload) {
		return new DataInputStream(new java.io.ByteArrayInputStream(payload));
	}
}
