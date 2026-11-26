package de.cheeseplate.mirrorforge.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class SecureChannelTest {
	private static final int DATA_VERSION = 4556;

	private record Pair(SecureChannel client, SecureChannel server) {
	}

	private static Pair connect(byte[] clientSecret, byte[] serverSecret, int clientDv, int serverDv) throws Exception {
		try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			CompletableFuture<SecureChannel> serverSide = CompletableFuture.supplyAsync(() -> {
				try {
					return SecureChannel.acceptAsServer(listener.accept(), serverSecret, serverDv);
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			});
			Socket socket = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
			SecureChannel client;
			try {
				client = SecureChannel.connectAsClient(socket, clientSecret, clientDv);
			} catch (IOException e) {
				// make sure the server side finished before the listener closes
				try {
					serverSide.get(5, TimeUnit.SECONDS);
				} catch (ExecutionException ignored) {
					// expected when the server refused
				}
				throw e;
			}
			return new Pair(client, serverSide.get(5, TimeUnit.SECONDS));
		}
	}

	@Test
	void handshakeAndMessagesBothWays() throws Exception {
		byte[] secret = Crypto.decodeSecret(Crypto.generateSecret());
		Pair pair = connect(secret, secret, DATA_VERSION, DATA_VERSION);
		try {
			assertEquals(DATA_VERSION, pair.client().remoteDataVersion());

			byte[] nbt = new byte[] {1, 2, 3, 4, 5};
			ChunkKey key = new ChunkKey("minecraft:overworld", ChunkKey.Kind.CHUNK, -12, 40);
			pair.client().send(Protocol.CHUNK, new Messages.ChunkData(7, key, nbt).encode());
			SecureChannel.Frame frame = pair.server().receive();
			assertEquals(Protocol.CHUNK, frame.type());
			Messages.ChunkData decoded = Messages.ChunkData.decode(frame.payload());
			assertEquals(7, decoded.id());
			assertEquals(key, decoded.key());
			assertArrayEquals(nbt, decoded.data());

			pair.server().send(Protocol.ACK, new Messages.Ack(7).encode());
			SecureChannel.Frame ack = pair.client().receive();
			assertEquals(Protocol.ACK, ack.type());
			assertEquals(7, Messages.Ack.decode(ack.payload()).id());
		} finally {
			pair.client().close();
			pair.server().close();
		}
	}

	@Test
	void deletedRecordHasNoData() throws Exception {
		ChunkKey key = new ChunkKey("minecraft:the_nether", ChunkKey.Kind.ENTITIES, 3, -4);
		Messages.ChunkData decoded = Messages.ChunkData.decode(new Messages.ChunkData(1, key, null).encode());
		assertNull(decoded.data());
		assertEquals(key, decoded.key());
	}

	@Test
	void wrongSecretIsRefused() {
		byte[] a = Crypto.decodeSecret(Crypto.generateSecret());
		byte[] b = Crypto.decodeSecret(Crypto.generateSecret());
		SecureChannel.AuthException e = assertThrows(SecureChannel.AuthException.class, () -> connect(a, b, DATA_VERSION, DATA_VERSION));
		assertTrue(e.getMessage().contains("wrong secret"), e.getMessage());
	}

	@Test
	void minecraftVersionMismatchIsRefused() {
		byte[] secret = Crypto.decodeSecret(Crypto.generateSecret());
		SecureChannel.AuthException e = assertThrows(SecureChannel.AuthException.class, () -> connect(secret, secret, 4556, 4440));
		assertTrue(e.getMessage().contains("Minecraft version mismatch"), e.getMessage());
	}

	@Test
	void tamperedFrameIsRejected() throws Exception {
		byte[] secret = Crypto.decodeSecret(Crypto.generateSecret());
		try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			CompletableFuture<SecureChannel> serverSide = CompletableFuture.supplyAsync(() -> {
				try {
					return SecureChannel.acceptAsServer(listener.accept(), secret, DATA_VERSION);
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			});
			Socket socket = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
			SecureChannel client = SecureChannel.connectAsClient(socket, secret, DATA_VERSION);
			SecureChannel server = serverSide.get(5, TimeUnit.SECONDS);
			try {
				// A forged frame written directly to the socket, with a made-up signature.
				DataOutputStream raw = new DataOutputStream(socket.getOutputStream());
				byte[] payload = new Messages.Ping(1).encode();
				raw.writeInt(1 + 8 + payload.length + Protocol.MAC_BYTES);
				raw.writeByte(Protocol.PING);
				raw.writeLong(0);
				raw.write(payload);
				raw.write(new byte[Protocol.MAC_BYTES]);
				raw.flush();
				IOException e = assertThrows(IOException.class, server::receive);
				assertTrue(e.getMessage().contains("signature"), e.getMessage());
			} finally {
				client.close();
				server.close();
			}
		}
	}

	@Test
	void foreignServiceIsDetected() throws Exception {
		try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			CompletableFuture.runAsync(() -> {
				try (Socket s = listener.accept()) {
					// Something that is not MirrorForge, e.g. an HTTP server.
					s.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".getBytes());
					s.getOutputStream().flush();
					Thread.sleep(200);
				} catch (Exception ignored) {
					// test only
				}
			});
			Socket socket = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
			assertThrows(SecureChannel.AuthException.class, () -> SecureChannel.connectAsClient(socket, Crypto.decodeSecret(Crypto.generateSecret()), DATA_VERSION));
			socket.close();
		}
	}

	@Test
	void chunkKeyRoundTrip() {
		ChunkKey key = new ChunkKey("mymod:sky_islands", ChunkKey.Kind.ENTITIES, -100000, 99);
		assertEquals(key, ChunkKey.parse(key.serialize()));
	}

	@Test
	void shortSecretIsRejected() {
		assertThrows(IllegalArgumentException.class, () -> Crypto.decodeSecret("abc"));
		assertThrows(IllegalArgumentException.class, () -> Crypto.decodeSecret(""));
	}
}
