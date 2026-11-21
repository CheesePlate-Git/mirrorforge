package de.hauke.mirrorforge.shared.server;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import de.hauke.mirrorforge.shared.model.LibraryData;
import de.hauke.mirrorforge.shared.model.LibraryItem;
import de.hauke.mirrorforge.shared.model.LibraryVersion;
import de.hauke.mirrorforge.shared.model.SharedPlacement;
import de.hauke.mirrorforge.shared.net.Payloads;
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
 * {@code /library}, {@code /share}, {@code /unshare} and {@code /placements}, the same on both servers.
 * With Mirrormatica {@code /library} opens the menu; without it the commands print to chat.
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
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher, java.util.function.Supplier<LibraryCommands> instance) {
		dispatcher.register(Commands.literal("library")
			.executes(ctx -> instance.get().open(ctx))
			.then(Commands.literal("list").executes(ctx -> instance.get().list(ctx)))
			.then(Commands.literal("download")
				.then(Commands.argument("project", StringArgumentType.string())
					.executes(ctx -> instance.get().download(ctx, 0, null))
					.then(Commands.argument("version", IntegerArgumentType.integer(0))
						.executes(ctx -> instance.get().download(ctx, IntegerArgumentType.getInteger(ctx, "version"), null))
						.then(Commands.argument("part", StringArgumentType.greedyString())
							.executes(ctx -> instance.get().download(ctx, IntegerArgumentType.getInteger(ctx, "version"),
								StringArgumentType.getString(ctx, "part")))))))
			.then(Commands.literal("describe")
				.then(Commands.argument("project", StringArgumentType.string())
					.then(Commands.argument("text", StringArgumentType.greedyString())
						.executes(ctx -> instance.get().action(ctx, "describe",
							List.of(StringArgumentType.getString(ctx, "project"), StringArgumentType.getString(ctx, "text")))))))
			.then(Commands.literal("delete")
				.then(Commands.argument("project", StringArgumentType.string())
					.executes(ctx -> instance.get().action(ctx, "delete", List.of(StringArgumentType.getString(ctx, "project")))))));

		dispatcher.register(Commands.literal("share")
			.then(Commands.argument("project", StringArgumentType.string())
				.then(Commands.argument("target", StringArgumentType.word())
					.executes(ctx -> instance.get().action(ctx, "share",
						List.of(StringArgumentType.getString(ctx, "project"), StringArgumentType.getString(ctx, "target")))))));
		dispatcher.register(Commands.literal("unshare")
			.then(Commands.argument("project", StringArgumentType.string())
				.executes(ctx -> instance.get().action(ctx, "unshare", List.of(StringArgumentType.getString(ctx, "project"))))
				.then(Commands.argument("player", StringArgumentType.word())
					.executes(ctx -> instance.get().action(ctx, "unshare",
						List.of(StringArgumentType.getString(ctx, "project"), StringArgumentType.getString(ctx, "player")))))));

		dispatcher.register(Commands.literal("placements")
			.executes(ctx -> instance.get().listPlacements(ctx))
			.then(Commands.literal("remove")
				.then(Commands.argument("name", StringArgumentType.greedyString())
					.executes(ctx -> instance.get().removePlacement(ctx)))));
	}

	// ------------------------------------------------------------------ menu

	private int open(CommandContext<CommandSourceStack> ctx) {
		ServerPlayer player = ctx.getSource().getPlayer();
		if (player != null && ClientNet.hasMod(player)) {
			sendMenu(player, true);
			return 1;
		}
		return list(ctx);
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

	// ------------------------------------------------------------------ chat versions

	private int list(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		backend.data(PlayerRef.of(source)).whenComplete((data, error) -> server.execute(() -> {
			if (error != null || data == null || !data.libraryOnline) {
				source.sendFailure(Component.literal(data != null && !data.message.isEmpty() ? data.message : "The library is not reachable right now."));
				return;
			}
			if (data.items.isEmpty()) {
				source.sendSuccess(() -> Component.literal("The library is empty. Export a project on the mirror with /project export <name>."), false);
				return;
			}
			source.sendSuccess(() -> Component.literal("Library (" + data.items.size() + "):").withStyle(ChatFormatting.GOLD), false);
			for (LibraryItem item : data.items) {
				LibraryVersion v = item.latest();
				MutableComponent line = Component.literal(" " + item.project).withStyle(ChatFormatting.AQUA)
					.append(Component.literal(" by " + item.owner + (item.isPublic() ? "" : " (private)")).withStyle(ChatFormatting.GRAY));
				if (v != null) {
					String coords = v.origin[0] + " " + v.origin[1] + " " + v.origin[2];
					line.append(Component.literal(" v" + v.version + (v.delta ? " delta" : "") + " at " + coords).withStyle(ChatFormatting.WHITE)
						.withStyle(Style.EMPTY.withClickEvent(new ClickEvent.CopyToClipboard(coords))
							.withHoverEvent(new HoverEvent.ShowText(Component.literal("Copy coordinates")))));
					line.append(Component.literal(" [download]").withStyle(Style.EMPTY.withColor(ChatFormatting.GREEN)
						.withClickEvent(new ClickEvent.RunCommand("/library download \"" + item.project + "\""))
						.withHoverEvent(new HoverEvent.ShowText(Component.literal("Needs the Mirrormatica client mod")))));
				}
				source.sendSuccess(() -> line, false);
			}
		}));
		return 1;
	}

	private int download(CommandContext<CommandSourceStack> ctx, int version, String part) {
		CommandSourceStack source = ctx.getSource();
		ServerPlayer player = source.getPlayer();
		if (player == null) {
			source.sendFailure(Component.literal("Only players can download."));
			return 0;
		}
		if (!ClientNet.hasMod(player)) {
			source.sendFailure(Component.literal("Downloading needs the Mirrormatica client mod. The coordinates are shown in /library list."));
			return 0;
		}
		String project = StringArgumentType.getString(ctx, "project");
		backend.download(PlayerRef.of(player), project, version, part).whenComplete((d, error) -> server.execute(() -> {
			if (error != null || d == null) {
				player.sendSystemMessage(Component.literal("Download failed: the library is not reachable.").withStyle(ChatFormatting.RED));
				return;
			}
			if (d.error() != null && !d.error().isEmpty()) {
				player.sendSystemMessage(Component.literal(d.error()).withStyle(ChatFormatting.RED));
				return;
			}
			ClientNet.sendFile(player, "library", d.sha256(), d.fileName(), d.folder(), d.data());
		}));
		return 1;
	}

	private int action(CommandContext<CommandSourceStack> ctx, String op, List<String> args) {
		CommandSourceStack source = ctx.getSource();
		CompletableFuture<String> result = backend.action(PlayerRef.of(source), op, args);
		result.whenComplete((message, error) -> server.execute(() -> {
			if (error != null || message == null) {
				source.sendFailure(Component.literal("The library is not reachable right now."));
			} else if (message.startsWith("!")) {
				source.sendFailure(Component.literal(message.substring(1)));
			} else {
				source.sendSuccess(() -> Component.literal(message).withStyle(ChatFormatting.GREEN), false);
				ServerPlayer player = source.getPlayer();
				if (player != null && ClientNet.hasMod(player)) {
					sendMenu(player, false); // refresh an open menu
				}
			}
		}));
		return 1;
	}

	private int listPlacements(CommandContext<CommandSourceStack> ctx) {
		List<SharedPlacement> list = placements.list();
		CommandSourceStack source = ctx.getSource();
		if (list.isEmpty()) {
			source.sendSuccess(() -> Component.literal("No shared placements on this server."), false);
			return 1;
		}
		source.sendSuccess(() -> Component.literal("Shared placements (" + list.size() + "):").withStyle(ChatFormatting.GOLD), false);
		for (SharedPlacement p : list) {
			String coords = p.origin[0] + " " + p.origin[1] + " " + p.origin[2];
			MutableComponent line = Component.literal(" " + p.name).withStyle(ChatFormatting.AQUA)
				.append(Component.literal(" by " + p.owner + ", " + p.dimension.replace("minecraft:", "") + " ").withStyle(ChatFormatting.GRAY))
				.append(Component.literal(coords).withStyle(Style.EMPTY.withColor(ChatFormatting.WHITE)
					.withClickEvent(new ClickEvent.CopyToClipboard(coords))
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("Copy coordinates")))));
			source.sendSuccess(() -> line, false);
		}
		return 1;
	}

	private int removePlacement(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		Component message = placements.remove(StringArgumentType.getString(ctx, "name"), PlayerRef.of(source));
		source.sendSuccess(() -> message, false);
		return 1;
	}
}
