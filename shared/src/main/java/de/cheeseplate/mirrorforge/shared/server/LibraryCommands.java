package de.cheeseplate.mirrorforge.shared.server;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import de.cheeseplate.mirrorforge.shared.model.LibraryItem;
import de.cheeseplate.mirrorforge.shared.model.LibraryVersion;
import de.cheeseplate.mirrorforge.shared.model.SharedPlacement;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * {@code /library} and {@code /placements}, the same on both servers.
 * {@code /library} opens the menu (needs Mirrormatica); the menu sends everything else as payloads.
 */
public final class LibraryCommands {
	private final LibraryBackend backend;
	private final PlacementService placements;
	private final MinecraftServer server;
	private final String role;

	public LibraryCommands(MinecraftServer server, String role, LibraryBackend backend, PlacementService placements) {
		this.server = server;
		this.role = role;
		this.backend = backend;
		this.placements = placements;
		ServerPlayNetworking.registerGlobalReceiver(Payloads.LibraryRequest.TYPE, (payload, context) -> sendMenu(context.player(), false));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.LibraryAction.TYPE, (payload, context) -> fileAction(context.player(), payload));
	}

	/** The only command: {@code /library} opens the menu. Everything else runs through the menu. */
	public static void register(CommandDispatcher<CommandSourceStack> dispatcher, java.util.function.Supplier<LibraryCommands> instance) {
		dispatcher.register(Commands.literal("library").executes(ctx -> instance.get().open(ctx)));
	}

	// ------------------------------------------------------------------ menu

	private int open(CommandContext<CommandSourceStack> ctx) {
		ServerPlayer player = ctx.getSource().getPlayer();
		if (player != null && ClientNet.hasMod(player)) {
			sendMenu(player, true);
			return 1;
		}
		ctx.getSource().sendFailure(Component.literal("The project library needs the Mirrormatica client mod (with Litematica)."));
		return 0;
	}

	public void sendMenu(ServerPlayer player, boolean open) {
		backend.data(PlayerRef.of(player)).whenComplete((data, error) -> server.execute(() -> {
			LibraryData result = data;
			if (error != null || result == null) {
				result = new LibraryData();
				result.role = role;
				result.libraryOnline = false;
				result.message = "The library is not reachable right now.";
			}
			if (!player.hasDisconnected()) {
				ServerPlayNetworking.send(player, new Payloads.LibraryPayload(open, Payloads.pack(result.toJson())));
				placements.sendList(player);
			}
		}));
	}

	/**
	 * Survival only: a zone change from the menu. Zones live on the mirror, so only {@code delete}
	 * is possible here; it is sent over MirrorLink and the mirror deletes the project for everyone.
	 */
	public void remoteZoneEdit(ServerPlayer player, Payloads.ZoneEditPayload payload) {
		if (!"delete".equals(payload.op())) {
			player.sendSystemMessage(Component.literal("Projects can only be changed on the mirror.").withStyle(ChatFormatting.RED));
			return;
		}
		backend.action(PlayerRef.of(player), LibraryWire.ACTION_DELETE_ZONE, List.of(payload.json())).whenComplete((text, error) -> server.execute(() -> {
			String result = error != null || text == null ? "!The mirror did not answer. Try again in a moment." : text;
			boolean failed = result.startsWith("!");
			player.sendSystemMessage(Component.literal(failed ? result.substring(1) : result)
				.withStyle(failed ? ChatFormatting.RED : ChatFormatting.GREEN));
			if (!player.hasDisconnected()) {
				sendMenu(player, false);
			}
		}));
	}

	/** Show (download and place) or download a project or section from the menu. */
	private void fileAction(ServerPlayer player, Payloads.LibraryAction action) {
		Payloads.FileWish wish;
		try {
			wish = LibraryData.GSON.fromJson(action.json(), Payloads.FileWish.class);
		} catch (RuntimeException e) {
			return;
		}
		boolean place = "show".equals(action.op());
		String part = wish.part == null || wish.part.isBlank() ? null : wish.part;
		backend.download(PlayerRef.of(player), wish.project, wish.version, part).whenComplete((d, error) -> server.execute(() -> {
			if (error != null || d == null) {
				player.sendSystemMessage(Component.literal("The library is not reachable right now.").withStyle(ChatFormatting.RED));
			} else if (d.error() != null && !d.error().isEmpty()) {
				player.sendSystemMessage(Component.literal(d.error()).withStyle(ChatFormatting.RED));
			} else {
				ClientNet.sendFile(player, place ? "library" : "download", d.sha256(), d.fileName(), d.folder(), d.data());
			}
		}));
	}
}
