package de.cheeseplate.mirrorforge.link;

import de.cheeseplate.mirrorforge.core.ChunkKey;
import de.cheeseplate.mirrorforge.core.Messages;
import de.cheeseplate.mirrorforge.core.Protocol;
import de.cheeseplate.mirrorforge.core.SecureChannel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Background thread that keeps the connection to the mirror alive and sends pending chunks.
 * Nothing here runs on the server thread, so the sync cannot cause lag on survival.
 */
public final class LinkClient {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorLink");
	/** Chunks sent but not yet confirmed. Keeps the pipe full without flooding the mirror. */
	private static final int WINDOW = 32;
	private static final int CONNECT_TIMEOUT_MS = 10_000;
	private static final long MIN_RETRY_MS = 2_000;
	private static final long MAX_RETRY_MS = 60_000;
	private static final long AUTH_RETRY_MS = 5 * 60_000;

	public enum State {
		STOPPED("stopped"),
		PAUSED("paused"),
		CONNECTING("connecting"),
		CONNECTED("connected"),
		RETRY_WAIT("waiting to reconnect"),
		REFUSED("refused by mirror");

		public final String label;

		State(String label) {
			this.label = label;
		}
	}

	/** Hosts to try, in order (the config may list several, separated by commas). */
	private final java.util.List<String> hosts;
	/** Index of the host tried now or connected to. */
	private volatile int hostIndex;
	private final int port;
	private final byte[] secret;
	private final int dataVersion;
	private final Outbox outbox;

