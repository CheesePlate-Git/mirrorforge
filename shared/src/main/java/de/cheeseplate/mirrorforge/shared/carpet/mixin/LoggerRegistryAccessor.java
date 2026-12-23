package de.cheeseplate.mirrorforge.shared.carpet.mixin;

import carpet.logging.LoggerRegistry;
import java.util.Set;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Names of players who joined since the start; the others get defaultLoggers when they join. */
@Mixin(value = LoggerRegistry.class, remap = false)
public interface LoggerRegistryAccessor {
	@Accessor("seenPlayers")
	static Set<String> mirrorforge$seenPlayers() {
		throw new AssertionError();
	}
}
