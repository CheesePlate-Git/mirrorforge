package de.cheeseplate.mirrorforge.shared.model;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.util.ArrayList;
import java.util.List;

/** Everything the /library menu shows, sent from the server to one player as JSON. */
public final class LibraryData {
	public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

	/** "mirror" or "survival". */
	public String role = "";
	/** False on survival while the mirror is not connected; the library is then empty. */
	public boolean libraryOnline = true;
	public String message = "";
	/** The player is an admin (op level 3): may change everyone's entries. */
	public boolean admin;
	public List<LibraryItem> items = new ArrayList<>();
	/** Only on the mirror: the player's own zones (all zones for admins). */
	public List<ProjectView> projects = new ArrayList<>();

	public String toJson() {
		return GSON.toJson(this);
	}

	public static LibraryData fromJson(String json) {
		return GSON.fromJson(json, LibraryData.class);
	}
}
