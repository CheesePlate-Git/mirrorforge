package de.hauke.mirrorforge.mirror;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import de.hauke.mirrorforge.core.Crypto;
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
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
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

	@Override
	public void onInitializeServer() {
		ServerLifecycleEvents.SERVER_STARTED.register(MirrorForge::onStarted);
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			if (timer != null) {
				timer.shutdownNow();
			}
			if (linkServer != null) {
				linkServer.stop();
			}
		});
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> registerCommands(dispatcher));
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
		applier = new ChunkApplier(inbox);
		applier.setPaused(!config.applyChanges);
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
		try {
			newServer.start();
		} catch (IOException e) {
			setupProblem = "could not listen on port " + config.listenPort + ": " + e.getMessage();
			LOGGER.error("MirrorForge {}. Is the port opened for this server in the panel?", setupProblem);
			return;
		}
		linkServer = newServer;
		setupProblem = null;
		LOGGER.info("MirrorForge is waiting for MirrorLink on port {}", config.listenPort);
		LOGGER.info("Internal addresses of this server: {}. If both servers run on the same machine, use one of these as host in mirrorlink.json.", internalAddresses());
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
			.requires(source -> source.hasPermission(3))
			.then(Commands.literal("status").executes(MirrorForge::status))
			.then(Commands.literal("pause").executes(ctx -> setPaused(ctx, true)))
			.then(Commands.literal("resume").executes(ctx -> setPaused(ctx, false))));
	}

	private static int status(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		if (linkServer == null) {
			source.sendSuccess(() -> Component.literal("MirrorForge: not listening (" + setupProblem + ")").withStyle(ChatFormatting.YELLOW), false);
		} else {
			String peer = linkServer.connectedPeer();
			if (peer != null) {
				source.sendSuccess(() -> Component.literal("Survival connected from " + peer + " for " + formatAge(linkServer.connectedSince())).withStyle(ChatFormatting.GREEN), false);
			} else {
				source.sendSuccess(() -> Component.literal("Listening on port " + linkServer.port() + ", survival not connected").withStyle(ChatFormatting.YELLOW), false);
				String internal = internalAddresses();
				source.sendSuccess(() -> Component.literal("Internal addresses: " + internal).withStyle(ChatFormatting.GRAY), false);
				if (!linkServer.lastRefusal().isEmpty()) {
					source.sendSuccess(() -> Component.literal("Last refused: " + linkServer.lastRefusal()).withStyle(ChatFormatting.GRAY), false);
				}
			}
			long lastReceived = linkServer.lastReceivedAt();
			source.sendSuccess(() -> Component.literal("Received since start: " + linkServer.receivedTotal()
				+ (lastReceived > 0 ? ", last " + formatAge(lastReceived) + " ago" : "")), false);
		}
		if (applier != null) {
			long lastApplied = applier.lastAppliedAt();
			source.sendSuccess(() -> Component.literal("Applied since start: " + applier.appliedTotal()
				+ (lastApplied > 0 ? ", last " + formatAge(lastApplied) + " ago" : "")
				+ (applier.isPaused() ? " (applying paused)" : "")), false);
			int waiting = inbox.size();
			source.sendSuccess(() -> Component.literal("Waiting in inbox: " + waiting
				+ (applier.waitingForUnload() > 0 ? " (" + applier.waitingForUnload() + " wait until players leave the area)" : "")), false);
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
