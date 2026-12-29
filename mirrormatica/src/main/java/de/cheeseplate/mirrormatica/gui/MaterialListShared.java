package de.cheeseplate.mirrormatica.gui;

import com.google.common.collect.ImmutableList;
import de.cheeseplate.mirrorforge.shared.model.MaterialView;
import de.cheeseplate.mirrorforge.shared.model.SharedPlacement;
import de.cheeseplate.mirrormatica.SharedMaterials;
import de.cheeseplate.mirrormatica.SharedSync;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** The shared material list of a placement, for Litematica's material list screen and info HUD. */
public final class MaterialListShared extends MaterialListBase {
	private final String placementId;
	private final String name;
	/** What the server sent last, null while the list is not synced. */
	private MaterialView view;

	public MaterialListShared(String placementId, String name) {
		this.placementId = placementId;
		this.name = name;
	}

	public String placementId() {
		return placementId;
	}

	public MaterialView view() {
		return view;
	}

	public MaterialView.Item item(MaterialListEntry entry) {
		return view == null ? null : view.items.get(idOf(entry));
	}

	public static String idOf(MaterialListEntry entry) {
		return BuiltInRegistries.ITEM.getKey(entry.getStack().getItem()).toString();
	}

	public void update(MaterialView view) {
		this.view = view;
		List<MaterialListEntry> entries = new ArrayList<>();
		if (view != null) {
			view.items.forEach((id, item) -> {
				Item type = BuiltInRegistries.ITEM.getValue(Identifier.tryParse(id));
				if (type != Items.AIR) {
					entries.add(new MaterialListEntry(new ItemStack(type), item.total, item.missing, item.mismatched, 0));
				}
			});
		}
		MaterialListUtils.updateAvailableCounts(entries, Minecraft.getInstance().player);
		materialListAll = ImmutableList.copyOf(entries);
		refreshPreFilteredList();
		recreateFilteredList();
		updateCounts();
	}

	public boolean isTicked(MaterialListEntry entry) {
		MaterialView.Item item = item(entry);
		return item != null && view.ticked(item);
	}

	/**
	 * This is what the info HUD shows, and the list with "Hide available" on: without items that
	 * are ticked off or that everyone together has collected. Ignored ones are out already.
	 */
	@Override
	public void recreateFilteredList() {
		super.recreateFilteredList();
		materialListFiltered.removeIf(entry -> {
			MaterialView.Item item = item(entry);
			return item != null && view.have(item) >= item.total;
		});
	}

	/** Litematica calls this when the list is opened or refreshed. */
	@Override
	public void reCreateMaterialList() {
		SharedMaterials.count(placementId);
	}

	@Override
	public String getName() {
		return name;
	}

	@Override
	public String getTitle() {
		String title = "Materials: " + name;
		if (view == null) {
			return title + " · not synced";
		}
		if (SharedMaterials.isCounting(placementId)) {
			return title + " · counting, needs the whole build loaded once";
		}
		SharedPlacement info = SharedSync.info(placementId);
		String why = SharedMaterials.whyNoCount(placementId);
		title += view.counted == 0 ? " · not counted yet"
			: info != null && !info.spot().equals(view.countedAt) ? " · moved since the last count"
			: " · counted " + ago(System.currentTimeMillis() - view.counted);
		return why == null ? title : title + " · " + why;
	}

	private static String ago(long ms) {
		long minutes = ms / 60_000;
		if (minutes < 1) {
			return "just now";
		}
		if (minutes < 60) {
			return minutes + " min ago";
		}
		return minutes < 48 * 60 ? minutes / 60 + " h ago" : minutes / (24 * 60) + " days ago";
	}
}
