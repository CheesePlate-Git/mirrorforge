package de.cheeseplate.mirrormatica.mixin;

import de.cheeseplate.mirrormatica.SharedMaterials;
import de.cheeseplate.mirrormatica.gui.MaterialListShared;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Litematica's own ways to a placement's material list lead to the shared one if there is one. */
@Mixin(value = SchematicPlacement.class, remap = false)
public abstract class PlacementMaterialsMixin {
	@Inject(method = "getMaterialList", at = @At("HEAD"), cancellable = true)
	private void mirrormatica$sharedList(CallbackInfoReturnable<MaterialListBase> cir) {
		MaterialListShared shared = SharedMaterials.listFor((SchematicPlacement) (Object) this);
		if (shared != null) {
			cir.setReturnValue(shared);
		}
	}
}
