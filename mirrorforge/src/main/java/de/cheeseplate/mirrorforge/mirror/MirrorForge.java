package de.cheeseplate.mirrorforge.mirror;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.commands.suggestions.SuggestionProviders;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import de.cheeseplate.mirrorforge.core.CarpetSync;
import de.cheeseplate.mirrorforge.core.ChunkKey;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import de.cheeseplate.mirrorforge.core.Crypto;
import de.cheeseplate.mirrorforge.core.Messages;
import de.cheeseplate.mirrorforge.mirror.project.BaseStore;
import de.cheeseplate.mirrorforge.mirror.project.Exporter;
import de.cheeseplate.mirrorforge.mirror.project.LibraryStore;
import de.cheeseplate.mirrorforge.mirror.project.Project;
import de.cheeseplate.mirrorforge.mirror.project.ProjectCommands;
import de.cheeseplate.mirrorforge.mirror.project.ProjectStore;
import de.cheeseplate.mirrorforge.shared.carpet.CarpetBridge;
import de.cheeseplate.mirrorforge.shared.model.ProjectView;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import de.cheeseplate.mirrorforge.shared.server.ClientNet;
import de.cheeseplate.mirrorforge.shared.server.LibraryCommands;
import de.cheeseplate.mirrorforge.shared.server.LibraryWire;
import de.cheeseplate.mirrorforge.shared.server.PlacementService;
import de.cheeseplate.mirrorforge.shared.server.PlayerRef;
import de.cheeseplate.mirrorforge.shared.server.chat.ChatBridge;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Mirror side: receives chunks from MirrorLink and writes them into this world. */
public final class MirrorForge implements DedicatedServerModInitializer {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");
	/** How often the inbox is worked on. */
	private static final long APPLY_INTERVAL_MS = 250;

	private static Inbox inbox;
	private static ChunkApplier applier;
	private static LinkServer linkServer;
	private static String setupProblem;
	private static ScheduledExecutorService timer;
	private static final AtomicBoolean APPLY_QUEUED = new AtomicBoolean();
	private static ProjectStore projects;
	private static BaseStore base;
	private static LibraryStore library;
	private static PlacementService placements;
	private static ProjectCommands projectCommands;
	private static LibraryCommands libraryCommands;
	private static ChatBridge chat;
	private static ForcedSync forcedSync;
	private static TestWorld testWorld;
	/** Keeps a chunk fully loaded until /mirror-sync replaced it; not saved with the world. */
	private static final TicketType SYNC_TICKET = Registry.register(BuiltInRegistries.TICKET_TYPE,
		Identifier.fromNamespaceAndPath("mirrorforge", "sync"), new TicketType(TicketType.NO_TIMEOUT, TicketType.FLAG_LOADING));
	/** Largest area of one /mirror-sync, in chunks (32 × 32). */
	private static final int MAX_SYNC_CHUNKS = 1024;
	/** For work from the link thread that has to run on the server thread. */
	private static volatile MinecraftServer mirrorServer;

