package de.cheeseplate.mirrorforge.link;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import de.cheeseplate.mirrorforge.core.CarpetSync;
import de.cheeseplate.mirrorforge.core.Crypto;
import de.cheeseplate.mirrorforge.shared.carpet.CarpetBridge;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import de.cheeseplate.mirrorforge.shared.server.ClientNet;
import de.cheeseplate.mirrorforge.shared.server.LibraryCommands;
import de.cheeseplate.mirrorforge.shared.server.PlacementService;
import de.cheeseplate.mirrorforge.shared.server.chat.ChatBridge;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Survival side: collects changed chunks and sends them to the mirror. */
public final class MirrorLink implements DedicatedServerModInitializer {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorLink");
	/** How often the outbox is written to disk. A timer, not ticks: an empty server pauses ticking. */
	private static final long OUTBOX_SAVE_INTERVAL_S = 30;

	private static Outbox outbox;
	private static LinkClient client;
	private static String setupProblem;
	private static ScheduledExecutorService timer;
	private static PlacementService placements;
	private static LibraryCommands libraryCommands;
	private static ChatBridge chat;

	@Override
	public void onInitializeServer() {
		ServerLifecycleEvents.SERVER_STARTING.register(MirrorLink::onStarting);
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			// Shared placements and the library menu work even before the link is set up.
			// The mirror keeps the shared placements; survival keeps a copy for when the mirror is down.
			placements = new PlacementService(server.getWorldPath(LevelResource.ROOT).resolve("mirrorlink").resolve("placements"),
				new PlacementService.Remote() {
					@Override
					public boolean connected() {
						LinkClient c = client;
						return c != null && c.isConnected();
					}

					@Override
					public java.util.concurrent.CompletableFuture<PlacementService.Answer> request(String op, String json, byte[] data) {
						LinkClient c = client;
						if (c == null) {
							return java.util.concurrent.CompletableFuture.failedFuture(new java.io.IOException("mirror not connected"));
						}
						return c.libraryRequest(op, json, data).thenApply(m -> new PlacementService.Answer(m.json(), m.data()));
					}
				});
			placements.start(server);
			libraryCommands = new LibraryCommands(server, Payloads.ROLE_SURVIVAL, new RemoteLibrary(() -> client), placements);
			startClient(server);
		});
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			if (timer != null) {
				timer.shutdownNow();
			}
			if (chat != null) {
				chat.stop();
				chat = null;
			}
			stopClient();
		});
		// Saves happen during shutdown after SERVER_STOPPING, so the outbox is written last.
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> saveOutbox());
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
			registerCommands(dispatcher);
			LibraryCommands.register(dispatcher, () -> libraryCommands);
		});
		ChatBridge.registerEvents();
		ClientNet.init(Payloads.ROLE_SURVIVAL, player -> {
			if (placements != null) {
				placements.sendList(player);
			}
		});
		// The ✕ button of the library: deleting a project from survival (needs the payload types from ClientNet.init).
		net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(Payloads.ZoneEditPayload.TYPE, (payload, context) -> {
			if (libraryCommands != null) {
				libraryCommands.remoteZoneEdit(context.player(), payload);
			}
		});
	}

	private static void onStarting(MinecraftServer server) {
		Path file = server.getWorldPath(LevelResource.ROOT).resolve("mirrorlink").resolve("outbox.txt");
		outbox = Outbox.load(file);
		ChangeTracker.setOutbox(outbox);
		if (outbox.size() > 0) {
			LOGGER.info("{} changed chunks from the last run are still waiting for the mirror", outbox.size());
		}
		timer = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "MirrorLink-Timer");
			t.setDaemon(true);
			return t;
		});
		timer.scheduleWithFixedDelay(MirrorLink::saveOutbox, OUTBOX_SAVE_INTERVAL_S, OUTBOX_SAVE_INTERVAL_S, TimeUnit.SECONDS);
	}

	private static void startClient(MinecraftServer server) {
		Path configFile = FabricLoader.getInstance().getConfigDir().resolve("mirrorlink.json");
		LinkConfig config;
		try {
			config = LinkConfig.loadOrCreate(configFile);
		} catch (IOException | RuntimeException e) {
			setupProblem = "config/mirrorlink.json could not be read: " + e.getMessage();
			LOGGER.error(setupProblem);
			return;
		}
		// Chat works without the link too (Discord only).
		chat = new ChatBridge(server, config.chat, "Survival", net.minecraft.network.chat.TextColor.GREEN, version(), line -> {
			LinkClient c = client;
			if (c != null) {
				c.sendChat(line);
			}
		});
		chat.start();
		if (!config.enabled) {
			setupProblem = "disabled in config/mirrorlink.json";
			LOGGER.info("MirrorLink is disabled in config. Changes are still collected.");
			return;
		}
		if (!config.isComplete()) {
			setupProblem = "config/mirrorlink.json needs host, port and secret";
			LOGGER.warn("MirrorLink is not set up yet. Fill in host, port and secret in {}. Changes are collected until then.", configFile);
			return;
		}
		byte[] secret;
		try {
			secret = Crypto.decodeSecret(config.secret);
		} catch (IllegalArgumentException e) {
			setupProblem = "secret in config/mirrorlink.json is invalid: " + e.getMessage();
			LOGGER.error(setupProblem);
			return;
		}
		setupProblem = null;
		int dataVersion = SharedConstants.getCurrentVersion().dataVersion().version();
		client = new LinkClient(config.host.trim(), config.port, secret, dataVersion, outbox);
		ChatBridge bridge = chat;
		client.setChatHandler(bridge::fromLink);
		LinkClient newClient = client;
		client.setSyncHandler(keys -> server.execute(() -> {
			// Loaded chunks may have changes that are not on disk yet: save first, like /mirror sync.
			// The records are queued after the save, so they are read with those changes.
			server.saveEverything(true, false, false);
			keys.forEach(newClient::queue);
			LOGGER.info("The mirror asked for {} records for /mirror-sync", keys.size());
		}));
		if (FabricLoader.getInstance().isModLoaded("carpet")) {
			CarpetSync carpet = CarpetBridge.start(server, true, newClient::sendCarpet);
			client.setCarpetHandler(update -> server.execute(() -> carpet.receive(update)));
			client.setConnectedHandler(() -> server.execute(carpet::connected));
		}
		client.start();
		LOGGER.info("MirrorLink started, sending changes to {}", client.target());
	}

	private static String version() {
		return FabricLoader.getInstance().getModContainer("mirrorlink")
			.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
	}

	private static void stopClient() {
		if (client != null) {
			client.stop();
		}
	}

	private static void saveOutbox() {
		if (outbox != null) {
			outbox.save(client != null ? client.inFlightKeys() : java.util.List.of());
		}
	}

	// ------------------------------------------------------------------ commands

	private static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("mirror")
			.requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS))
			.then(Commands.literal("status").executes(MirrorLink::status))
			.then(Commands.literal("sync").executes(MirrorLink::sync))
			.then(Commands.literal("pause").executes(ctx -> setPaused(ctx, true)))
			.then(Commands.literal("resume").executes(ctx -> setPaused(ctx, false))));
	}

	private static int status(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		int pending = outbox != null ? outbox.size() : 0;
		if (chat != null) {
			for (String line : chat.statusLines()) {
				source.sendSuccess(() -> Component.literal(line).withStyle(ChatFormatting.GRAY), false);
			}
		}
		if (client == null) {
			source.sendSuccess(() -> Component.literal("MirrorLink: not running (" + setupProblem + ")").withStyle(ChatFormatting.YELLOW), false);
			source.sendSuccess(() -> Component.literal("Waiting chunks: " + pending), false);
			return 0;
		}
		LinkClient.State state = client.state();
		ChatFormatting color = switch (state) {
			case CONNECTED -> ChatFormatting.GREEN;
			case REFUSED -> ChatFormatting.RED;
			default -> ChatFormatting.YELLOW;
		};
		source.sendSuccess(() -> Component.literal("MirrorLink → " + client.target() + ": ").append(Component.literal(state.label).withStyle(color)), false);
		if (state == LinkClient.State.CONNECTED) {
			long since = client.connectedSince();
			long rtt = client.roundTripMs();
			source.sendSuccess(() -> Component.literal("Connected for " + formatAge(since) + (rtt >= 0 ? ", ping " + rtt + " ms" : "")), false);
		} else if (!client.lastError().isEmpty()) {
			source.sendSuccess(() -> Component.literal("Last error: " + client.lastError()).withStyle(ChatFormatting.GRAY), false);
		}
		long lastConfirm = client.lastConfirmAt();
		source.sendSuccess(() -> Component.literal("Waiting chunks: " + pending + " (+" + client.inFlightCount() + " in transit)"), false);
		source.sendSuccess(() -> Component.literal("Sent since start: " + client.sentTotal() + ", confirmed: " + client.confirmedTotal()
			+ (lastConfirm > 0 ? ", last " + formatAge(lastConfirm) + " ago" : "")), false);
		return 1;
	}

	private static int sync(CommandContext<CommandSourceStack> ctx) {
		MinecraftServer server = ctx.getSource().getServer();
		// Same as an autosave: every unsaved chunk is written, and each write lands in the outbox.
		server.saveEverything(true, false, false);
		int pending = outbox != null ? outbox.size() : 0;
		ctx.getSource().sendSuccess(() -> Component.literal("Saved the world. Changed chunks are on their way to the mirror ("
			+ pending + " still waiting). Check with /mirror status."), true);
		return 1;
	}

	private static int setPaused(CommandContext<CommandSourceStack> ctx, boolean paused) {
		if (client == null) {
			ctx.getSource().sendFailure(Component.literal("MirrorLink is not running (" + setupProblem + ")"));
			return 0;
		}
		client.setPaused(paused);
		ctx.getSource().sendSuccess(() -> Component.literal(paused
			? "Sync paused. Changes are still collected and sent after /mirror resume."
			: "Sync resumed."), true);
		return 1;
	}

	static String formatAge(long epochMs) {
		Duration d = Duration.ofMillis(Math.max(0, System.currentTimeMillis() - epochMs));
		if (d.toHours() > 0) {
			return d.toHours() + " h " + d.toMinutesPart() + " min";
		}
		if (d.toMinutes() > 0) {
			return d.toMinutes() + " min " + d.toSecondsPart() + " s";
		}
		return d.toSeconds() + " s";
	}
}
