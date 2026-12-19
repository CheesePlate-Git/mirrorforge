package de.cheeseplate.mirrormatica.mixin;

import de.cheeseplate.mirrormatica.gui.MenuButtons;
import fi.dy.masa.litematica.gui.GuiMainMenu;
import fi.dy.masa.malilib.gui.GuiBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Project library and Shared placements in Litematica's main menu, like Syncmatica had. Where
 * they go is decided on the first frame (see {@link MenuButtons}), so they avoid other mods' buttons.
 */
@Mixin(value = GuiMainMenu.class, remap = false)
public abstract class LitematicaMainMenuMixin {
	@Shadow
	private int getButtonWidth() {
		throw new AssertionError();
	}

	@Inject(method = "initGui", at = @At("TAIL"))
	private void mirrormatica$addButtons(CallbackInfo ci) {
		MenuButtons.add((GuiBase) (Object) this, getButtonWidth());
	}
}
