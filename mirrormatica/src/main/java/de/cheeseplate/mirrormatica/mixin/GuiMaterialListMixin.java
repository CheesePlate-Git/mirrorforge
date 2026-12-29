package de.cheeseplate.mirrormatica.mixin;

import de.cheeseplate.mirrorforge.shared.model.MaterialView;
import de.cheeseplate.mirrormatica.SharedMaterials;
import de.cheeseplate.mirrormatica.gui.MaterialFooter;
import de.cheeseplate.mirrormatica.gui.MaterialListShared;
import de.cheeseplate.mirrormatica.gui.SharedListScreen;
import fi.dy.masa.litematica.gui.GuiMaterialList;
import fi.dy.masa.litematica.gui.widgets.WidgetListMaterialList;
import fi.dy.masa.litematica.gui.widgets.WidgetMaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.malilib.gui.GuiListBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.gui.widgets.WidgetBase;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sync and "Done by hand" buttons in Litematica's material list screen, and the shared bottom line. */
@Mixin(value = GuiMaterialList.class, remap = false)
public abstract class GuiMaterialListMixin extends GuiListBase<MaterialListEntry, WidgetMaterialListEntry, WidgetListMaterialList>
	implements SharedListScreen {
	@Shadow @Final private MaterialListBase materialList;
	/** "Sync: ON" was clicked once; the second click turns it off for everyone. */
	@Unique private boolean mirrormatica$armed;

	protected GuiMaterialListMixin() {
		super(0, 0);
	}

	@Inject(method = "createCounts", at = @At("HEAD"), cancellable = true)
	private void mirrormatica$addSharedParts(CallbackInfo ci) {
		String id = SharedMaterials.sharedId(materialList);
		if (id == null) {
			return;
		}
		MaterialView view = SharedMaterials.view(id);
		int bottom = getScreenHeight() - 36;
		// In a narrow window Litematica wraps its buttons to a second row below: move up a bit.
		int y = widgets.stream().anyMatch(widget -> widget.getY() > bottom) ? bottom - 8 : bottom;
		if (y != bottom) {
			getListWidget().setSize(getBrowserWidth(), getBrowserHeight() - 8);
			getListWidget().initGui();
		}
		int right = getScreenWidth() - 10;
		for (WidgetBase widget : widgets) {
			if (widget.getY() == bottom) {
				widget.setY(y);
				right = Math.min(right, widget.getX() - 2);
			}
		}
		if (SharedMaterials.canChange()) {
			String label = view == null ? "Sync: OFF" : mirrormatica$armed ? "Stop for everyone?" : "Sync: ON";
			ButtonGeneric sync = new ButtonGeneric(0, y, -1, 20, label, view == null
				? "Share this list with everyone: what is collected, and how much by whom"
				: "Turning it off deletes the shared list and all amounts");
			right -= sync.getWidth();
			sync.setX(right);
			right -= 2;
			addButton(sync, (button, mouseButton) -> {
				if (view == null) {
					SharedMaterials.setSync(id, true);
				} else if (mirrormatica$armed) {
					mirrormatica$armed = false;
					SharedMaterials.setSync(id, false);
				} else {
					mirrormatica$armed = true;
					initGui();
				}
				return true;
			});
			if (view != null) {
				ButtonGeneric hand = new ButtonGeneric(0, y, -1, 20, "Done by hand: " + (view.handTicks ? "ON" : "OFF"),
					"Items can be ticked off: they count as complete, move to the bottom and leave the info HUD");
				right -= hand.getWidth();
				hand.setX(right);
				right -= 2;
				addButton(hand, (button, mouseButton) -> {
					SharedMaterials.setHandTicks(id, !view.handTicks);
					return true;
				});
			}
		}
		if (materialList instanceof MaterialListShared shared) {
			addWidget(new MaterialFooter(12, y, right - 16, shared));
			ci.cancel();
		}
	}

	@Override
	public void mirrormatica$refresh(boolean buttons) {
		WidgetMaterialListEntry.setMaxNameLength(materialList.getMaterialsAll(), materialList.getMultiplier());
		if (buttons) {
			mirrormatica$armed = false;
			initGui();
		} else {
			getListWidget().refreshEntries();
		}
	}

	/** The title of a shared list shows its age and whether a count is running. */
	@Override
	public String getTitleString() {
		return materialList instanceof MaterialListShared ? materialList.getTitle() : super.getTitleString();
	}
}
