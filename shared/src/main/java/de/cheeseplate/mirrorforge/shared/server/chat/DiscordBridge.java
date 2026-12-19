package de.cheeseplate.mirrorforge.shared.server.chat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Talks to Discord: posts chat lines into a channel (by webhook or as the bot) and, with a bot
 * token, listens to the channel through the gateway. Everything runs on its own threads; the
 * token and the webhook address are never logged.
 */
public final class DiscordBridge {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge-Discord");
	private static final String API = "https://discord.com/api/v10";
	private static final URI GATEWAY = URI.create("wss://gateway.discord.gg/?v=10&encoding=json");
	/** GUILD_MESSAGES and MESSAGE_CONTENT. */
	private static final int INTENTS = (1 << 9) | (1 << 15);
	private static final int MAX_CONTENT = 1900;
	private static final long MAX_RECONNECT_MS = 5 * 60_000;
	private static final Pattern USER_MENTION = Pattern.compile("<@!?(\\d+)>");
	private static final Pattern CUSTOM_EMOJI = Pattern.compile("<a?:(\\w+):\\d+>");
	private static final Pattern OTHER_MENTION = Pattern.compile("<(#|@&)\\d+>");

	/** A message from Discord for Minecraft. */
	public interface Listener {
		void onMessage(String author, String text);
	}

	/** One post for Discord: webhook name and picture, and the line as the bot would write it. */
	public record Post(String username, String avatarUrl, String content, String botLine) {
	}

