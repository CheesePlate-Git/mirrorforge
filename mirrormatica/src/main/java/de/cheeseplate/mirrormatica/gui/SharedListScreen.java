package de.cheeseplate.mirrormatica.gui;

/** Litematica's material list screen, as seen by Mirrormatica (see {@code GuiMaterialListMixin}). */
public interface SharedListScreen {
	/** New data arrived; {@code buttons} = the buttons change too. */
	void mirrormatica$refresh(boolean buttons);
}
