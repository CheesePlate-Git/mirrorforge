package de.hauke.mirrormatica.mixin;

import de.hauke.mirrormatica.Mirrormatica;
import de.hauke.mirrormatica.gui.SharedPlacementsScreen;
import fi.dy.masa.litematica.gui.GuiMainMenu;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A third column in Litematica's main menu, next to its own two, like Syncmatica had: the
 * project library and the shared placements.
 */
@Mixin(value = GuiMainMenu.class, remap = false)
public abstract class LitematicaMainMenuMixin {
	@Shadow
	private int getButtonWidth() {
		throw new AssertionError();
	}

	@Inject(method = "initGui", at = @At("TAIL"))
	private void mirrormatica$addButtons(CallbackInfo ci) {
		GuiBase gui = (GuiBase) (Object) this;
		int w = getButtonWidth();
		int x = 12 + 2 * (w + 20);
		gui.addButton(new ButtonGeneric(x, 30, w, 20, "Project library", "Projects from the creative server: show, save, download"),
			(b, mouseButton) -> Mirrormatica.openLibrary());
		gui.addButton(new ButtonGeneric(x, 52, w, 20, "Shared placements", "Placements everyone on this server sees"),
			(b, mouseButton) -> {
				SharedPlacementsScreen screen = new SharedPlacementsScreen();
				screen.parent = Minecraft.getInstance().screen;
				Minecraft.getInstance().setScreen(screen);
			});
	}
}