	private final ChatSettings.Discord config;
	private final String userAgent;
	private final Listener listener;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
	private final LinkedBlockingQueue<Post> outgoing = new LinkedBlockingQueue<>(500);
	private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "MirrorForge-Discord-Heartbeat"));
	private final ExecutorService gatewaySend = Executors.newSingleThreadExecutor(r -> daemon(r, "MirrorForge-Discord-Gateway-Send"));

	private volatile boolean running;
	private volatile String status = "starting";
	private volatile WebSocket socket;
	private Thread sender;
	private Thread gateway;

	public DiscordBridge(ChatSettings.Discord config, String version, Listener listener) {
		this.config = config;
		this.userAgent = "DiscordBot (https://github.com/CheesePlate-Git/mirrorforge, " + version + ")";
		this.listener = listener;
	}

	public void start() {
		running = true;
		sender = daemon(this::sendLoop, "MirrorForge-Discord-Send");
		sender.start();
		if (config.canRead()) {
			gateway = daemon(this::gatewayLoop, "MirrorForge-Discord-Gateway");
			gateway.start();
		} else {
			status = "sending only (add botToken and channelId to also read the channel)";
		}
	}

	public void stop() {
		running = false;
		WebSocket ws = socket;
		if (ws != null) {
			ws.abort();
		}
		heartbeat.shutdownNow();
		gatewaySend.shutdownNow();
		if (sender != null) {
			sender.interrupt();
		}
		if (gateway != null) {
			gateway.interrupt();
		}
	}

	public String status() {
		return status;
	}

	/** Queues a post; drops it when Discord has been unreachable for a long time. */
	public void send(Post post) {
		if (running && !outgoing.offer(post)) {
			LOGGER.debug("Discord queue is full, dropping a message");
		}
	}

	// ------------------------------------------------------------------ sending

	private void sendLoop() {
		Post waiting = null;
		while (running) {
			try {
				Post first = waiting != null ? waiting : outgoing.poll(1, TimeUnit.SECONDS);
				waiting = null;
				if (first == null) {
					continue;
				}
				// Lines that come in together go out as one post: Discord limits posts per second.
				Thread.sleep(250);
				StringBuilder content = new StringBuilder(webhook() ? first.content() : first.botLine());
				Post next;
				while ((next = outgoing.peek()) != null) {
					if (webhook() && !next.username().equals(first.username())) {
						break;
					}
					String line = webhook() ? next.content() : next.botLine();
					if (content.length() + 1 + line.length() > MAX_CONTENT) {
						break;
					}
					content.append('\n').append(line);
					outgoing.poll();
				}
				post(first, content.toString());
			} catch (InterruptedException e) {
				if (!running) {
					return;
				}
			} catch (RuntimeException e) {
				LOGGER.warn("Could not send to Discord: {}", e.toString());
			}
		}
	}

	private boolean webhook() {
		return !config.webhookUrl.isBlank();
	}

	private void post(Post post, String content) throws InterruptedException {
		JsonObject body = new JsonObject();
		body.addProperty("content", content.length() > 2000 ? content.substring(0, 2000) : content);
		JsonObject mentions = new JsonObject();
		mentions.add("parse", new JsonArray()); // nobody gets pinged by Minecraft chat
		body.add("allowed_mentions", mentions);
		HttpRequest.Builder request;
		if (webhook()) {
			body.addProperty("username", post.username());
			if (!post.avatarUrl().isBlank()) {
				body.addProperty("avatar_url", post.avatarUrl());
			}
			request = HttpRequest.newBuilder(URI.create(config.webhookUrl.trim()));
		} else {
			request = HttpRequest.newBuilder(URI.create(API + "/channels/" + config.channelId.trim() + "/messages"))
				.header("Authorization", "Bot " + config.botToken.trim());
		}
		HttpRequest built = request.timeout(Duration.ofSeconds(15))
			.header("Content-Type", "application/json")
			.header("User-Agent", userAgent)
			.POST(HttpRequest.BodyPublishers.ofString(body.toString()))
			.build();
		for (int attempt = 0; attempt < 4 && running; attempt++) {
			HttpResponse<String> response;
			try {
				response = http.send(built, HttpResponse.BodyHandlers.ofString());
			} catch (java.io.IOException e) {
				status = "Discord not reachable: " + e.getMessage();
				Thread.sleep(5_000L << attempt);
				continue;
			}
			int code = response.statusCode();
			if (code / 100 == 2) {
				return;
			}
			if (code == 429) {
				Thread.sleep(retryAfterMs(response.body()));
				continue;
			}
			if (code == 401 || code == 403 || code == 404) {
				status = (webhook() ? "webhookUrl" : "botToken or channelId") + " was refused by Discord (HTTP " + code + ")";
				LOGGER.error("Discord: {}. Check the chat.discord part of the config.", status);
			} else {
				LOGGER.warn("Discord answered HTTP {} to a message", code);
			}
			return;
		}
	}

	private static long retryAfterMs(String body) {
		try {
			double seconds = JsonParser.parseString(body).getAsJsonObject().get("retry_after").getAsDouble();
			return Math.max(100, (long) (seconds * 1000));
		} catch (RuntimeException e) {
			return 2_000;
		}
	}

	// ------------------------------------------------------------------ reading (gateway)

	private void gatewayLoop() {
		long delay = 5_000;
		while (running) {
			int code;
			try {
				code = runGateway();
			} catch (InterruptedException e) {
				return;
			} catch (RuntimeException e) {
				code = -1;
				status = "Discord connection failed: " + e.getMessage();
				LOGGER.debug("Discord gateway failed", e);
			}
			if (!running) {
				return;
			}
			String fatal = switch (code) {
				case 4004 -> "botToken was refused by Discord";
				case 4013, 4014 -> "the bot may not read messages: enable \"Message Content Intent\" in the Discord Developer Portal (Bot page)";
				default -> null;
			};
			if (fatal != null) {
				status = fatal;
				LOGGER.error("Discord: {}. Reading the channel stops until the next restart.", fatal);
				return;
			}
			try {
				Thread.sleep(delay);
			} catch (InterruptedException e) {
				return;
			}
			delay = Math.min(delay * 2, MAX_RECONNECT_MS);
		}
	}

	/** Connects once and returns the close code when the connection ends. */
	private int runGateway() throws InterruptedException {
		Session session = new Session();
		WebSocket ws = http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(15)).buildAsync(GATEWAY, session).join();
		socket = ws;
		try {
			return session.closed.get();
		} catch (java.util.concurrent.ExecutionException e) {
			throw new RuntimeException(e.getCause() != null ? e.getCause().getMessage() : e.getMessage(), e);
		} finally {
			socket = null;
			session.stopHeartbeat();
			ws.abort();
		}
	}

	private final class Session implements WebSocket.Listener {
		final CompletableFuture<Integer> closed = new CompletableFuture<>();
		private final StringBuilder text = new StringBuilder();
		private volatile Integer sequence;
		private volatile boolean acknowledged = true;
		private ScheduledFuture<?> beat;

		@Override
		public void onOpen(WebSocket ws) {
			ws.request(1);
		}

		@Override
		public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
			text.append(data);
			if (last) {
				String message = text.toString();
				text.setLength(0);
				try {
					handle(ws, JsonParser.parseString(message).getAsJsonObject());
				} catch (RuntimeException e) {
					LOGGER.debug("Could not read a Discord event", e);
				}
			}
			ws.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
			closed.complete(statusCode);
			return null;
		}

		@Override
		public void onError(WebSocket ws, Throwable error) {
			closed.completeExceptionally(error);
		}

		void stopHeartbeat() {
			if (beat != null) {
				beat.cancel(false);
			}
		}

		private void handle(WebSocket ws, JsonObject event) {
			if (event.has("s") && !event.get("s").isJsonNull()) {
				sequence = event.get("s").getAsInt();
			}
			switch (event.get("op").getAsInt()) {
				case 10 -> { // HELLO
					long interval = event.getAsJsonObject("d").get("heartbeat_interval").getAsLong();
					beat = heartbeat.scheduleAtFixedRate(() -> beat(ws), (long) (interval * Math.random()), interval, TimeUnit.MILLISECONDS);
					identify(ws);
				}
				case 11 -> acknowledged = true;
				case 1 -> sendJson(ws, heartbeatJson());
				case 7, 9 -> ws.sendClose(4000, "reconnect"); // Discord asks for a new connection
				case 0 -> dispatch(event.get("t").getAsString(), event.getAsJsonObject("d"));
				default -> {
				}
			}
		}

		private void beat(WebSocket ws) {
			if (!acknowledged) {
				// No answer to the last heartbeat: the connection is dead even if it looks open.
				ws.abort();
				closed.complete(-1);
				return;
			}
			acknowledged = false;
			sendJson(ws, heartbeatJson());
		}

		private String heartbeatJson() {
			JsonObject beat = new JsonObject();
			beat.addProperty("op", 1);
			beat.addProperty("d", sequence);
			return beat.toString();
		}

		private void identify(WebSocket ws) {
			JsonObject properties = new JsonObject();
			properties.addProperty("os", "linux");
			properties.addProperty("browser", "mirrorforge");
			properties.addProperty("device", "mirrorforge");
			JsonObject d = new JsonObject();
			d.addProperty("token", config.botToken.trim());
			d.addProperty("intents", INTENTS);
			d.add("properties", properties);
			JsonObject identify = new JsonObject();
			identify.addProperty("op", 2);
			identify.add("d", d);
			sendJson(ws, identify.toString());
		}

		private void dispatch(String type, JsonObject d) {
			if ("READY".equals(type)) {
				String name = string(d.getAsJsonObject("user"), "username");
				status = "connected as " + name;
				LOGGER.info("Discord bot connected as {}", name);
				return;
			}
			if (!"MESSAGE_CREATE".equals(type) || !config.channelId.trim().equals(string(d, "channel_id"))) {
				return;
			}
			JsonObject author = d.getAsJsonObject("author");
			if (d.has("webhook_id") || (author.has("bot") && author.get("bot").getAsBoolean())) {
				return; // our own posts and other bots
			}
			String text = readable(d);
			if (!text.isBlank()) {
				listener.onMessage(displayName(author, d.getAsJsonObject("member")), text);
			}
		}
	}

	private void sendJson(WebSocket ws, String json) {
		// The socket allows only one send at a time.
		gatewaySend.execute(() -> {
			try {
				ws.sendText(json, true).join();
			} catch (RuntimeException e) {
				LOGGER.debug("Could not send to the Discord gateway: {}", e.toString());
			}
		});
	}

	/** Mentions, emoji and attachments turned into plain text. */
	private static String readable(JsonObject message) {
		String text = string(message, "content");
		JsonArray mentions = message.has("mentions") ? message.getAsJsonArray("mentions") : new JsonArray();
		Matcher m = USER_MENTION.matcher(text);
		StringBuilder out = new StringBuilder();
		while (m.find()) {
			String name = "someone";
			for (JsonElement e : mentions) {
				JsonObject user = e.getAsJsonObject();
				if (m.group(1).equals(string(user, "id"))) {
					name = displayName(user, user.has("member") ? user.getAsJsonObject("member") : null);
				}
			}
			m.appendReplacement(out, Matcher.quoteReplacement("@" + name));
		}
		m.appendTail(out);
		text = CUSTOM_EMOJI.matcher(out).replaceAll(":$1:");
		text = OTHER_MENTION.matcher(text).replaceAll(r -> r.group(1).equals("#") ? "#channel" : "@role");
		text = text.replace('\n', ' ').trim();
		if (message.has("attachments")) {
			for (JsonElement e : message.getAsJsonArray("attachments")) {
				text += (text.isEmpty() ? "" : " ") + "[" + string(e.getAsJsonObject(), "filename") + "]";
			}
		}
		if (message.has("referenced_message") && message.get("referenced_message").isJsonObject()) {
			JsonObject replied = message.getAsJsonObject("referenced_message");
			text = "(reply to " + displayName(replied.getAsJsonObject("author"), null) + ") " + text;
		}
		return text.length() > 1000 ? text.substring(0, 1000) + "…" : text;
	}

	private static String displayName(JsonObject user, JsonObject member) {
		if (member != null && !string(member, "nick").isEmpty()) {
			return string(member, "nick");
		}
		if (!string(user, "global_name").isEmpty()) {
			return string(user, "global_name");
		}
		return string(user, "username");
	}

	private static String string(JsonObject object, String key) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
			return "";
		}
		return object.get(key).getAsString();
	}

	private static Thread daemon(Runnable r, String name) {
		Thread t = new Thread(r, name);
		t.setDaemon(true);
		return t;
	}
}
