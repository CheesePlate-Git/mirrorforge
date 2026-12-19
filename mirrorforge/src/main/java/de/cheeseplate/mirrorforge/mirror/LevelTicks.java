package de.cheeseplate.mirrorforge.mirror;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.level.Level;

/**
 * Tick rate per world ({@code /mirror tick}). The server loop keeps running at the server's rate;
 * a world with its own rate is ticked 0, 1 or more times per server tick, by a carry like a
 * fixed-step clock. On a server tick it skips, the world still gets a "frozen" tick (like vanilla
 * {@code /tick freeze}): chunks load and are sent, players move, but time, entities, block entities,
 * scheduled ticks, random ticks and mob spawning stand still. For this each such world answers
 * {@link Level#tickRateManager()} with its own manager instead of the server's.
 *
 * <p>Not saved: after a restart every world runs at the server's rate again, as with vanilla
 * {@code /tick}. Used only on the server thread.
 */
public final class LevelTicks {
	public static final float MIN_RATE = 1;
	public static final float MAX_RATE = 200;
	/** Upper bound of ticks of one world per server tick, so a fast world can't stall the server. */
	private static final int MAX_TICKS_PER_SERVER_TICK = 10;

	private static final class State {
		final TickRateManager manager = new TickRateManager();
		float rate;
		boolean frozen;
		int steps;
		/** Fraction of a tick owed to this world. */
		double carry;
	}

	private static final Map<ResourceKey<Level>, State> STATES = new HashMap<>();

	private LevelTicks() {
	}

	/** For the mixin: the world's own tick rate manager, or null if it follows the server. */
	public static TickRateManager managerFor(ServerLevel level) {
		State state = STATES.get(level.dimension());
		return state == null ? null : state.manager;
	}

	/** For the mixin: ticks one world for one server tick. {@code tick} is the vanilla world tick. */
	public static void tick(ServerLevel level, BooleanSupplier hasTimeLeft, Consumer<BooleanSupplier> tick) {
		State state = STATES.get(level.dimension());
		if (state == null) {
			tick.accept(hasTimeLeft);
			return;
		}
		TickRateManager server = level.getServer().tickRateManager();
		int ticks;
		if (!server.runsNormally()) {
			ticks = 0; // the whole server is frozen (vanilla /tick freeze)
		} else if (state.frozen) {
			ticks = state.steps > 0 ? 1 : 0;
			state.steps -= ticks;
		} else {
			state.carry += state.rate / server.tickrate();
			ticks = Math.min((int) state.carry, MAX_TICKS_PER_SERVER_TICK);
			state.carry = Math.min(state.carry - ticks, 1);
		}
		state.manager.setFrozen(ticks == 0);
		state.manager.tick(); // runsNormally() is now ticks > 0
		tick.accept(hasTimeLeft);
		for (int i = 1; i < ticks; i++) {
			tick.accept(hasTimeLeft);
		}
	}

	// ------------------------------------------------------------------ commands

	/** {@code /mirror tick ...}; added to the {@code /mirror} command, which is for admins. */
	public static LiteralArgumentBuilder<CommandSourceStack> command() {
		return Commands.literal("tick")
			.executes(LevelTicks::list)
			.then(Commands.argument("dimension", DimensionArgument.dimension())
				.executes(ctx -> query(ctx.getSource(), DimensionArgument.getDimension(ctx, "dimension")))
				.then(Commands.literal("rate")
					.then(Commands.argument("rate", FloatArgumentType.floatArg(MIN_RATE, MAX_RATE))
						.executes(ctx -> setRate(ctx, FloatArgumentType.getFloat(ctx, "rate")))))
				.then(Commands.literal("freeze").executes(ctx -> setFrozen(ctx, true)))
				.then(Commands.literal("unfreeze").executes(ctx -> setFrozen(ctx, false)))
				.then(Commands.literal("step")
					.executes(ctx -> step(ctx, 1))
					.then(Commands.argument("ticks", IntegerArgumentType.integer(1, 72000))
						.executes(ctx -> step(ctx, IntegerArgumentType.getInteger(ctx, "ticks")))))
				.then(Commands.literal("reset").executes(LevelTicks::reset)));
	}

