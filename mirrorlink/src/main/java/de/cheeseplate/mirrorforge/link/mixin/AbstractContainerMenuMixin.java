package de.cheeseplate.mirrorforge.link.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import de.cheeseplate.mirrorforge.link.MaterialTracker;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Mixin;

/** Notices what a player puts into or takes out of a container marked for a material list. */
@Mixin(AbstractContainerMenu.class)
public abstract class AbstractContainerMenuMixin {
	@WrapMethod(method = "clicked")
	private void mirrorlink$trackMarkedChest(int slot, int button, ContainerInput input, Player player, Operation<Void> original) {
		AbstractContainerMenu self = (AbstractContainerMenu) (Object) this;
		MaterialTracker tracker = player instanceof ServerPlayer ? MaterialTracker.get() : null;
		Map<String, Integer> before = tracker == null ? null : tracker.beforeClick(self, (ServerPlayer) player);
		original.call(slot, button, input, player);
		if (before != null) {
			tracker.afterClick(self, (ServerPlayer) player, before);
		}
	}
}
