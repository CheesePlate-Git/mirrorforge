package de.cheeseplate.mirrorforge.shared.server;

import de.cheeseplate.mirrorforge.shared.net.Payloads;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;

/** Server side of the connection to Mirrormatica clients. */
public final class ClientNet {
	private ClientNet() {
	}

	/** Registers the payload types and greets clients that have Mirrormatica. */
	public static void init(String role, Consumer<ServerPlayer> onModdedJoin) {
		Payloads.register();
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			ServerPlayer player = handler.getPlayer();
			if (hasMod(player)) {
				ServerPlayNetworking.send(player, new Payloads.ServerHello(role, Payloads.PROTOCOL));
				onModdedJoin.accept(player);
			}
		});
		ServerPlayNetworking.registerGlobalReceiver(Payloads.ClientHello.TYPE, (payload, context) -> {
			// Nothing to do yet: canSend() already tells us the client has the mod.
		});
	}

	/** True if the player's client registered the Mirrormatica channels. */
	public static boolean hasMod(ServerPlayer player) {
		return ServerPlayNetworking.canSend(player, Payloads.LibraryPayload.TYPE);
	}

	/** Sends a file in parts. Packets are queued by the connection, so this returns quickly. */
	public static void sendFile(ServerPlayer player, String kind, String key, String fileName, String folder, byte[] data) {
		int partSize = Payloads.DOWNLOAD_PART_BYTES;
		int total = Math.max(1, (data.length + partSize - 1) / partSize);
		for (int i = 0; i < total; i++) {
			int from = i * partSize;
			int to = Math.min(data.length, from + partSize);
			byte[] part = java.util.Arrays.copyOfRange(data, from, to);
			ServerPlayNetworking.send(player, new Payloads.FilePart(kind, key, fileName, folder, i, total, part));
		}
	}
}
