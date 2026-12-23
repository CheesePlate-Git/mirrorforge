package de.cheeseplate.mirrorforge.shared.carpet.mixin;

import carpet.logging.LoggerRegistry;
import de.cheeseplate.mirrorforge.shared.carpet.CarpetBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every /log command and defaultLoggers end up in these two methods. */
@Mixin(value = LoggerRegistry.class, remap = false)
public abstract class LoggerRegistryMixin {
	@Inject(method = "subscribePlayer", at = @At("TAIL"))
	private static void mirrorforge$subscribed(String player, String logger, String option, CallbackInfo ci) {
		CarpetBridge.subscriptionChanged(player, logger);
	}

	@Inject(method = "unsubscribePlayer", at = @At("TAIL"))
	private static void mirrorforge$unsubscribed(String player, String logger, CallbackInfo ci) {
		CarpetBridge.subscriptionChanged(player, logger);
	}
}
