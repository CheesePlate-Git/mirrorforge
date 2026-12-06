package de.cheeseplate.mirrorforge.mirror;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The test world: an extra dimension of the mirror (one layer of white stained glass at y = 0,
 * shipped as a datapack in the mod's resources) that the sync never touches. {@code /testworld}
 * switches a player between it and the rest of the mirror. Both spots are kept per player: where
 * they came from in {@code world/mirrorforge/testworld-returns.json} and where they were in the
 * test world in {@code world/mirrorforge/testworld-spots.json}.
 */
public final class TestWorld {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	public static final String ID = "mirrorforge:testworld";
	public static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(ID));

	/** A player's position and rotation in a dimension. */
	private record Spot(String dimension, double x, double y, double z, float yaw, float pitch) {
		static Spot of(ServerPlayer player) {
			return new Spot(player.level().dimension().location().toString(),
				player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
		}
	}

	private final Path returnsFile;
	private final Path spotsFile;
	/** Where a player went to the test world from. */
	private final Map<String, Spot> returns = new HashMap<>();
	/** Where a player last was in the test world. */
	private final Map<String, Spot> spots = new HashMap<>();

	public TestWorld(Path dir) {
		this.returnsFile = dir.resolve("testworld-returns.json");
		this.spotsFile = dir.resolve("testworld-spots.json");
	}

	/** True for the test world's dimension id: nothing from survival belongs there. */
	public static boolean is(String dimension) {
		return ID.equals(dimension);
	}

	public void load() {
		load(returnsFile, returns);
		load(spotsFile, spots);
	}

	private static void load(Path file, Map<String, Spot> into) {
		if (!Files.exists(file)) {
			return;
		}
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			Map<String, Spot> loaded = GSON.fromJson(reader, new TypeToken<Map<String, Spot>>() {
			}.getType());
			if (loaded != null) {
				into.putAll(loaded);
			}
		} catch (IOException | RuntimeException e) {
			LOGGER.error("Could not read {}", file, e);
		}
	}

	private static void save(Path file, Map<String, Spot> map) {
		try {
			Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
				GSON.toJson(map, writer);
			}
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			LOGGER.error("Could not save {}", file, e);
		}
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher, java.util.function.Supplier<TestWorld> testWorld) {
		// Everyone on the mirror may use it: it is a sandbox and survival never sees it.
		dispatcher.register(Commands.literal("testworld")
			.executes(ctx -> testWorld.get() == null ? notReady(ctx) : testWorld.get().toggle(ctx)));
	}

	private static int notReady(CommandContext<CommandSourceStack> ctx) {
		ctx.getSource().sendFailure(Component.literal("The mirror is still starting."));
		return 0;
	}

	private int toggle(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		return player.level().dimension().equals(KEY) ? leave(ctx, player) : enter(ctx, player);
	}

	private int enter(CommandContext<CommandSourceStack> ctx, ServerPlayer player) {
		ServerLevel target = ctx.getSource().getServer().getLevel(KEY);
		if (target == null) {
			ctx.getSource().sendFailure(Component.literal("The test world is missing. Is the MirrorForge datapack disabled?"));
			return 0;
		}
		returns.put(player.getStringUUID(), Spot.of(player));
		save(returnsFile, returns);
		Spot spot = spots.get(player.getStringUUID());
		if (spot == null) {
			player.teleportTo(target, 0.5, 1, 0.5, Set.of(), player.getYRot(), player.getXRot(), true);
		} else {
			player.teleportTo(target, spot.x(), spot.y(), spot.z(), Set.of(), spot.yaw(), spot.pitch(), true);
		}
		ctx.getSource().sendSuccess(() -> Component.literal("Welcome to the test world. Nothing here is synced with survival. "
			+ "Use /testworld again to go back.").withStyle(ChatFormatting.GREEN), false);
		return 1;
	}

	private int leave(CommandContext<CommandSourceStack> ctx, ServerPlayer player) {
		MinecraftServer server = ctx.getSource().getServer();
		spots.put(player.getStringUUID(), Spot.of(player));
		save(spotsFile, spots);
		Spot spot = returns.remove(player.getStringUUID());
		save(returnsFile, returns);
		ServerLevel level = spot == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(spot.dimension())));
		if (level == null || TestWorld.is(spot.dimension())) {
			// No stored spot (or its dimension is gone): the world spawn.
			level = server.findRespawnDimension();
			LevelData.RespawnData spawn = level.getRespawnData();
			BlockPos pos = spawn.pos();
			player.teleportTo(level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, Set.of(), spawn.yaw(), spawn.pitch(), true);
			ctx.getSource().sendSuccess(() -> Component.literal("No return point was stored; sent you to the world spawn.").withStyle(ChatFormatting.YELLOW), false);
		} else {
			player.teleportTo(level, spot.x(), spot.y(), spot.z(), Set.of(), spot.yaw(), spot.pitch(), true);
			ctx.getSource().sendSuccess(() -> Component.literal("Back where you left off.").withStyle(ChatFormatting.GREEN), false);
		}
		return 1;
	}
}
