package de.cheeseplate.mirrorforge.shared.server;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

/** Who is asking: enough to check permissions, also across the link to the mirror. */
public record PlayerRef(String uuid, String name, boolean admin) {
	public static final int ADMIN_LEVEL = 3;

	public static PlayerRef of(ServerPlayer player) {
		return new PlayerRef(player.getUUID().toString(), player.getName().getString(),
			player.createCommandSourceStack().hasPermission(ADMIN_LEVEL));
	}

	/** The console and command blocks act as an admin without a player. */
	public static PlayerRef of(CommandSourceStack source) {
		ServerPlayer player = source.getPlayer();
		if (player != null) {
			return of(player);
		}
		return new PlayerRef("", source.getTextName(), source.hasPermission(ADMIN_LEVEL));
	}
}
