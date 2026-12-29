package de.cheeseplate.mirrormatica.mixin;

import de.cheeseplate.mirrorforge.shared.model.MaterialView;
import de.cheeseplate.mirrormatica.SharedMaterials;
import de.cheeseplate.mirrormatica.gui.MaterialListShared;
import de.cheeseplate.mirrormatica.gui.PlayerShares;
import fi.dy.masa.litematica.gui.widgets.WidgetListMaterialList;
import fi.dy.masa.litematica.gui.widgets.WidgetMaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.gui.widgets.WidgetBase;
import fi.dy.masa.malilib.gui.widgets.WidgetListEntrySortable;
import fi.dy.masa.malilib.render.GuiContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Rows of a shared material list: a Collected column, a head per player and the tick.
 * Applied late, so that the buttons other mods add to a row (Tinkeroo's Search) are there already.
 */
@Mixin(value = WidgetMaterialListEntry.class, remap = false, priority = 1100)
public abstract class MaterialEntryMixin extends WidgetListEntrySortable<MaterialListEntry> {
	@Shadow @Final private MaterialListBase materialList;
	@Shadow @Final private WidgetListMaterialList listWidget;
	@Shadow @Final private MaterialListEntry entry;
	/** Left edge of the buttons. */
	@Unique private int mirrormatica$buttonsX;

	protected MaterialEntryMixin() {
		super(0, 0, 0, 0, null, 0);
	}

	@Shadow
	private String getFormattedCountString(int total, int maxStackSize) {
		throw new AssertionError();
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void mirrormatica$addTick(int x, int y, int width, int height, boolean isOdd, MaterialListBase materialList, MaterialListEntry entry,
									  int listIndex, WidgetListMaterialList listWidget, CallbackInfo ci) {
		mirrormatica$buttonsX = x + width;
		for (WidgetBase widget : subWidgets) {
			mirrormatica$buttonsX = Math.min(mirrormatica$buttonsX, widget.getX());
		}
		if (!(materialList instanceof MaterialListShared shared) || entry == null || !shared.view().handTicks) {
			return;
		}
		MaterialView.Item item = shared.item(entry);
		if (item == null) {
			return;
		}
		ButtonGeneric tick = new ButtonGeneric(0, y + 1, 20, 20, item.done ? GuiBase.TXT_GREEN + "✔" : "", "Done by hand");
		mirrormatica$buttonsX -= tick.getWidth() + 2;
		tick.setX(mirrormatica$buttonsX);
		tick.setEnabled(SharedMaterials.canChange());
		addButton(tick, (button, mouseButton) -> {
			SharedMaterials.setDone(shared.placementId(), MaterialListShared.idOf(entry), !item.done);
			return true;
		});
	}

	@Inject(method = "render", at = @At("TAIL"))
	private void mirrormatica$drawCollected(GuiContext ctx, boolean selected, CallbackInfo ci) {
		if (!(materialList instanceof MaterialListShared shared) || shared.view() == null) {
			return;
		}
		int column = getColumnPosX(4);
		String header = GuiBase.TXT_BOLD + "Collected" + GuiBase.TXT_RST;
		if (entry == null) {
			if (!listWidget.getSearchBarWidget().isSearchOpen()) {
				drawString(ctx, column, y + 7, -1, header);
			}
			return;
		}
		MaterialView view = shared.view();
		MaterialView.Item item = shared.item(entry);
		if (item == null) {
			return;
		}
		int collected = item.stored + item.carried;
		boolean enough = view.have(item) >= item.total;
		drawString(ctx, column, y + 7, enough ? 0xFF55FF55 : collected > 0 ? 0xFFFFAA00 : 0xFFAAAAAA, Integer.toString(collected));
		Map<String, Integer> shares = new HashMap<>();
		String id = MaterialListShared.idOf(entry);
		view.players.forEach((uuid, items) -> shares.put(uuid, items.getOrDefault(id, 0)));
		PlayerShares.draw(ctx, shares, column + getStringWidth(header) + 12, y + 6, mirrormatica$buttonsX - 4);
	}

	@Inject(method = "renderHoveredBlockInfo", at = @At("HEAD"), cancellable = true)
	private void mirrormatica$sharedTooltip(GuiContext ctx, boolean selected, CallbackInfo ci) {
		if (!(materialList instanceof MaterialListShared shared) || shared.item(entry) == null) {
			return;
		}
		ci.cancel();
		if (ctx.mouseX() >= mirrormatica$buttonsX) {
			return;
		}
		MaterialView.Item item = shared.item(entry);
		int stack = entry.getStack().getMaxStackSize();
		ctx.drawHoverText(ctx.mouseX(), ctx.mouseY(), List.of(
			GuiBase.TXT_BOLD + entry.getStack().getHoverName().getString(),
			"Needed: " + getFormattedCountString(item.total, stack),
			"Built: " + getFormattedCountString(item.built(), stack),
			"In project chests: " + getFormattedCountString(item.stored, stack),
			"Carried by players: " + getFormattedCountString(item.carried, stack),
			"Still to collect: " + getFormattedCountString(item.total - shared.view().have(item), stack)));
	}
}
