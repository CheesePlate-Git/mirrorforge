package de.cheeseplate.mirrorforge.shared.server.chat;

/** The "chat" part of config/mirrorlink.json (survival) and config/mirrorforge.json (mirror). */
public final class ChatSettings {
	/** Show the chat of the other server here, and send this server's chat there. */
	public boolean sync = true;
	/** Shown in front of every player name, e.g. "[Survival] Steve". Empty = "Survival" or "Mirror". */
	public String serverName = "";
	/** Color of that tag: a Minecraft color name like green, aqua, gold. Empty = green or aqua. */
	public String tagColor = "";
	/** Also send joins, leaves, deaths and advancements (to the other server and to Discord). */
	public boolean events = true;
	/** Discord channel for the chat of both servers. Set it up on one of the two servers only. */
	public Discord discord = new Discord();

	public static final class Discord {
		/**
		 * Token of a Discord bot (Developer Portal, Bot, Reset Token). Needed to show Discord
		 * messages in Minecraft. The bot needs the "Message Content Intent".
		 */
		public String botToken = "";
		/** Id of the channel (Discord developer mode, right click on the channel, Copy Channel ID). */
		public String channelId = "";
		/**
		 * Optional webhook of the same channel (channel settings, Integrations). Messages then
		 * show each player's own name and head. Without a bot token, Discord only receives.
		 */
		public String webhookUrl = "";
		/** Picture of the player for webhook messages; {uuid} and {name} are filled in. Empty = none. */
		public String avatarUrl = "https://mc-heads.net/avatar/{uuid}";

		public boolean canRead() {
			return !botToken.isBlank() && !channelId.isBlank();
		}

		public boolean canSend() {
			return !webhookUrl.isBlank() || canRead();
		}
	}
}
