package de.cheeseplate.mirrorforge.mirror.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import de.cheeseplate.mirrorforge.mirror.LevelTicks;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Lets {@link LevelTicks} decide how often each world ticks per server tick. */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerTickMixin {
	@WrapOperation(method = "tickChildren", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;tick(Ljava/util/function/BooleanSupplier;)V"))
	private void mirrorforge$tickLevel(ServerLevel level, BooleanSupplier hasTimeLeft, Operation<Void> original) {
		LevelTicks.tick(level, hasTimeLeft, s -> original.call(level, s));
	}
}
