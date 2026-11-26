package de.cheeseplate.mirrormatica.mixin;

import de.cheeseplate.mirrormatica.AutoPlacer;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Moves MirrorForge schematics loaded through Litematica's menu to their stored position. */
@Mixin(value = SchematicPlacementManager.class, remap = false)
public abstract class PlacementManagerMixin {
	@Inject(method = "addSchematicPlacement", at = @At("TAIL"))
	private void mirrormatica$afterAdd(SchematicPlacement placement, boolean printMessages, CallbackInfo ci) {
		AutoPlacer.onPlacementAdded(placement);
	}
}
