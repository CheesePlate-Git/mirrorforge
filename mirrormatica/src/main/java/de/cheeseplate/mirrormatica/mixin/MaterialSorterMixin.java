package de.cheeseplate.mirrormatica.mixin;

import de.cheeseplate.mirrormatica.gui.MaterialListShared;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListSorter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Items ticked off by hand are at the bottom of a shared material list, however it is sorted.
 * Not done in the list widget's getComparator(), because Tinkeroo already replaces its result.
 */
@Mixin(value = MaterialListSorter.class, remap = false)
public abstract class MaterialSorterMixin {
	@Shadow @Final private MaterialListBase materialList;

	@Inject(method = "compare(Lfi/dy/masa/litematica/materials/MaterialListEntry;Lfi/dy/masa/litematica/materials/MaterialListEntry;)I",
		at = @At("HEAD"), cancellable = true)
	private void mirrormatica$tickedLast(MaterialListEntry a, MaterialListEntry b, CallbackInfoReturnable<Integer> cir) {
		if (materialList instanceof MaterialListShared shared && shared.isTicked(a) != shared.isTicked(b)) {
			cir.setReturnValue(shared.isTicked(a) ? 1 : -1);
		}
	}
}
