package de.hauke.mirrorforge.mirror;

import de.hauke.mirrorforge.core.Messages;
import de.hauke.mirrorforge.core.Protocol;
import de.hauke.mirrorforge.core.SecureChannel;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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

		try {
			while (running && !channel.isClosed()) {
				SecureChannel.Frame frame = channel.receive();
				switch (frame.type()) {
					case Protocol.CHUNK -> {
						Messages.ChunkData chunk = Messages.ChunkData.decode(frame.payload());
						inbox.put(chunk.key(), chunk.data());
						receivedTotal.incrementAndGet();
						lastReceivedAt = System.currentTimeMillis();
						channel.send(Protocol.ACK, new Messages.Ack(chunk.id()).encode());
					}
					case Protocol.PING -> channel.send(Protocol.PONG, frame.payload());
					case Protocol.PONG -> {
						// survival answered our keep-alive; nothing to do
					}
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
