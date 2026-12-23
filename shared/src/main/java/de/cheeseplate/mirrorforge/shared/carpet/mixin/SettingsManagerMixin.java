package de.cheeseplate.mirrorforge.shared.carpet.mixin;

import carpet.api.settings.CarpetRule;
import carpet.api.settings.SettingsManager;
import de.cheeseplate.mirrorforge.shared.carpet.CarpetBridge;
import net.minecraft.commands.CommandSourceStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Notices /carpet setDefault and removeDefault after the .conf file was written. */
@Mixin(value = SettingsManager.class, remap = false)
public abstract class SettingsManagerMixin {
	@Inject(method = "setDefault", at = @At("RETURN"))
	private void mirrorforge$defaultSet(CommandSourceStack source, CarpetRule<?> rule, String value, CallbackInfoReturnable<Integer> cir) {
		if (cir.getReturnValueI() == 1) {
			CarpetBridge.ruleChanged(rule);
		}
	}

	@Inject(method = "removeDefault", at = @At("RETURN"))
	private void mirrorforge$defaultRemoved(CommandSourceStack source, CarpetRule<?> rule, CallbackInfoReturnable<Integer> cir) {
		if (cir.getReturnValueI() == 1) {
			CarpetBridge.ruleChanged(rule);
		}
	}
}
