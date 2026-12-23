package de.cheeseplate.mirrorforge.mirror;

import de.cheeseplate.mirrorforge.core.Messages;
import de.cheeseplate.mirrorforge.core.Protocol;
import de.cheeseplate.mirrorforge.core.SecureChannel;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import de.cheeseplate.mirrorforge.core.ChunkKey;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Listens on the extra port for MirrorLink. Only one survival server can be connected at a time;
 * a new authenticated connection replaces the old one (e.g. after survival restarted).
 */
public final class LinkServer {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");
	private static final int MAX_FAILURES = 5;
	private static final long FAILURE_WINDOW_MS = 10 * 60_000;
	private static final long BAN_MS = 10 * 60_000;

	private final String bindAddress;
	private final int port;
	private final byte[] secret;
	private final int dataVersion;
	private final Inbox inbox;

	private final Map<InetAddress, Failures> failures = new ConcurrentHashMap<>();
	private final AtomicLong receivedTotal = new AtomicLong();

	private volatile boolean running;
	private volatile ServerSocket listener;
	private volatile SecureChannel session;
	private volatile long connectedSince;
	private volatile long lastReceivedAt;
	private volatile String lastRefusal = "";
	private Thread acceptThread;
	/** Answers library requests from survival; set by MirrorForge. */
	private volatile Function<Messages.LibraryMessage, Messages.LibraryMessage> libraryHandler;
	/** Chunks still needed for the base of project zones; re-requested on every connect. */
	private volatile Supplier<List<ChunkKey>> pendingBaseChunks = List::of;
	/** Told about every received chunk record, after it is stored. */
	private volatile java.util.function.Consumer<ChunkKey> receivedListener = key -> {
	};
	/** Chat lines from survival. */
	private volatile java.util.function.Consumer<Messages.ChatLine> chatHandler = line -> {
	};
	/** Carpet rules and subscriptions from survival. */
	private volatile java.util.function.Consumer<Messages.CarpetUpdate> carpetHandler = update -> {
	};
	/** Sends chat and Carpet updates off the server thread: a slow connection must not lag the mirror. */
	private final java.util.concurrent.ExecutorService chatSender = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "MirrorForge-Chat");
		t.setDaemon(true);
		return t;
	});

	private static final class Failures {
		int count;
		long firstAt;
		long bannedUntil;
	}

	public LinkServer(String bindAddress, int port, byte[] secret, int dataVersion, Inbox inbox) {
		this.bindAddress = bindAddress;
		this.port = port;
		this.secret = secret;
		this.dataVersion = dataVersion;
		this.inbox = inbox;
	}

	public void start() throws IOException {
		ServerSocket socket = new ServerSocket();
		socket.setReuseAddress(true);
		socket.bind(new InetSocketAddress(bindAddress, port));
		listener = socket;
		running = true;
		acceptThread = new Thread(this::acceptLoop, "MirrorForge-Listener");
		acceptThread.setDaemon(true);
		acceptThread.start();
	}

	public void stop() {
		running = false;
		chatSender.shutdownNow();
		try {
			if (listener != null) {
				listener.close();
			}
		} catch (IOException ignored) {
			// closing anyway
		}
		SecureChannel current = session;
		if (current != null) {
			current.close();
		}
	}

	public void setLibraryHandler(Function<Messages.LibraryMessage, Messages.LibraryMessage> handler) {
		this.libraryHandler = handler;
	}

	public void setChatHandler(java.util.function.Consumer<Messages.ChatLine> handler) {
		this.chatHandler = handler;
	}

	public void setCarpetHandler(java.util.function.Consumer<Messages.CarpetUpdate> handler) {
		this.carpetHandler = handler;
	}

	/** Sends a chat line to survival; dropped when survival is not connected. */
	public void sendChat(Messages.ChatLine line) {
		sendLater(Protocol.CHAT, line.encode());
	}

	/** Dropped when survival is not connected: its values win after connecting. */
	public void sendCarpet(Messages.CarpetUpdate update) {
		sendLater(Protocol.CARPET, update.encode());
	}

	private void sendLater(byte type, byte[] payload) {
		SecureChannel current = session;
		if (current == null || current.isClosed()) {
			return;
		}
		chatSender.execute(() -> {
			try {
				current.send(type, payload);
			} catch (IOException e) {
				LOGGER.debug("Could not send a frame of type {}: {}", type, e.getMessage());
			}
		});
	}

	public void setReceivedListener(java.util.function.Consumer<ChunkKey> listener) {
		this.receivedListener = listener;
	}

	/** Asks survival to save and send these records (/mirror-sync). Returns false if not connected. */
	public boolean requestSync(List<ChunkKey> keys) {
		SecureChannel current = session;
		if (current == null || current.isClosed() || keys.isEmpty()) {
			return false;
		}
		try {
			for (int from = 0; from < keys.size(); from += Messages.ChunkRequest.MAX_KEYS) {
				List<ChunkKey> batch = keys.subList(from, Math.min(keys.size(), from + Messages.ChunkRequest.MAX_KEYS));
				current.send(Protocol.SYNC_REQUEST, new Messages.ChunkRequest(List.copyOf(batch)).encode());
			}
			return true;
		} catch (IOException e) {
			LOGGER.warn("Could not send a sync request to survival: {}", e.getMessage());
			return false;
		}
	}

	public void setPendingBaseChunks(Supplier<List<ChunkKey>> supplier) {
		this.pendingBaseChunks = supplier;
	}

	/** Asks survival to send these chunks. Returns false if survival is not connected right now. */
	public boolean requestChunks(List<ChunkKey> keys) {
		SecureChannel current = session;
		if (current == null || current.isClosed() || keys.isEmpty()) {
			return false;
		}
		try {
			for (int from = 0; from < keys.size(); from += Messages.ChunkRequest.MAX_KEYS) {
				List<ChunkKey> batch = keys.subList(from, Math.min(keys.size(), from + Messages.ChunkRequest.MAX_KEYS));
				current.send(Protocol.CHUNK_REQUEST, new Messages.ChunkRequest(List.copyOf(batch)).encode());
			}
			return true;
		} catch (IOException e) {
			LOGGER.warn("Could not request chunks from survival: {}", e.getMessage());
			return false;
		}
	}

	// ------------------------------------------------------------------ status

	public int port() {
		return port;
	}

	public String connectedPeer() {
		SecureChannel current = session;
		return current != null && !current.isClosed() ? current.remoteAddress() : null;
	}

	public long connectedSince() {
		return connectedSince;
	}

	public long lastReceivedAt() {
		return lastReceivedAt;
	}

	public long receivedTotal() {
		return receivedTotal.get();
	}

	public String lastRefusal() {
		return lastRefusal;
	}

	// ------------------------------------------------------------------ connections

	private void acceptLoop() {
		while (running) {
			try {
				Socket socket = listener.accept();
				Thread handler = new Thread(() -> handle(socket), "MirrorForge-Session");
				handler.setDaemon(true);
				handler.start();
			} catch (IOException e) {
				if (running) {
					LOGGER.warn("Listener error: {}", e.getMessage());
				}
			}
		}
	}

	private void handle(Socket socket) {
		InetAddress address = socket.getInetAddress();
		if (isBanned(address)) {
			closeQuietly(socket);
			return;
		}
		SecureChannel channel;
		try {
			socket.setTcpNoDelay(true);
			channel = SecureChannel.acceptAsServer(socket, secret, dataVersion);
		} catch (SecureChannel.AuthException e) {
			lastRefusal = address.getHostAddress() + ": " + e.getMessage();
			LOGGER.warn("Refused MirrorLink connection from {}: {}", address.getHostAddress(), e.getMessage());
			recordFailure(address);
			closeQuietly(socket);
			return;
		} catch (IOException e) {
			// Port scanners and dropped connections end up here; not worth more than a debug line.
			LOGGER.debug("Handshake with {} failed: {}", address.getHostAddress(), e.getMessage());
			recordFailure(address);
			closeQuietly(socket);
			return;
		}

		failures.remove(address);
		SecureChannel previous = session;
		session = channel;
		if (previous != null) {
			previous.close();
		}
		connectedSince = System.currentTimeMillis();
		LOGGER.info("Survival server connected from {}", channel.remoteAddress());
		List<ChunkKey> pending = pendingBaseChunks.get();
		if (!pending.isEmpty() && requestChunks(pending)) {
			LOGGER.info("Asked survival for {} chunks of project zones", pending.size());
		}

		try {
			while (running && !channel.isClosed()) {
				SecureChannel.Frame frame = channel.receive();
				switch (frame.type()) {
					case Protocol.CHUNK -> {
						Messages.ChunkData chunk = Messages.ChunkData.decode(frame.payload());
						// The test world is the mirror's own: never stored, only acknowledged.
						if (!TestWorld.is(chunk.key().dimension())) {
							inbox.put(chunk.key(), chunk.data());
							receivedListener.accept(chunk.key());
							receivedTotal.incrementAndGet();
							lastReceivedAt = System.currentTimeMillis();
						}
						channel.send(Protocol.ACK, new Messages.Ack(chunk.id()).encode());
					}
					case Protocol.PING -> channel.send(Protocol.PONG, frame.payload());
					case Protocol.LIB_REQUEST -> {
						Messages.LibraryMessage request = Messages.LibraryMessage.decode(frame.payload());
						Function<Messages.LibraryMessage, Messages.LibraryMessage> handler = libraryHandler;
						Messages.LibraryMessage answer = handler != null ? handler.apply(request)
							: new Messages.LibraryMessage(request.id(), "", "{\"error\":\"The mirror is still starting.\"}", new byte[0]);
						channel.send(Protocol.LIB_RESPONSE, answer.encode());
					}
					case Protocol.PONG -> {
						// survival answered our keep-alive; nothing to do
					}
					case Protocol.CHAT -> chatHandler.accept(Messages.ChatLine.decode(frame.payload()));
					case Protocol.CARPET -> carpetHandler.accept(Messages.CarpetUpdate.decode(frame.payload()));
					default -> LOGGER.debug("Ignoring unknown frame type {}", frame.type());
				}
			}
		} catch (IOException e) {
			if (running && session == channel) {
				LOGGER.warn("Connection to survival server lost: {}", e.getMessage());
			}
		} finally {
			channel.close();
			if (session == channel) {
				session = null;
				connectedSince = 0;
			}
		}
	}

	private boolean isBanned(InetAddress address) {
		Failures f = failures.get(address);
		return f != null && f.bannedUntil > System.currentTimeMillis();
	}

	private void recordFailure(InetAddress address) {
		long now = System.currentTimeMillis();
		Failures f = failures.computeIfAbsent(address, a -> new Failures());
		synchronized (f) {
			if (now - f.firstAt > FAILURE_WINDOW_MS) {
				f.count = 0;
				f.firstAt = now;
			}
			if (++f.count >= MAX_FAILURES) {
				f.bannedUntil = now + BAN_MS;
				f.count = 0;
				LOGGER.warn("Blocking {} for 10 minutes after repeated failed connection attempts", address.getHostAddress());
			}
		}
	}

	private static void closeQuietly(Socket socket) {
		try {
			socket.close();
		} catch (IOException ignored) {
			// nothing to do
		}
	}
}
