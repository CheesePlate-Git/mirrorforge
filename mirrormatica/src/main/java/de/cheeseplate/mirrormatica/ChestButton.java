package de.cheeseplate.mirrormatica;

import de.cheeseplate.mirrorforge.shared.net.Payloads;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** The small button in the corner of open chests and barrels that marks them as storage of a synced material list. */
final class ChestButton extends AbstractWidget {
	private static final int SIZE = 9;
	private static ChestButton button;

	private final Screen screen;
	private final int containerId;
	private final int corner;
	private String marked = "";

	private ChestButton(Screen screen, int containerId, int corner, int y) {
		super(corner, y, SIZE, SIZE, Component.empty());
		this.screen = screen;
		this.containerId = containerId;
		this.corner = corner;
		setVisible(false); // until the server says that this container can be marked
	}

	static void register() {
		ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
			if (!(screen instanceof ContainerScreen chest) || !SharedMaterials.canChange() || SharedMaterials.views().isEmpty()) {
				return;
			}
			// Like vanilla: 176 wide, 114 + 18 per row high, centered.
			int left = (width - 176) / 2;
			int top = (height - 114 - chest.getMenu().getRowCount() * 18) / 2;
			button = new ChestButton(screen, chest.getMenu().containerId, left + 176 - SIZE - 4, top + 4);
			Screens.getWidgets(screen).add(button);
			SharedMaterials.askChest();
		});
	}

	static void onMark(Payloads.ChestMark mark) {
		if (button == null || mark.containerId() != button.containerId || Minecraft.getInstance().gui.screen() != button.screen) {
			return;
		}
		button.marked = mark.placementId();
		String name = button.marked.isEmpty() ? "none" : SharedSync.nameOf(button.marked);
		button.setMessage(Component.literal("Project: " + name));
		button.setTooltip(Tooltip.create(Component.literal("Project: " + name
			+ "\nWhat is in here counts for this project's material list. Click for the next project.")));
		button.setVisible(true);
	}

	/** none -> first list -> ... -> last list -> none */
	private String next() {
		List<String> ids = new ArrayList<>(SharedMaterials.views().keySet());
		int index = ids.indexOf(marked) + 1;
		return index < ids.size() ? ids.get(index) : "";
	}

	/** Left of the buttons other mods have in this corner, e.g. Tinkeroo's, which grow and shrink. */
	private int freeX() {
		int x = corner;
		boolean moved = true;
		while (moved) {
			moved = false;
			for (AbstractWidget other : Screens.getWidgets(screen)) {
				if (other != this && other.isVisible() && other.getY() < getBottom() && other.getBottom() > getY()
					&& other.getX() < x + SIZE + 2 && other.getRight() > x) {
					x = other.getX() - SIZE - 2;
					moved = true;
				}
			}
		}
		return x;
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor g) {
		if (!isHovered()) { // never move away from under the mouse
			setX(freeX());
		}
		int x = getX();
		int y = getY();
		g.fill(x - 1, y - 1, x + SIZE + 1, y + SIZE + 1, isHovered() ? 0xFFFFFFFF : marked.isEmpty() ? 0xFF373737 : 0xFF2EBB2E);
		g.fill(x, y, x + SIZE, y + SIZE, 0xFF8B8B8B);
		g.pose().pushMatrix();
		g.pose().translate(x + 0.5F, y + 0.5F);
		g.pose().scale(0.5F, 0.5F);
		g.fakeItem(new ItemStack(Items.BRICKS), 0, 0);
		g.pose().popMatrix();
		if (marked.isEmpty()) {
			g.fill(x, y, x + SIZE, y + SIZE, 0xA08B8B8B);
		}
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean doubleClick) {
		SharedMaterials.markChest(next());
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		defaultButtonNarrationText(output);
	}
}
