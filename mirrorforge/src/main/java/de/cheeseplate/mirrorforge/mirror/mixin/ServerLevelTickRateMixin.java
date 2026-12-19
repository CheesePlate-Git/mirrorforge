package de.cheeseplate.mirrorforge.mirror.mixin;

import de.cheeseplate.mirrorforge.mirror.LevelTicks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.TickRateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A world with its own tick rate ({@link LevelTicks}) answers with its own manager. */
@Mixin(ServerLevel.class)
public abstract class ServerLevelTickRateMixin {
	@Inject(method = "tickRateManager", at = @At("HEAD"), cancellable = true)
	private void mirrorforge$ownTickRate(CallbackInfoReturnable<TickRateManager> cir) {
		TickRateManager own = LevelTicks.managerFor((ServerLevel) (Object) this);
		if (own != null) {
			cir.setReturnValue(own);
		}
	}
}