	@Override
	public void onInitializeServer() {
		ServerLifecycleEvents.SERVER_STARTED.register(MirrorForge::onStarted);
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			if (timer != null) {
				timer.shutdownNow();
			}
			if (chat != null) {
				chat.stop();
				chat = null;
			}
			if (linkServer != null) {
				linkServer.stop();
			}
		});
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
			registerCommands(dispatcher);
			LibraryCommands.register(dispatcher, () -> libraryCommands);
			TestWorld.register(dispatcher, () -> testWorld);
		});
		ChatBridge.registerEvents();
		ClientNet.init(Payloads.ROLE_MIRROR, player -> {
			if (placements != null) {
				placements.sendList(player);
			}
		});
	}

	/**
	 * An empty server pauses its ticks after a minute (pause-when-empty-seconds), but still runs
	 * queued tasks. So the applier is driven by a timer that queues a task on the server thread,
	 * instead of by tick events: the mirror keeps up to date while nobody is online.
	 */
	private static void startApplyTimer(MinecraftServer server) {
		timer = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "MirrorForge-Timer");
			t.setDaemon(true);
			return t;
		});
		timer.scheduleWithFixedDelay(() -> {
			if (inbox.size() > 0 && APPLY_QUEUED.compareAndSet(false, true)) {
				server.execute(() -> {
					APPLY_QUEUED.set(false);
					applier.run(server);
				});
			}
		}, APPLY_INTERVAL_MS, APPLY_INTERVAL_MS, TimeUnit.MILLISECONDS);
	}

	private static void onStarted(MinecraftServer server) {
		Path configFile = FabricLoader.getInstance().getConfigDir().resolve("mirrorforge.json");
		MirrorConfig config;
		try {
			config = MirrorConfig.load(configFile);
			if (config.secret == null || config.secret.isBlank()) {
				config.secret = Crypto.generateSecret();
				LOGGER.info("Created a new MirrorLink secret in {}. Copy it into config/mirrorlink.json on the survival server.", configFile);
			}
			config.save(configFile); // also writes new fields with their defaults
		} catch (IOException | RuntimeException e) {
			setupProblem = "config/mirrorforge.json could not be read: " + e.getMessage();
			LOGGER.error(setupProblem);
			return;
		}

		try {
			inbox = Inbox.open(server.getWorldPath(LevelResource.ROOT).resolve("mirrorforge").resolve("inbox"));
		} catch (IOException e) {
			setupProblem = "inbox folder could not be opened: " + e.getMessage();
			LOGGER.error(setupProblem);
			return;
		}
		startProjects(server, config);
		if (config.chat == null) {
			config.chat = new de.cheeseplate.mirrorforge.shared.server.chat.ChatSettings();
		}
		chat = new ChatBridge(server, config.chat, "Mirror", net.minecraft.network.chat.TextColor.AQUA, version(), line -> {
			LinkServer link = linkServer;
			if (link != null) {
				link.sendChat(line);
			}
		});
		chat.start();
		applier = new ChunkApplier(inbox);
		applier.setZones(projects, base);
		applier.setPaused(!config.applyChanges);
		forcedSync = new ForcedSync(server);
		applier.setForcedSync(forcedSync, SYNC_TICKET);
		startApplyTimer(server);
		if (inbox.size() > 0) {
			LOGGER.info("{} received chunks are waiting to be applied", inbox.size());
		}

		if (config.listenPort <= 0 || config.listenPort > 65535) {
			setupProblem = "listenPort in config/mirrorforge.json is not set";
			LOGGER.warn("MirrorForge is not listening yet. Set listenPort in {} to the extra port opened in the panel.", configFile);
			return;
		}
		byte[] secret;
		try {
			secret = Crypto.decodeSecret(config.secret);
		} catch (IllegalArgumentException e) {
			setupProblem = "secret in config/mirrorforge.json is invalid: " + e.getMessage();
			LOGGER.error(setupProblem);
			return;
		}
		int dataVersion = SharedConstants.getCurrentVersion().dataVersion().version();
		LinkServer newServer = new LinkServer(config.bindAddress, config.listenPort, secret, dataVersion, inbox);
		if (FabricLoader.getInstance().isModLoaded("carpet")) {
			// Before the start: survival sends its rules as soon as it is connected.
			CarpetSync carpet = CarpetBridge.start(server, false, newServer::sendCarpet);
			newServer.setCarpetHandler(update -> server.execute(() -> carpet.receive(update)));
		}
		try {
			newServer.start();
		} catch (IOException e) {
			setupProblem = "could not listen on port " + config.listenPort + ": " + e.getMessage();
			LOGGER.error("MirrorForge {}. Is the port opened for this server in the panel?", setupProblem);
			return;
		}
		newServer.setPendingBaseChunks(base::pendingKeys);
		newServer.setLibraryHandler(MirrorForge::answerSurvival);
		newServer.setChatHandler(chat::fromLink);
		newServer.setReceivedListener(forcedSync::received);
		base.setRequester(keys -> {
			if (newServer.requestChunks(keys)) {
				LOGGER.info("Asked survival for {} chunks of a project zone", keys.size());
			}
		});
		linkServer = newServer;
		setupProblem = null;
		LOGGER.info("MirrorForge is waiting for MirrorLink on port {}", config.listenPort);
		LOGGER.info("Internal addresses of this server: {}, host name: {}. If both servers run on the same machine, use the host name "
			+ "(on a hosting panel the server's full id) as host in mirrorlink.json: the addresses can change on a restart.", internalAddresses(), hostName());
	}

	/** Zones, their survival base, the library, shared placements and the player commands. */
	private static void startProjects(MinecraftServer server, MirrorConfig config) {
		mirrorServer = server;
		Path root = server.getWorldPath(LevelResource.ROOT).resolve("mirrorforge");
		testWorld = new TestWorld(root);
		testWorld.load();
		projects = new ProjectStore(root.resolve("projects.json"));
		projects.load();
		base = new BaseStore(root.resolve("base"));
		base.load();
		library = new LibraryStore(root.resolve("library"));
		library.load();
		library.setMaxStoragePerPlayer((long) Math.max(1, config.maxLibraryMbPerPlayer) * 1024 * 1024);
		library.setProjectViews(MirrorForge::projectViews);
		projectCommands = new ProjectCommands(projects, base, new Exporter(library, base), library, () -> {
		});
		projectCommands.setMaxZoneVolume(Math.max(1, config.maxZoneVolume));
		projectCommands.setMaxAreaChunks(Math.max(1, config.maxAreaChunks));
		placements = new PlacementService(root.resolve("placements"));
		placements.start(server);
		libraryCommands = new LibraryCommands(server, Payloads.ROLE_MIRROR, library, placements);
		ServerPlayNetworking.registerGlobalReceiver(Payloads.ZoneEditPayload.TYPE, (payload, context) -> {
			ServerPlayer player = context.player();
			if (projectCommands != null) {
				projectCommands.handleEdit(player, payload);
				libraryCommands.sendMenu(player, false);
			}
		});
		if (!projects.all().isEmpty()) {
			LOGGER.info("{} project zones are protected from the sync", projects.all().size());
		}
	}

	/** Called on the server thread for players on the mirror: every zone: projects are visible to everyone. */
	private static List<ProjectView> projectViews(PlayerRef who) {
		List<ProjectView> views = new ArrayList<>();
		for (Project p : projects.all()) {
			views.add(p.view(base.missingCount(p.dimension, p.box())));
		}
		return views;
	}

	/** Library requests of players on survival. Runs on the link thread; the library is thread-safe. */
	private static Messages.LibraryMessage answerSurvival(Messages.LibraryMessage request) {
		try {
			if (PlacementService.isRemoteOp(request.op())) {
				if (placements == null) {
					return new Messages.LibraryMessage(request.id(), "", LibraryWire.error("The mirror is still starting."), new byte[0]);
				}
				PlacementService.Answer a = placements.answerRemote(request.op(), request.json(), request.data());
				return new Messages.LibraryMessage(request.id(), "", a.json(), a.data());
			}
			LibraryWire.Request r = LibraryWire.parseRequest(request.json());
			return switch (request.op()) {
				case LibraryWire.OP_DATA -> {
					var data = library.dataNow(r.who(), false);
					data.role = Payloads.ROLE_SURVIVAL;
					yield new Messages.LibraryMessage(request.id(), "", data.toJson(), new byte[0]);
				}
				case LibraryWire.OP_ACTION -> {
					String text = LibraryWire.ACTION_DELETE_ZONE.equals(r.action()) ? deleteZoneForSurvival(r)
						: library.actionNow(r.who(), r.action(), r.args());
					String json = text.startsWith("!") ? LibraryWire.error(text.substring(1)) : LibraryWire.message(text);
					yield new Messages.LibraryMessage(request.id(), "", json, new byte[0]);
				}
				case LibraryWire.OP_DOWNLOAD -> {
					var d = library.downloadNow(r.who(), r.project(), r.version(), r.part());
					yield new Messages.LibraryMessage(request.id(), "", LibraryWire.downloadHeader(d), d.data());
				}
				default -> new Messages.LibraryMessage(request.id(), "", LibraryWire.error("Unknown request " + request.op()), new byte[0]);
			};
		} catch (RuntimeException e) {
			LOGGER.warn("Bad library request from survival: {}", e.getMessage());
			return new Messages.LibraryMessage(request.id(), "", LibraryWire.error("The mirror could not answer."), new byte[0]);
		}
	}

	/**
	 * Deletes a project for a player on survival. Zones are read by the sync on the server thread,
	 * so the change runs there too; the link thread waits for it.
	 */
	private static String deleteZoneForSurvival(LibraryWire.Request r) {
		MinecraftServer server = mirrorServer;
		if (server == null || projectCommands == null) {
			return "!The mirror is still starting.";
		}
		if (r.args().isEmpty()) {
			return "!Missing project name.";
		}
		try {
			return server.submit(() -> projectCommands.deleteZone(r.who(), r.args().get(0))).get(10, TimeUnit.SECONDS);
		} catch (java.util.concurrent.TimeoutException e) {
			return "!The mirror is busy. Check the library again in a moment.";
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return "!The mirror could not delete it.";
		} catch (java.util.concurrent.ExecutionException e) {
			LOGGER.error("Deleting {} for survival failed", r.args().get(0), e.getCause());
			return "!The mirror could not delete it.";
		}
	}

	/** Host name of this machine/container; in a panel's container it stays the same after a restart. */
	private static String hostName() {
		try {
			return java.net.InetAddress.getLocalHost().getHostName();
		} catch (java.io.IOException e) {
			return "unknown";
		}
	}

	/** IPv4 addresses of this machine/container, without loopback. */
	private static String internalAddresses() {
		List<String> result = new ArrayList<>();
		try {
			for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
				if (!nic.isUp() || nic.isLoopback()) continue;
				nic.getInterfaceAddresses().forEach(a -> {
					if (a.getAddress() instanceof Inet4Address) result.add(a.getAddress().getHostAddress());
				});
			}
		} catch (SocketException e) {
			return "unknown (" + e.getMessage() + ")";
		}
		return result.isEmpty() ? "none found" : String.join(", ", result);
	}

	// ------------------------------------------------------------------ commands

	private static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("mirror")
			.requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS))
			.then(Commands.literal("status").executes(MirrorForge::status))
			.then(Commands.literal("pause").executes(ctx -> setPaused(ctx, true)))
			.then(Commands.literal("resume").executes(ctx -> setPaused(ctx, false)))
			.then(LevelTicks.command()));
		// /mirror-sync [<x> <z>] [<x> <z>]: chunk coordinates, suggested from the player's chunk.
		dispatcher.register(Commands.literal("mirror-sync")
			.requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
			.executes(ctx -> {
				ChunkPos here = here(ctx.getSource());
				return forceSync(ctx, here.x(), here.z(), here.x(), here.z());
			})
			.then(Commands.argument("chunk1_x", IntegerArgument.integer()).suggests(SuggestionProviders.serverOnly((server, ctx, b) -> suggestChunk(ctx, b, true)))
				.then(Commands.argument("chunk1_z", IntegerArgument.integer()).suggests(SuggestionProviders.serverOnly((server, ctx, b) -> suggestChunk(ctx, b, false)))
					.executes(ctx -> {
						int x = IntegerArgument.getInteger(ctx, "chunk1_x");
						int z = IntegerArgument.getInteger(ctx, "chunk1_z");
						return forceSync(ctx, x, z, x, z);
					})
					.then(Commands.argument("chunk2_x", IntegerArgument.integer()).suggests(SuggestionProviders.serverOnly((server, ctx, b) -> suggestChunk(ctx, b, true)))
						.then(Commands.argument("chunk2_z", IntegerArgument.integer()).suggests(SuggestionProviders.serverOnly((server, ctx, b) -> suggestChunk(ctx, b, false)))
							.executes(ctx -> forceSync(ctx, IntegerArgument.getInteger(ctx, "chunk1_x"), IntegerArgument.getInteger(ctx, "chunk1_z"),
								IntegerArgument.getInteger(ctx, "chunk2_x"), IntegerArgument.getInteger(ctx, "chunk2_z"))))))));
	}

	private static ChunkPos here(CommandSourceStack source) {
		return ChunkPos.containing(BlockPos.containing(source.getPosition()));
	}

	/** Suggests the chunk the player stands in: "x z" for an x argument, "z" for a z argument. */
	private static CompletableFuture<Suggestions> suggestChunk(CommandContext<? extends SuggestionContext> ctx, SuggestionsBuilder builder, boolean xArgument) {
		ChunkPos here = ChunkPos.containing(BlockPos.containing(ctx.getSource().position()));
		if (xArgument) {
			builder.suggest(here.x() + " " + here.z());
			builder.suggest(here.x());
		} else {
			builder.suggest(here.z());
		}
		return builder.buildFuture();
	}

	/**
	 * Overwrites the chunks from (x1, z1) to (x2, z2) with survival's version, also inside project
	 * zones and while players see them.
	 */
	private static int forceSync(CommandContext<CommandSourceStack> ctx, int x1, int z1, int x2, int z2) {
		CommandSourceStack source = ctx.getSource();
		if (TestWorld.is(source.getLevel().dimension().identifier().toString())) {
			source.sendFailure(Component.literal("The test world is not synced with survival."));
			return 0;
		}
		if (linkServer == null || applier == null || forcedSync == null) {
			source.sendFailure(Component.literal("MirrorForge is not running (" + setupProblem + ")"));
			return 0;
		}
		if (linkServer.connectedPeer() == null) {
			source.sendFailure(Component.literal("Survival is not connected. Check with /mirror status."));
			return 0;
		}
		int minX = Math.min(x1, x2);
		int maxX = Math.max(x1, x2);
		int minZ = Math.min(z1, z2);
		int maxZ = Math.max(z1, z2);
		long count = (long) (maxX - minX + 1) * (maxZ - minZ + 1);
		if (count > MAX_SYNC_CHUNKS) {
			source.sendFailure(Component.literal("That is " + count + " chunks; at most " + MAX_SYNC_CHUNKS + " (32 × 32) at once."));
			return 0;
		}
		String dimension = source.getLevel().dimension().identifier().toString();
		List<ChunkKey> keys = new ArrayList<>((int) count * 2);
		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				keys.add(new ChunkKey(dimension, ChunkKey.Kind.CHUNK, x, z));
				keys.add(new ChunkKey(dimension, ChunkKey.Kind.ENTITIES, x, z));
			}
		}
		forcedSync.start(source, keys, (int) count);
		if (!linkServer.requestSync(keys)) {
			forcedSync.cancel(keys);
			source.sendFailure(Component.literal("Could not reach survival. Check with /mirror status."));
			return 0;
		}
		String area = count == 1 ? "chunk " + minX + ", " + minZ
			: count + " chunks from " + minX + ", " + minZ + " to " + maxX + ", " + maxZ;
		source.sendSuccess(() -> Component.literal("Asked survival for " + area + ". They overwrite the mirror as soon as they arrive, "
			+ "also inside project zones.").withStyle(ChatFormatting.GRAY), true);
		if (applier.isPaused()) {
			source.sendSuccess(() -> Component.literal("Applying is paused: they wait until /mirror resume.").withStyle(ChatFormatting.YELLOW), false);
		}
		return (int) count;
	}

	private static String version() {
		return FabricLoader.getInstance().getModContainer("mirrorforge")
			.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");
	}

	private static int status(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		if (chat != null) {
			for (String line : chat.statusLines()) {
				source.sendSuccess(() -> Component.literal(line).withStyle(ChatFormatting.GRAY), false);
			}
		}
		if (linkServer == null) {
			source.sendSuccess(() -> Component.literal("MirrorForge: not listening (" + setupProblem + ")").withStyle(ChatFormatting.YELLOW), false);
		} else {
			String peer = linkServer.connectedPeer();
			if (peer != null) {
				source.sendSuccess(() -> Component.literal("Survival connected from " + peer + " for " + formatAge(linkServer.connectedSince())).withStyle(ChatFormatting.GREEN), false);
			} else {
				source.sendSuccess(() -> Component.literal("Listening on port " + linkServer.port() + ", survival not connected").withStyle(ChatFormatting.YELLOW), false);
				String internal = internalAddresses() + ", host name " + hostName();
				source.sendSuccess(() -> Component.literal("Internal addresses: " + internal).withStyle(ChatFormatting.GRAY), false);
				if (!linkServer.lastRefusal().isEmpty()) {
					source.sendSuccess(() -> Component.literal("Last refused: " + linkServer.lastRefusal()).withStyle(ChatFormatting.GRAY), false);
				}
			}
			long lastReceived = linkServer.lastReceivedAt();
			source.sendSuccess(() -> Component.literal("Received since start: " + linkServer.receivedTotal()
				+ (lastReceived > 0 ? ", last " + formatAge(lastReceived) + " ago" : "")), false);
		}
		if (projects != null && !projects.all().isEmpty()) {
			int pending = base.pendingKeys().size();
			source.sendSuccess(() -> Component.literal("Project zones: " + projects.all().size() + " (protected from the sync)"
				+ (pending > 0 ? ", " + pending + " chunks of survival state still requested" : "")), false);
		}
		if (applier != null) {
			long lastApplied = applier.lastAppliedAt();
			source.sendSuccess(() -> Component.literal("Applied since start: " + applier.appliedTotal()
				+ (applier.baseTotal() > 0 ? " (+" + applier.baseTotal() + " inside zones, kept as their survival state)" : "")
				+ (lastApplied > 0 ? ", last " + formatAge(lastApplied) + " ago" : "")
				+ (applier.isPaused() ? " (applying paused)" : "")), false);
			if (forcedSync != null && forcedSync.openCount() > 0) {
				int open = forcedSync.openCount();
				source.sendSuccess(() -> Component.literal("/mirror-sync: " + open + " records still on their way").withStyle(ChatFormatting.GRAY), false);
			}
			int waiting = inbox.size();
			source.sendSuccess(() -> Component.literal("Waiting in inbox: " + waiting
				+ (applier.waitingForUnload() > 0 ? " (" + applier.waitingForUnload() + " wait until no player sees them)" : "")), false);
			if (waiting > 0) {
				for (Map.Entry<String, Integer> e : inbox.countByDimension().entrySet()) {
					source.sendSuccess(() -> Component.literal("  " + e.getKey() + ": " + e.getValue()).withStyle(ChatFormatting.GRAY), false);
				}
			}
		}
		return 1;
	}

	private static int setPaused(CommandContext<CommandSourceStack> ctx, boolean paused) {
		if (applier == null) {
			ctx.getSource().sendFailure(Component.literal("MirrorForge is not running (" + setupProblem + ")"));
			return 0;
		}
		applier.setPaused(paused);
		ctx.getSource().sendSuccess(() -> Component.literal(paused
			? "Applying paused. Chunks from survival are still received and stored."
			: "Applying resumed."), true);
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
