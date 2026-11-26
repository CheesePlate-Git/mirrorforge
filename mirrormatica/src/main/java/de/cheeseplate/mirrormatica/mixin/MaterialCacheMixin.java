package de.cheeseplate.mirrormatica.mixin;

import fi.dy.masa.litematica.materials.MaterialCache;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Structure voids in delta exports are "leave as it is", so they never appear in material lists.
 * Litematica has two methods with this name, so the target has a descriptor; Loom turns its
 * Minecraft class names into intermediary names for the released jar.
 */
@Mixin(value = MaterialCache.class, remap = false)
public abstract class MaterialCacheMixin {
	@Inject(method = "getRequiredBuildItemForState(Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/item/ItemStack;",
		at = @At("HEAD"), cancellable = true)
	private void mirrormatica$noStructureVoid(BlockState state, CallbackInfoReturnable<ItemStack> cir) {
		if (state.is(Blocks.STRUCTURE_VOID)) {
			cir.setReturnValue(ItemStack.EMPTY);
		}
	}
}
