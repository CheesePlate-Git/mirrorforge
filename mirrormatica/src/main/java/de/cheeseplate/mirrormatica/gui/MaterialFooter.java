package de.cheeseplate.mirrormatica.gui;

import de.cheeseplate.mirrorforge.shared.model.MaterialView;
import fi.dy.masa.malilib.gui.widgets.WidgetBase;
import fi.dy.masa.malilib.render.GuiContext;
import java.util.HashMap;
import java.util.Map;

/** Bottom line of a shared material list: progress of the whole list and what each player collected. */
public final class MaterialFooter extends WidgetBase {
	private static final int BAR = 90;
	private final MaterialListShared list;

	public MaterialFooter(int x, int y, int width, MaterialListShared list) {
		super(x, y, width, 20);
		this.list = list;
	}

	@Override
	public void render(GuiContext ctx, boolean selected) {
		super.render(ctx, selected);
		MaterialView view = list.view();
		if (view == null) {
			drawString(ctx, x, y + 6, 0xFFAAAAAA, textRenderer.plainSubstrByWidth("Turn on Sync to share this list with everyone.", width));
			return;
		}
		double progress = view.progress();
		ctx.drawRect(x, y + 5, BAR, 10, 0xFF303030);
		ctx.drawRect(x, y + 5, (int) Math.round(BAR * progress), 10, 0xFF2E8B2E);
		// Rounded down: 100 % only when nothing is missing.
		drawCenteredString(ctx, x + BAR / 2, y + 6, 0xFFFFFFFF, (int) Math.floor(progress * 100) + " %");
		Map<String, Integer> totals = new HashMap<>();
		view.players.forEach((uuid, items) -> items.forEach((id, amount) -> {
			MaterialView.Item item = view.items.get(id);
			if (item != null) {
				totals.merge(uuid, Math.min(amount, item.total), Integer::sum);
			}
		}));
		PlayerShares.draw(ctx, totals, x + BAR + 10, y + 5, x + width);
	}
}
