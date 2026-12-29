package de.cheeseplate.mirrormatica;

import de.cheeseplate.mirrorforge.shared.net.Payloads;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;

/** The button at open chests and barrels that marks them as storage of a synced material list. */
final class ChestButton {
	private static final int WIDTH = 110;
	private static Button button;
	private static int containerId;
	private static String marked = "";

	private ChestButton() {
	}

	static void register() {
		ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
			if (!(screen instanceof ContainerScreen chest) || !SharedMaterials.canChange() || SharedMaterials.views().isEmpty()) {
				return;
			}
			// Like vanilla: 176 wide, 114 + 18 per row high, centered.
			int left = (width - 176) / 2;
			int top = (height - 114 - chest.getMenu().getRowCount() * 18) / 2;
			boolean above = top >= 22;
			containerId = chest.getMenu().containerId;
			button = Button.builder(Component.empty(), b -> SharedMaterials.markChest(next()))
				.bounds(above ? left : Math.max(2, left - WIDTH - 4), above ? top - 20 : top, WIDTH, 18)
				.tooltip(Tooltip.create(Component.literal("What is in here counts for this project's material list. Click for the next project.")))
				.build();
			button.setVisible(false); // until the server says that this container can be marked
			Screens.getWidgets(screen).add(button);
			SharedMaterials.askChest();
		});
	}

	static void onMark(Payloads.ChestMark mark) {
		if (button == null || mark.containerId() != containerId || !(Minecraft.getInstance().gui.screen() instanceof ContainerScreen)) {
			return;
		}
		marked = mark.placementId();
		String name = marked.isEmpty() ? "none" : SharedSync.nameOf(marked);
		button.setMessage(Component.literal(Minecraft.getInstance().font.plainSubstrByWidth("Project: " + name, WIDTH - 8)));
		button.setVisible(true);
	}

	/** none -> first list -> ... -> last list -> none */
	private static String next() {
		List<String> ids = new ArrayList<>(SharedMaterials.views().keySet());
		int index = ids.indexOf(marked) + 1;
		return index < ids.size() ? ids.get(index) : "";
	}
}
