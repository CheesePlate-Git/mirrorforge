package de.cheeseplate.mirrormatica.gui;

import de.cheeseplate.mirrormatica.Mirrormatica;
import de.cheeseplate.mirrormatica.mixin.GuiBaseAccessor;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.button.ButtonBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.gui.widgets.WidgetBase;
import java.util.List;
import net.minecraft.client.Minecraft;

/**
 * Project library and Shared placements in Litematica's main menu. They take the first free spot
 * in Litematica's grid (columns of buttons, 22 px apart), so they never cover buttons that
 * Litematica or other mods (Syncmatica, storage mods, ...) put there.
 */
public final class MenuButtons {
	private static final int TOP = 30;
	private static final int STEP = 22;
	private static final int GAP = 20;

	private static GuiBase pendingGui;
	private static ButtonGeneric library;
	private static ButtonGeneric shared;

	private MenuButtons() {
	}

	/** Called at the end of Litematica's initGui. The real position is found on the first frame. */
	public static void add(GuiBase gui, int width) {
		library = gui.addButton(new ButtonGeneric(-1000, TOP, width, 20, "Project library",
			"Projects from the creative server: show, save, download"), (b, mouseButton) -> {
				Mirrormatica.openLibrary();
				return true;
			});
		shared = gui.addButton(new ButtonGeneric(-1000, TOP + STEP, width, 20, "Shared placements",
			"Placements everyone on this server sees"), (b, mouseButton) -> {
				SharedPlacementsScreen screen = new SharedPlacementsScreen();
				screen.parent = Minecraft.getInstance().gui.screen();
				Minecraft.getInstance().gui.setScreen(screen);
				return true;
			});
		pendingGui = gui;
	}

	public static void layout(GuiBase gui) {
		if (gui != pendingGui) {
			return;
		}
		pendingGui = null;
		List<WidgetBase> others = ((GuiBaseAccessor) gui).mirrormatica$widgets();
		int w = library.getWidth();
		int screenW = Minecraft.getInstance().getWindow().getGuiScaledWidth();
		int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
		for (int column = 0; ; column++) {
			int x = 12 + column * (w + GAP);
			boolean lastColumn = x + w > screenW - 4;
			for (int y = TOP; y + STEP + 20 <= screenH - 4; y += STEP) {
				if (free(others, x, y, w) && free(others, x, y + STEP, w)) {
					library.setPosition(x, y);
					shared.setPosition(x, y + STEP);
					return;
				}
			}
			if (lastColumn || column > 20) {
				// No room left: keep Litematica's third column.
				library.setPosition(12 + 2 * (w + GAP), TOP);
				shared.setPosition(12 + 2 * (w + GAP), TOP + STEP);
				return;
			}
		}
	}

	private static boolean free(List<WidgetBase> others, int x, int y, int w) {
		for (WidgetBase widget : others) {
			if (!(widget instanceof ButtonBase b) || b == library || b == shared) {
				continue;
			}
			if (x < b.getX() + b.getWidth() + 2 && b.getX() < x + w + 2 && y < b.getY() + b.getHeight() + 2 && b.getY() < y + 20 + 2) {
				return false;
			}
		}
		return true;
	}
}