	private final Map<Long, ChunkKey> inFlight = new ConcurrentHashMap<>();
	/** Library requests waiting for the mirror's answer. */
	private final Map<Long, CompletableFuture<Messages.LibraryMessage>> libraryRequests = new ConcurrentHashMap<>();
	private final AtomicLong nextLibraryId = new AtomicLong();
	private final ExecutorService librarySender = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "MirrorLink-Library");
		t.setDaemon(true);
		return t;
	});
	private static final long LIBRARY_TIMEOUT_S = 20;
	private final AtomicLong nextId = new AtomicLong();
	private final AtomicLong sentTotal = new AtomicLong();
	private final AtomicLong confirmedTotal = new AtomicLong();

	private volatile boolean running;
	private volatile boolean paused;
	private volatile State state = State.STOPPED;
	private volatile String lastError = "";
	private volatile long connectedSince;
	private volatile long lastConfirmAt;
	private volatile long roundTripMs = -1;
	private volatile SecureChannel channel;
	private volatile Semaphore window;
	private Thread thread;
	/** Chat lines from the mirror. */
	/** Keys of a /mirror-sync on the mirror; MirrorLink saves the world and queues them. */
	private volatile java.util.function.Consumer<java.util.List<ChunkKey>> syncHandler = keys -> keys.forEach(this::queue);
	private volatile java.util.function.Consumer<Messages.ChatLine> chatHandler = line -> {
	};

	/** Carpet rules and subscriptions from the mirror. */
	private volatile java.util.function.Consumer<Messages.CarpetUpdate> carpetHandler = update -> {
	};
	/** Called on every new connection. */
	private volatile Runnable connectedHandler = () -> {
	};

	public LinkClient(String host, int port, byte[] secret, int dataVersion, Outbox outbox) {
		java.util.List<String> list = new java.util.ArrayList<>();
		for (String h : host.split("[,\\s]+")) {
			if (!h.isBlank()) {
				list.add(h.trim());
			}
		}
		if (list.isEmpty()) {
			list.add(host.trim());
		}
		this.hosts = java.util.List.copyOf(list);
		this.port = port;
		this.secret = secret;
		this.dataVersion = dataVersion;
		this.outbox = outbox;
	}

	public synchronized void start() {
		if (running) {
			return;
		}
		running = true;
		thread = new Thread(this::runLoop, "MirrorLink-Sender");
		thread.setDaemon(true);
		thread.start();
	}

	public synchronized void stop() {
		running = false;
		closeChannel();
		if (thread != null) {
			thread.interrupt();
			try {
				thread.join(5_000);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			thread = null;
		}
		requeueInFlight();
		state = State.STOPPED;
	}

	public void setPaused(boolean value) {
		paused = value;
		if (value) {
			closeChannel();
		} else if (thread != null) {
			thread.interrupt(); // wake up from a retry wait
		}
	}

	public boolean isPaused() {
		return paused;
	}

	/** Chunks taken from the outbox but not confirmed yet; saved together with the outbox. */
	public List<ChunkKey> inFlightKeys() {
		return new ArrayList<>(inFlight.values());
	}

	/**
	 * Sends a library request to the mirror. Never blocks the caller; fails if the mirror is
	 * not connected or does not answer in time.
	 */
	public CompletableFuture<Messages.LibraryMessage> libraryRequest(String op, String json) {
		return libraryRequest(op, json, new byte[0]);
	}

	/** Same, with file bytes (shared placements). */
	public CompletableFuture<Messages.LibraryMessage> libraryRequest(String op, String json, byte[] data) {
		CompletableFuture<Messages.LibraryMessage> future = new CompletableFuture<>();
		SecureChannel session = channel;
		if (state != State.CONNECTED || session == null || session.isClosed()) {
			future.completeExceptionally(new IOException("mirror not connected"));
			return future;
		}
		long id = nextLibraryId.incrementAndGet();
		libraryRequests.put(id, future);
		librarySender.execute(() -> {
			try {
				session.send(Protocol.LIB_REQUEST, new Messages.LibraryMessage(id, op, json, data).encode());
			} catch (IOException e) {
				libraryRequests.remove(id);
				future.completeExceptionally(e);
			}
		});
		return future.orTimeout(LIBRARY_TIMEOUT_S, TimeUnit.SECONDS).whenComplete((r, e) -> libraryRequests.remove(id));
	}

	public boolean isConnected() {
		return state == State.CONNECTED;
	}

	public void setChatHandler(java.util.function.Consumer<Messages.ChatLine> handler) {
		this.chatHandler = handler;
	}

	public void setCarpetHandler(java.util.function.Consumer<Messages.CarpetUpdate> handler) {
		this.carpetHandler = handler;
	}

	public void setConnectedHandler(Runnable handler) {
		this.connectedHandler = handler;
	}

	public void setSyncHandler(java.util.function.Consumer<java.util.List<ChunkKey>> handler) {
		this.syncHandler = handler;
	}

	/** Sends this record (again) with the next changes. */
	public void queue(ChunkKey key) {
		outbox.add(key);
	}

	/** Sends a chat line to the mirror; dropped when not connected (chat is not worth queueing). */
	public void sendChat(Messages.ChatLine line) {
		sendLater(Protocol.CHAT, line.encode());
	}

	/** Dropped when not connected: survival sends everything again after connecting. */
	public void sendCarpet(Messages.CarpetUpdate update) {
		sendLater(Protocol.CARPET, update.encode());
	}

	private void sendLater(byte type, byte[] payload) {
		SecureChannel session = channel;
		if (state != State.CONNECTED || session == null || session.isClosed()) {
			return;
		}
		librarySender.execute(() -> {
			try {
				session.send(type, payload);
			} catch (IOException e) {
				LOGGER.debug("Could not send a frame of type {}: {}", type, e.getMessage());
			}
		});
	}

	// ------------------------------------------------------------------ status for /mirror status

	public State state() {
		return state;
	}

	public String lastError() {
		return lastError;
	}

	public long connectedSince() {
		return connectedSince;
	}

	public long lastConfirmAt() {
		return lastConfirmAt;
	}

	public long roundTripMs() {
		return roundTripMs;
	}

	public long sentTotal() {
		return sentTotal.get();
	}

	public long confirmedTotal() {
		return confirmedTotal.get();
	}

	public int inFlightCount() {
		return inFlight.size();
	}

	public String target() {
		return hosts.get(hostIndex) + ":" + port;
	}

	/** After a failed attempt: the next host of the list. True when the list starts over. */
	private boolean nextHost() {
		if (hosts.size() < 2) {
			return true;
		}
		hostIndex = (hostIndex + 1) % hosts.size();
		return hostIndex == 0;
	}

	// ------------------------------------------------------------------ connection loop

	private void runLoop() {
		long retryDelay = MIN_RETRY_MS;
		while (running) {
			if (paused) {
				state = State.PAUSED;
				sleepQuietly(1_000);
				continue;
			}
			state = State.CONNECTING;
			try {
				Socket socket = new Socket();
				socket.setTcpNoDelay(true);
				socket.connect(new InetSocketAddress(hosts.get(hostIndex), port), CONNECT_TIMEOUT_MS);
				SecureChannel newChannel = SecureChannel.connectAsClient(socket, secret, dataVersion);
				channel = newChannel;
				window = new Semaphore(WINDOW);
				connectedSince = System.currentTimeMillis();
				lastError = "";
				state = State.CONNECTED;
				retryDelay = MIN_RETRY_MS;
				LOGGER.info("Connected to mirror at {}", target());
				connectedHandler.run();
				runSession(newChannel);
			} catch (SecureChannel.AuthException e) {
				lastError = e.getMessage();
				state = State.REFUSED;
				if (hosts.size() > 1) {
					// Maybe another server took this address; try the next one.
					LOGGER.warn("{} refused the connection: {}. Trying the next host.", target(), e.getMessage());
					nextHost();
					sleepQuietly(MIN_RETRY_MS);
				} else {
					LOGGER.error("Mirror at {} refused the connection: {}. Retrying in 5 minutes.", target(), e.getMessage());
					sleepQuietly(AUTH_RETRY_MS);
				}
				continue;
			} catch (IOException e) {
				if (running && !paused) {
					lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
					if (state == State.CONNECTED) {
						LOGGER.warn("Connection to mirror lost: {}", lastError);
					} else {
						LOGGER.debug("Could not connect to mirror at {}: {}", target(), lastError);
						if (!nextHost()) {
							// Try the next host right away; wait only after the whole list failed.
							continue;
						}
					}
				}
			} catch (InterruptedException e) {
				// stop() or pause/resume woke us up
			} finally {
				closeChannel();
				requeueInFlight();
				connectedSince = 0;
			}
			if (running && !paused) {
				state = State.RETRY_WAIT;
				sleepQuietly(retryDelay);
				retryDelay = Math.min(retryDelay * 2, MAX_RETRY_MS);
			}
		}
		state = State.STOPPED;
	}

	private void runSession(SecureChannel session) throws IOException, InterruptedException {
		Thread reader = new Thread(() -> readLoop(session), "MirrorLink-Reader");
		reader.setDaemon(true);
		reader.start();
		long lastSend = System.currentTimeMillis();
		try {
			while (running && !paused && !session.isClosed()) {
				Semaphore permits = window;
				if (!permits.tryAcquire(1, TimeUnit.SECONDS)) {
					continue; // mirror is busy confirming; check the connection and try again
				}
				ChunkKey key = outbox.poll(1_000);
				if (key == null) {
					permits.release();
					if (System.currentTimeMillis() - lastSend > Protocol.PING_INTERVAL_MS) {
						session.send(Protocol.PING, new Messages.Ping(System.currentTimeMillis()).encode());
						lastSend = System.currentTimeMillis();
					}
					continue;
				}
				byte[] data;
				try {
					data = readStored(key);
				} catch (DimensionNotLoaded e) {
					permits.release();
					outbox.add(key);
					Thread.sleep(50);
					continue;
				}
				long id = nextId.incrementAndGet();
				inFlight.put(id, key);
				session.send(Protocol.CHUNK, new Messages.ChunkData(id, key, data).encode());
				sentTotal.incrementAndGet();
				lastSend = System.currentTimeMillis();
			}
		} finally {
			session.close();
			reader.interrupt();
		}
	}

	private void readLoop(SecureChannel session) {
		try {
			while (!session.isClosed()) {
				SecureChannel.Frame frame = session.receive();
				switch (frame.type()) {
					case Protocol.ACK -> {
						long id = Messages.Ack.decode(frame.payload()).id();
						if (inFlight.remove(id) != null) {
							confirmedTotal.incrementAndGet();
							lastConfirmAt = System.currentTimeMillis();
							window.release();
						}
					}
					case Protocol.PONG -> roundTripMs = System.currentTimeMillis() - Messages.Ping.decode(frame.payload()).timestamp();
					case Protocol.PING -> session.send(Protocol.PONG, frame.payload());
					case Protocol.CHUNK_REQUEST -> {
						// The mirror needs these chunks for a project zone; send them like changes.
						for (ChunkKey key : Messages.ChunkRequest.decode(frame.payload()).keys()) {
							if (key.kind() == ChunkKey.Kind.CHUNK) {
								outbox.add(key);
							}
						}
					}
					case Protocol.LIB_RESPONSE -> {
						Messages.LibraryMessage answer = Messages.LibraryMessage.decode(frame.payload());
						CompletableFuture<Messages.LibraryMessage> waiting = libraryRequests.remove(answer.id());
						if (waiting != null) {
							waiting.complete(answer);
						}
					}
					case Protocol.SYNC_REQUEST -> syncHandler.accept(Messages.ChunkRequest.decode(frame.payload()).keys());
					case Protocol.CHAT -> chatHandler.accept(Messages.ChatLine.decode(frame.payload()));
					case Protocol.CARPET -> carpetHandler.accept(Messages.CarpetUpdate.decode(frame.payload()));
					default -> LOGGER.debug("Ignoring unknown frame type {}", frame.type());
				}
			}
		} catch (IOException e) {
			if (!session.isClosed() && running) {
				lastError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
			}
		} finally {
			session.close();
			for (CompletableFuture<Messages.LibraryMessage> waiting : libraryRequests.values()) {
				waiting.completeExceptionally(new IOException("connection to mirror lost"));
			}
			libraryRequests.clear();
		}
	}

	private static final class DimensionNotLoaded extends Exception {
	}

	/** Reads the newest stored version of a record, or {@code null} if it no longer exists. */
	private static byte[] readStored(ChunkKey key) throws IOException, DimensionNotLoaded, InterruptedException {
		IOWorker worker = ChangeTracker.workerFor(key);
		if (worker == null) {
			throw new DimensionNotLoaded();
		}
		Optional<CompoundTag> tag;
		try {
			tag = worker.loadAsync(new ChunkPos(key.x(), key.z())).get(30, TimeUnit.SECONDS);
		} catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
			throw new IOException("could not read " + key + ": " + e.getMessage(), e);
		}
		if (tag.isEmpty()) {
			return null;
		}
		ByteArrayOutputStream bytes = new ByteArrayOutputStream(16 * 1024);
		NbtIo.writeCompressed(tag.get(), bytes);
		return bytes.toByteArray();
	}

	private void requeueInFlight() {
		for (ChunkKey key : inFlight.values()) {
			outbox.add(key);
		}
		inFlight.clear();
	}

	private void closeChannel() {
		SecureChannel current = channel;
		if (current != null) {
			current.close();
		}
	}

	private static void sleepQuietly(long ms) {
		try {
			Thread.sleep(ms);
		} catch (InterruptedException ignored) {
			// woken up on purpose
		}
	}
}
