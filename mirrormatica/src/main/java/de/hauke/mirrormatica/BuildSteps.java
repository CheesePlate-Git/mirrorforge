package de.hauke.mirrormatica;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Build steps: a MirrorForge export with parts has one region per part, named in build order
 * ("01 foundation", "02 redstone", ...). Showing one step enables only that region in Litematica,
 * so the overlay and the material list only cover what is built now.
 */
final class BuildSteps {
	private BuildSteps() {
	}

	/** {@code step} 0 shows all parts. Negative/positive deltas are handled by {@link #move}. */
	static void show(int step) {
		SchematicPlacement placement = target();
		if (placement == null) {
			return;
		}
		List<SubRegionPlacement> regions = sortedRegions(placement);
		if (regions.size() < 2) {
			actionBar(Component.literal(placement.getName() + " has no build steps.").withStyle(ChatFormatting.YELLOW));
			return;
		}
		if (step < 0 || step > regions.size()) {
			actionBar(Component.literal("There are only " + regions.size() + " build steps.").withStyle(ChatFormatting.YELLOW));
			return;
		}
		if (step == 0) {
			placement.setSubRegionsEnabledState(true, regions, NoopMessages.INSTANCE);
			actionBar(Component.literal("All " + regions.size() + " build steps shown").withStyle(ChatFormatting.AQUA));
		} else {
			placement.setSubRegionsEnabledState(false, regions, NoopMessages.INSTANCE);
			placement.setSubRegionsEnabledState(true, List.of(regions.get(step - 1)), NoopMessages.INSTANCE);
			actionBar(Component.literal("Step " + step + "/" + regions.size() + ": " + regions.get(step - 1).getName()).withStyle(ChatFormatting.AQUA));
		}
		DataManager.getSchematicPlacementManager().markChunksForRebuild(placement);
	}

	static void move(int delta) {
		SchematicPlacement placement = target();
		if (placement == null) {
			return;
		}
		List<SubRegionPlacement> regions = sortedRegions(placement);
		int current = currentStep(regions);
		int next = current + delta;
		if (next < 0) {
			next = regions.size();
		} else if (next > regions.size()) {
			next = 0;
		}
		show(next);
	}

	/** 0 if all regions are enabled, else the single enabled step. */
	private static int currentStep(List<SubRegionPlacement> regions) {
		int enabled = 0;
		int index = 0;
		for (int i = 0; i < regions.size(); i++) {
			if (regions.get(i).isEnabled()) {
				enabled++;
				index = i + 1;
			}
		}
		return enabled == 1 ? index : 0;
	}

	private static List<SubRegionPlacement> sortedRegions(SchematicPlacement placement) {
		List<SubRegionPlacement> regions = new ArrayList<>(placement.getAllSubRegionsPlacements());
		regions.sort(Comparator.comparing(SubRegionPlacement::getName));
		return regions;
	}

	private static SchematicPlacement target() {
		SchematicPlacement selected = DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();
		SchematicPlacement placement = selected != null ? selected : AutoPlacer.lastPlaced;
		if (placement == null) {
			actionBar(Component.literal("Select a placement in Litematica first.").withStyle(ChatFormatting.YELLOW));
		}
		return placement;
	}

	private static void actionBar(Component message) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) {
			mc.player.displayClientMessage(message, true);
		}
	}
}
