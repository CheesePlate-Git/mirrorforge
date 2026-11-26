package de.cheeseplate.mirrorforge.shared.server.chat;

import de.cheeseplate.mirrorforge.core.Messages;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shares the chat of survival and mirror over MirrorLink and, if set up, with a Discord channel.
 * Every player name gets the tag of its server, e.g. "[Survival] Steve".
 *
 * <p>Lines from the other server are shown to each player directly instead of being broadcast,
 * so they never come back as a game message of this server.
 */
public final class ChatBridge {
	private static final Logger LOGGER = LoggerFactory.getLogger("Chat");
	private static volatile ChatBridge active;

	private final MinecraftServer server;
	private final ChatSettings settings;
	private final String serverName;
	private final ChatFormatting color;
	private final Consumer<Messages.ChatLine> peer;
	private final DiscordBridge discord;

	/**
	 * @param defaultName "Survival" or "Mirror", used when the config names none
	 * @param peer        sends a line to the other server; drops it when not connected
	 */
	public ChatBridge(MinecraftServer server, ChatSettings settings, String defaultName, ChatFormatting defaultColor,
		String version, Consumer<Messages.ChatLine> peer) {
		this.server = server;
		this.settings = settings;
		this.serverName = settings.serverName == null || settings.serverName.isBlank() ? defaultName : settings.serverName.trim();
		ChatFormatting configured = settings.tagColor == null ? null : ChatFormatting.getByName(settings.tagColor.trim());
		this.color = configured != null && configured.isColor() ? configured : defaultColor;
		this.peer = peer;
		ChatSettings.Discord d = settings.discord != null ? settings.discord : new ChatSettings.Discord();
		this.discord = d.canSend() ? new DiscordBridge(d, version, this::fromDiscord) : null;
	}

	/** Registers the chat events once; they go to the bridge of the running server. */
	public static void registerEvents() {
		ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
			ChatBridge bridge = active;
			if (bridge != null) {
				bridge.local(Messages.ChatLine.CHAT, sender, message.decoratedContent().getString());
			}
		});
		ServerMessageEvents.COMMAND_MESSAGE.register((message, source, params) -> {
			ChatBridge bridge = active;
			if (bridge != null) {
				// /say and /me: send them the way they look in chat.
				bridge.local(Messages.ChatLine.EVENT, null, params.decorate(message.decoratedContent()).getString());
			}
		});
		ServerMessageEvents.GAME_MESSAGE.register((server, message, overlay) -> {
			ChatBridge bridge = active;
			if (bridge != null && !overlay && bridge.settings.events) {
				// Joins, leaves, deaths, advancements: everything the server tells all players.
				bridge.local(Messages.ChatLine.EVENT, null, message.getString());
			}
		});
	}

	public void start() {
		if (discord != null) {
			discord.start();
		}
		active = this;
		LOGGER.info("Chat: sync with the other server {}, Discord {}", settings.sync ? "on" : "off",
			discord != null ? "set up" : "not set up");
	}

	public void stop() {
		if (active == this) {
			active = null;
		}
		if (discord != null) {
			discord.stop();
		}
	}

	/** For /mirror status. */
	public List<String> statusLines() {
		return List.of("Chat sync with the other server: " + (settings.sync ? "on" : "off") + ", this server is [" + serverName + "]",
			"Discord: " + (discord != null ? discord.status() : "not set up"));
	}

	/** Puts the server tag in front of a player name in this server's own chat. */
	public static Component decorateName(Component name) {
		ChatBridge bridge = active;
		if (bridge == null || !bridge.tagsShown()) {
			return name;
		}
		return Component.empty().append(tag(bridge.serverName, bridge.color)).append(name);
	}

	/** Tags only make sense when chat leaves this server. */
	private boolean tagsShown() {
		return settings.sync || discord != null;
	}

	// ------------------------------------------------------------------ lines from here

	private void local(byte kind, ServerPlayer player, String text) {
		String name = player != null ? player.getName().getString() : "";
		String uuid = player != null ? player.getUUID().toString() : "";
		Messages.ChatLine line = new Messages.ChatLine(kind, serverName, color.getName(), name, uuid, text);
		if (settings.sync) {
			peer.accept(line);
		}
		toDiscord(line);
	}

	// ------------------------------------------------------------------ lines from elsewhere

	/** A line from the other server; may be called from any thread. */
	public void fromLink(Messages.ChatLine line) {
		if (!settings.sync) {
			return;
		}
		if (line.kind() == Messages.ChatLine.EVENT && !settings.events) {
			return;
		}
		server.execute(() -> {
			show(line);
			if (line.kind() != Messages.ChatLine.DISCORD) {
				toDiscord(line);
			}
		});
	}

	private void fromDiscord(String author, String text) {
		Messages.ChatLine line = new Messages.ChatLine(Messages.ChatLine.DISCORD, "Discord", ChatFormatting.BLUE.getName(), author, "", text);
		server.execute(() -> {
			show(line);
			if (settings.sync) {
				peer.accept(line);
			}
		});
	}

	private void show(Messages.ChatLine line) {
		ChatFormatting lineColor = ChatFormatting.getByName(line.color());
		MutableComponent tag = tag(line.server(), lineColor != null && lineColor.isColor() ? lineColor : ChatFormatting.GRAY);
		MutableComponent shown = line.kind() == Messages.ChatLine.EVENT
			? Component.empty().append(tag).append(Component.literal(line.text()).withStyle(ChatFormatting.YELLOW))
			: Component.literal("<").append(tag).append(line.name()).append("> ").append(line.text());
		LOGGER.info("{}", shown.getString());
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			player.sendSystemMessage(shown);
		}
	}

	private void toDiscord(Messages.ChatLine line) {
		if (discord == null || line.kind() == Messages.ChatLine.DISCORD) {
			return;
		}
		String text = stripFormatting(line.text());
		String prefix = "[" + line.server() + "]";
		if (line.kind() == Messages.ChatLine.EVENT) {
			discord.send(new DiscordBridge.Post(line.server(), "", "*" + escape(text) + "*", "*" + escape(prefix + " " + text) + "*"));
			return;
		}
		String avatar = settings.discord.avatarUrl == null || line.uuid().isEmpty() ? ""
			: settings.discord.avatarUrl.replace("{uuid}", line.uuid()).replace("{name}", line.name());
		discord.send(new DiscordBridge.Post(prefix + " " + line.name(), avatar, text,
			"**" + escape(prefix + " " + line.name()) + ":** " + text));
	}

	private static MutableComponent tag(String server, ChatFormatting color) {
		return Component.literal("[" + server + "] ").withStyle(color);
	}

	private static String stripFormatting(String text) {
		return text.replaceAll("§.", "");
	}

	/** Names like Hello_World_ would turn into italics in Discord. */
	private static String escape(String text) {
		return text.replaceAll("([\\\\*_~`|>])", "\\\\$1");
	}
}
