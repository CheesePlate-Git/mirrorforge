package de.cheeseplate.mirrorforge.shared.carpet.mixin;

import carpet.api.settings.CarpetRule;
import carpet.api.settings.SettingsManager;
import net.minecraft.commands.CommandSourceStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** What /carpet setDefault and removeDefault run; both return 1 when it worked. */
@Mixin(value = SettingsManager.class, remap = false)
public interface SettingsManagerInvoker {
	@Invoker("setDefault")
	int mirrorforge$setDefault(CommandSourceStack source, CarpetRule<?> rule, String value);

	@Invoker("removeDefault")
	int mirrorforge$removeDefault(CommandSourceStack source, CarpetRule<?> rule);
}
