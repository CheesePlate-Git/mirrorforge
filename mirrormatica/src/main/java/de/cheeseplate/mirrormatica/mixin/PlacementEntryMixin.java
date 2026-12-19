package de.cheeseplate.mirrormatica.mixin;

import de.cheeseplate.mirrormatica.Mirrormatica;
import de.cheeseplate.mirrormatica.SharedSync;
import fi.dy.masa.litematica.gui.widgets.WidgetListSchematicPlacements;
import fi.dy.masa.litematica.gui.widgets.WidgetSchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.gui.widgets.WidgetListEntryBase;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A Share / Unshare button on every entry of Litematica's placement list, as Syncmatica had. */
@Mixin(value = WidgetSchematicPlacement.class, remap = false)
public abstract class PlacementEntryMixin extends WidgetListEntryBase<SchematicPlacement> {
	@Shadow @Final public SchematicPlacement placement;
	@Shadow public int buttonsStartX;

	protected PlacementEntryMixin() {
		super(0, 0, 0, 0, null, 0);
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void mirrormatica$addShareButton(int x, int y, int width, int height, boolean isOdd, SchematicPlacement placement, int listIndex,
											 WidgetListSchematicPlacements parent, CallbackInfo ci) {
		if (Mirrormatica.role() == null) {
			return;
		}
		String id = SharedSync.idOf(placement);
		String label = id == null ? "Share" : "Unshare";
		int w = 54;
		ButtonGeneric button = new ButtonGeneric(buttonsStartX - w - 2, y + 1, w, 20, label,
			id == null ? "Show this placement to everyone on the server" : "Stop sharing it with everyone");
		buttonsStartX -= w + 2;
		addButton(button, (b, mouseButton) -> {
			String current = SharedSync.idOf(placement);
			if (current == null) {
				SharedSync.share(placement);
			} else {
				SharedSync.requestRemove(current);
			}
			return true;
		});
	}
}
