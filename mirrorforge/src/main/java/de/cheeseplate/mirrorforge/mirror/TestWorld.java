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
 * The test world: an extra dimension of the mirror (one layer of glass at y = 0, shipped as a
 * datapack in the mod's resources) that the sync never touches. {@code /testworld} takes a player
 * there and {@code /testworld leave} back to where they came from; that spot is kept per player in
 * {@code world/mirrorforge/testworld-returns.json}.
 */
public final class TestWorld {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	public static final String ID = "mirrorforge:testworld";
	public static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(ID));

	/** Where a player went to the test world from. */
	private record Spot(String dimension, double x, double y, double z, float yaw, float pitch) {
	}

	private final Path file;
	private final Map<String, Spot> returns = new HashMap<>();

	public TestWorld(Path file) {
		this.file = file;
	}

	/** True for the test world's dimension id: nothing from survival belongs there. */
	public static boolean is(String dimension) {
		return ID.equals(dimension);
	}

	public void load() {
		if (!Files.exists(file)) {
			return;
		}
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			Map<String, Spot> loaded = GSON.fromJson(reader, new TypeToken<Map<String, Spot>>() {
			}.getType());
			if (loaded != null) {
				returns.putAll(loaded);
			}
		} catch (IOException | RuntimeException e) {
			LOGGER.error("Could not read {}", file, e);
		}
	}

	private void save() {
		try {
			Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
				GSON.toJson(returns, writer);
			}
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			LOGGER.error("Could not save {}", file, e);
		}
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher, java.util.function.Supplier<TestWorld> testWorld) {
		// Everyone on the mirror may use it: it is a sandbox and survival never sees it.
		dispatcher.register(Commands.literal("testworld")
			.executes(ctx -> testWorld.get() == null ? notReady(ctx) : testWorld.get().enter(ctx))
			.then(Commands.literal("leave").executes(ctx -> testWorld.get() == null ? notReady(ctx) : testWorld.get().leave(ctx))));
	}

	private static int notReady(CommandContext<CommandSourceStack> ctx) {
		ctx.getSource().sendFailure(Component.literal("The mirror is still starting."));
		return 0;
	}

	private int enter(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		MinecraftServer server = ctx.getSource().getServer();
		ServerLevel target = server.getLevel(KEY);
		if (target == null) {
			ctx.getSource().sendFailure(Component.literal("The test world is missing. Is the MirrorForge datapack disabled?"));
			return 0;
		}
		if (player.level() == target) {
			ctx.getSource().sendFailure(Component.literal("You are already in the test world. Use /testworld leave to go back."));
			return 0;
		}
		returns.put(player.getStringUUID(), new Spot(player.level().dimension().location().toString(),
			player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()));
		save();
		player.teleportTo(target, 0.5, 1, 0.5, Set.of(), player.getYRot(), player.getXRot(), true);
		ctx.getSource().sendSuccess(() -> Component.literal("Welcome to the test world. Nothing here is synced with survival. "
			+ "Use /testworld leave to go back.").withStyle(ChatFormatting.GREEN), false);
		return 1;
	}

	private int leave(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		MinecraftServer server = ctx.getSource().getServer();
		if (!player.level().dimension().equals(KEY)) {
			ctx.getSource().sendFailure(Component.literal("You are not in the test world. Use /testworld to go there."));
			return 0;
		}
		Spot spot = returns.remove(player.getStringUUID());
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
		save();
		return 1;
	}
}