	private static State stateFor(ServerLevel level) {
		return STATES.computeIfAbsent(level.dimension(), key -> {
			State s = new State();
			s.rate = level.getServer().tickRateManager().tickrate();
			return s;
		});
	}

	private static String name(ServerLevel level) {
		return level.dimension().location().toString();
	}

	private static int list(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		float serverRate = source.getServer().tickRateManager().tickrate();
		if (STATES.isEmpty()) {
			source.sendSuccess(() -> Component.literal("All worlds run at the server's rate (" + serverRate + " ticks per second)."), false);
			return 0;
		}
		source.sendSuccess(() -> Component.literal("Server rate: " + serverRate + " ticks per second. Worlds with their own rate:"), false);
		for (ServerLevel level : source.getServer().getAllLevels()) {
			if (STATES.containsKey(level.dimension())) {
				query(source, level);
			}
		}
		return STATES.size();
	}

	private static int query(CommandSourceStack source, ServerLevel level) {
		State state = STATES.get(level.dimension());
		if (state == null) {
			source.sendSuccess(() -> Component.literal(name(level) + ": follows the server ("
				+ source.getServer().tickRateManager().tickrate() + " ticks per second)"), false);
			return 1;
		}
		String text = name(level) + ": " + state.rate + " ticks per second"
			+ (state.frozen ? ", frozen" + (state.steps > 0 ? " (" + state.steps + " steps left)" : "") : "");
		source.sendSuccess(() -> Component.literal(text), false);
		return 1;
	}

	private static int setRate(CommandContext<CommandSourceStack> ctx, float rate) throws CommandSyntaxException {
		ServerLevel level = DimensionArgument.getDimension(ctx, "dimension");
		State state = stateFor(level);
		state.rate = rate;
		state.carry = 0;
		ctx.getSource().sendSuccess(() -> Component.literal(name(level) + " now runs at " + rate + " ticks per second"
			+ (state.frozen ? " (still frozen)" : "") + ".").withStyle(ChatFormatting.GREEN), true);
		return 1;
	}

	private static int setFrozen(CommandContext<CommandSourceStack> ctx, boolean frozen) throws CommandSyntaxException {
		ServerLevel level = DimensionArgument.getDimension(ctx, "dimension");
		State state = stateFor(level);
		state.frozen = frozen;
		state.steps = 0;
		state.carry = 0;
		ctx.getSource().sendSuccess(() -> Component.literal(name(level) + (frozen ? " is frozen." : " runs again at " + state.rate + " ticks per second."))
			.withStyle(ChatFormatting.GREEN), true);
		return 1;
	}

	private static int step(CommandContext<CommandSourceStack> ctx, int ticks) throws CommandSyntaxException {
		ServerLevel level = DimensionArgument.getDimension(ctx, "dimension");
		State state = STATES.get(level.dimension());
		if (state == null || !state.frozen) {
			ctx.getSource().sendFailure(Component.literal(name(level) + " is not frozen. Freeze it first with /mirror tick " + name(level) + " freeze."));
			return 0;
		}
		state.steps += ticks;
		ctx.getSource().sendSuccess(() -> Component.literal("Stepping " + name(level) + " by " + ticks + " ticks.").withStyle(ChatFormatting.GREEN), true);
		return 1;
	}

	private static int reset(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerLevel level = DimensionArgument.getDimension(ctx, "dimension");
		STATES.remove(level.dimension());
		ctx.getSource().sendSuccess(() -> Component.literal(name(level) + " follows the server's tick rate again.").withStyle(ChatFormatting.GREEN), true);
		return 1;
	}
}
