package de.cheeseplate.mirrormatica.gui;

import de.cheeseplate.mirrorforge.shared.model.MaterialView;
import de.cheeseplate.mirrorforge.shared.model.SharedPlacement;
import de.cheeseplate.mirrormatica.Mirrormatica;
import de.cheeseplate.mirrormatica.SharedMaterials;
import de.cheeseplate.mirrormatica.SharedSync;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * The shared placements (what Syncmatica's menu showed), the same on both servers. Share a
 * placement with the Share button in Litematica's placement list; here you show, hide, download
 * or remove them.
 */
public final class SharedPlacementsScreen extends Screen {
	private static final int ROW = 20;
	private static final int TOP = 34;
	public Screen parent;
	private final List<Hit> hits = new ArrayList<>();
	private String armed = "";

	private record Hit(int x0, int y0, int x1, int y1, Runnable run) {
	}

	public SharedPlacementsScreen() {
		super(Component.literal("Shared placements"));
	}

	@Override
	public void onClose() {
		Minecraft.getInstance().gui.setScreen(parent);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		int mouseX = g.mouseX();
		int mouseY = g.mouseY();
		g.text(font, "Shared placements", 12, 13, 0xFFFFAA00);
		g.text(font, "Share more with the Share button in Litematica's placement list.", 12 + font.width("Shared placements") + 10, 13, 0xFF777777);
		int left = 10;
		int right = width - 10;
		int bottom = height - 10;
		g.fill(left, TOP, right, bottom, 0x80000000);
		hits.clear();
		List<SharedPlacement> list = SharedSync.list();
		if (Mirrormatica.role() == null) {
			g.text(font, "This server has no MirrorForge.", left + 6, TOP + 6, 0xFFAAAAAA);
			return;
		}
		if (list.isEmpty()) {
			g.text(font, "Nothing shared yet.", left + 6, TOP + 6, 0xFFAAAAAA);
		}
		Minecraft mc = Minecraft.getInstance();
		int y = TOP + 2;
		for (SharedPlacement p : list) {
			if (y + ROW > bottom) {
				break;
			}
			int bx = right - 4;
			{
				boolean isArmed = armed.equals(p.id);
				bx = button(g, isArmed ? "Remove for all?" : "✕", 0xFFFF5555, bx, y, mouseX, mouseY,
					isArmed ? null : "Remove it for everyone", () -> {
						if (isArmed) {
							SharedSync.requestRemove(p.id);
							armed = "";
						} else {
							armed = p.id;
						}
					});
			}
			boolean shown = SharedSync.isShown(p.id);
			bx = button(g, "↓", 0xFFFFFFFF, bx, y, mouseX, mouseY, "Download the schematic into schematics/MirrorForge/shared/",
				() -> SharedSync.download(p.id));
			bx = button(g, shown ? "Hide" : "Show", 0xFF55FFFF, bx, y, mouseX, mouseY, "Only changes what you see", () -> SharedSync.toggle(p.id));
			if (SharedMaterials.hasList(p.id)) {
				MaterialView view = SharedMaterials.view(p.id);
				bx = button(g, view == null ? "Materials" : "Materials " + (int) Math.floor(view.progress() * 100) + " %", 0xFFFFFFFF, bx, y, mouseX, mouseY,
					"Material list: what is needed and collected", () -> SharedMaterials.open(p.id, this));
			}
			String where = p.dimension.replace("minecraft:", "");
			if (mc.player != null && mc.level != null && mc.level.dimension().identifier().toString().equals(p.dimension)) {
				double dx = mc.player.getX() - p.origin[0];
				double dz = mc.player.getZ() - p.origin[2];
				where = (int) Math.sqrt(dx * dx + dz * dz) + " m away";
			}
			g.text(font, p.name, left + 8, y + 6, shown ? 0xFF55FFFF : 0xFF777777);
			g.text(font, font.plainSubstrByWidth(where, Math.max(0, bx - left - 20 - font.width(p.name))),
				left + 16 + font.width(p.name), y + 6, 0xFFAAAAAA);
			y += ROW;
		}
	}

	private int button(GuiGraphicsExtractor g, String label, int color, int right, int y, int mouseX, int mouseY, String tooltip, Runnable run) {
		int w = Math.max(18, font.width(label) + 8);
		int x = right - w;
		boolean over = mouseX >= x && mouseX < right && mouseY >= y + 2 && mouseY < y + ROW - 2;
		g.fill(x, y + 2, right, y + ROW - 2, over ? 0x80FFFFFF : 0x40FFFFFF);
		g.text(font, label, x + (w - font.width(label)) / 2, y + 6, color);
		if (over && tooltip != null) {
			g.setTooltipForNextFrame(font, Component.literal(tooltip), mouseX, mouseY);
		}
		hits.add(new Hit(x, y + 2, right, y + ROW - 2, run));
		return x - 3;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		for (Hit h : hits) {
			if (event.x() >= h.x0 && event.x() < h.x1 && event.y() >= h.y0 && event.y() < h.y1) {
				String before = armed;
				h.run.run();
				if (!before.isEmpty() && before.equals(armed)) {
					armed = "";
				}
				return true;
			}
		}
		armed = "";
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
