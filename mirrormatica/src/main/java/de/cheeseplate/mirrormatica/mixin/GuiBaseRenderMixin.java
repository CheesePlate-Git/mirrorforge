package de.cheeseplate.mirrormatica.mixin;

import de.cheeseplate.mirrormatica.gui.MenuButtons;
import fi.dy.masa.malilib.gui.GuiBase;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Places Mirrormatica's menu buttons on the first frame, after every mod has added its own. */
@Mixin(value = GuiBase.class, remap = false)
public abstract class GuiBaseRenderMixin {
	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void mirrormatica$layout(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
		MenuButtons.layout((GuiBase) (Object) this);
	}
}
