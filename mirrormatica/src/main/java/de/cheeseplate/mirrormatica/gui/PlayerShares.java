package de.cheeseplate.mirrormatica.gui;

import fi.dy.masa.malilib.render.GuiContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.item.component.ResolvableProfile;

/** Draws who collected how much: a head and an amount per player, most first, never a name. */
public final class PlayerShares {
	private static final int HEAD = 10;
	private static final int GAP = 8;
	private static final Map<String, ResolvableProfile> PROFILES = new HashMap<>();

	private PlayerShares() {
	}

	/** Draws as many as fit between {@code x} and {@code right}, then "+3" for the rest. */
	public static void draw(GuiContext ctx, Map<String, Integer> amounts, int x, int y, int right) {
		Font font = Minecraft.getInstance().font;
		List<Map.Entry<String, Integer>> list = new ArrayList<>(amounts.entrySet());
		list.removeIf(e -> e.getValue() <= 0);
		list.sort(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()));
		for (int i = 0; i < list.size(); i++) {
			String amount = shorten(list.get(i).getValue());
			int width = HEAD + 3 + font.width(amount);
			int left = list.size() - i;
			int reserve = left > 1 ? GAP + font.width("+" + (left - 1)) : 0;
			if (x + width + reserve > right) {
				if (x + font.width("+" + left) <= right) {
					ctx.drawString("+" + left, x, y + 1, 0xFFAAAAAA, false);
				}
				return;
			}
			head(ctx, list.get(i).getKey(), x, y);
			ctx.drawString(amount, x + HEAD + 3, y + 1, 0xFFFFFFFF, false);
			x += width + GAP;
		}
	}

	private static void head(GuiContext ctx, String uuid, int x, int y) {
		UUID id;
		try {
			id = UUID.fromString(uuid);
		} catch (IllegalArgumentException e) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		PlayerInfo online = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(id);
		if (online != null) {
			PlayerFaceExtractor.extractRenderState(ctx, online.getSkin(), x, y, HEAD);
		} else {
			PlayerFaceExtractor.extractRenderState(ctx, PROFILES.computeIfAbsent(uuid, u -> ResolvableProfile.createUnresolved(id)), x, y, HEAD);
		}
	}

	/** 950, 12.3k, 1.2M */
	public static String shorten(long amount) {
		if (amount < 10_000) {
			return Long.toString(amount);
		}
		return amount < 1_000_000 ? String.format(Locale.ROOT, "%.1fk", amount / 1_000.0) : String.format(Locale.ROOT, "%.1fM", amount / 1_000_000.0);
	}
}
