package de.cheeseplate.mirrormatica.mixin;

import fi.dy.masa.litematica.render.schematic.ChunkRendererSchematicVbo;
import fi.dy.masa.litematica.util.OverlayType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Delta exports mark unchanged blocks as structure voids ("leave as it is"). Litematica would
 * flag every such block as wrong; with this mixin it shows no overlay there.
 */
@Mixin(value = ChunkRendererSchematicVbo.class, remap = false)
public abstract class OverlayTypeMixin {
	@Inject(method = "getOverlayType", at = @At("HEAD"), cancellable = true)
	private void mirrormatica$ignoreStructureVoid(BlockState stateSchematic, BlockState stateClient, CallbackInfoReturnable<OverlayType> cir) {
		if (stateSchematic.is(Blocks.STRUCTURE_VOID)) {
			cir.setReturnValue(OverlayType.NONE);
		}
	}
}
