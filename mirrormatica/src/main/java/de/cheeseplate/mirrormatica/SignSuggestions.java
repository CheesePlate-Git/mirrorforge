package de.cheeseplate.mirrormatica;

import com.mojang.blaze3d.platform.InputConstants;
import de.cheeseplate.mirrorforge.shared.model.ProjectSign;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.HangingSignEditScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/** Project names to fill in, beside the text of a sign: a sign with one marks the chests below it. */
final class SignSuggestions extends AbstractWidget {
	private static final int ROW = 12;
	private static final int MAX_ROWS = 6;

	private final Font font = Minecraft.getInstance().font;
	private final List<EditBox> lines;
	private final int lineWidth;

	private SignSuggestions(int x, int y, int width, List<EditBox> lines, int lineWidth) {
		super(x, y, width, 0, Component.literal("Project names"));
		this.lines = lines;
		this.lineWidth = lineWidth;
	}

	static void register() {
		ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
			if (!(screen instanceof AbstractSignEditScreen) || !SharedMaterials.canChange() || SharedMaterials.views().isEmpty()) {
				return;
			}
			List<EditBox> lines = Screens.getWidgets(screen).stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
			int x = width / 2 + 62;
			SignSuggestions panel = new SignSuggestions(x, height / 2 - 45, Math.min(130, width - x - 4), lines,
				screen instanceof HangingSignEditScreen ? 60 : 90);
			Screens.getWidgets(screen).add(panel);
			ScreenKeyboardEvents.allowKeyPress(screen).register((s, key) -> key.key() != InputConstants.KEY_TAB || !panel.fill(0));
		});
	}

	private String typed() {
		StringBuilder text = new StringBuilder();
		lines.forEach(line -> text.append(line.getValue()));
		return ProjectSign.key(text.toString());
	}

	private List<String> split(String name) {
		List<String> parts = new ArrayList<>();
		font.getSplitter().splitLines(name, lineWidth, Style.EMPTY, false, (style, from, to) -> parts.add(name.substring(from, to)));
		return parts;
	}

	/** Names of the synced lists that fit on this sign. */
	private List<String> names() {
		return SharedMaterials.views().keySet().stream().filter(id -> SharedSync.info(id) != null).map(SharedSync::nameOf)
			.filter(name -> !ProjectSign.key(name).isEmpty() && split(name).size() <= lines.size()).distinct().toList();
	}

	private boolean isComplete() {
		return names().stream().anyMatch(name -> ProjectSign.key(name).equals(typed()));
	}

	private List<String> suggestions() {
		return isComplete() ? List.of()
			: names().stream().filter(name -> ProjectSign.key(name).contains(typed())).limit(MAX_ROWS).toList();
	}

	private boolean fill(int index) {
		List<String> names = suggestions();
		if (index < 0 || index >= names.size()) {
			return false;
		}
		List<String> parts = split(names.get(index));
		for (int i = 0; i < lines.size(); i++) {
			lines.get(i).setValue(i < parts.size() ? parts.get(i) : "");
		}
		return true;
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor g) {
		int x = getX() + 4;
		int y = getY() + 2;
		if (isComplete()) {
			List<FormattedCharSequence> text = font.split(Component.literal("✔ Project sign: chests and barrels in the 3x3 area below count"), width - 8);
			setHeight(text.size() * 10 + 4);
			g.fill(getX(), getY(), getRight(), getBottom(), 0xB0000000);
			for (FormattedCharSequence line : text) {
				g.text(font, line, x, y + 1, 0xFF55FF55);
				y += 10;
			}
			return;
		}
		List<String> names = suggestions();
		setHeight(names.isEmpty() ? 0 : (names.size() + 1) * ROW + 2);
		if (names.isEmpty()) {
			return;
		}
		g.fill(getX(), getY(), getRight(), getBottom(), 0xB0000000);
		g.text(font, font.plainSubstrByWidth("Project sign (Tab)", width - 8), x, y + 2, 0xFFAAAAAA);
		for (String name : names) {
			y += ROW;
			if (isHovered() && g.mouseY() >= y && g.mouseY() < y + ROW) {
				g.fill(getX(), y, getRight(), y + ROW, 0x60FFFFFF);
			}
			g.text(font, font.plainSubstrByWidth(name, width - 8), x, y + 2, 0xFFFFFFFF);
		}
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean doubleClick) {
		fill(((int) event.y() - getY() - 2) / ROW - 1);
	}

	/** The cursor stays in the text. */
	@Override
	public boolean shouldTakeFocusAfterInteraction() {
		return false;
	}

	@Override
	public ComponentPath nextFocusPath(FocusNavigationEvent event) {
		return null;
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		defaultButtonNarrationText(output);
	}
}
