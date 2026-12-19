package de.cheeseplate.mirrorforge.shared.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One project in the library: all exported versions of one zone on the mirror.
 * Stored as JSON on the mirror and sent as JSON to clients, so it is a plain Gson class.
 */
public final class LibraryItem {
	public String project = "";
	public String owner = "";
	public String ownerUuid = "";
	public String description = "";
	/** "public" (default: every export is visible to everyone) or "private"; players in {@link #sharedWith} can see private items too. */
	public String visibility = VISIBILITY_PUBLIC;
	public List<String> sharedWith = new ArrayList<>();
	public String dimension = "minecraft:overworld";
	public List<LibraryVersion> versions = new ArrayList<>();

	// Filled in only when sent to a client.
	public boolean mine;
	public boolean canEdit;

	public static final String VISIBILITY_PRIVATE = "private";
	public static final String VISIBILITY_PUBLIC = "public";

	public boolean isPublic() {
		return VISIBILITY_PUBLIC.equals(visibility);
	}

	public boolean isSharedWith(String playerName) {
		String lower = playerName.toLowerCase(Locale.ROOT);
		for (String name : sharedWith) {
			if (name.toLowerCase(Locale.ROOT).equals(lower)) {
				return true;
			}
		}
		return false;
	}

	public boolean canSee(String playerUuid, String playerName, boolean admin) {
		// Everything in the library is visible to everyone (no private projects).
		return true;
	}

	public LibraryVersion latest() {
		return versions.isEmpty() ? null : versions.get(versions.size() - 1);
	}

	public LibraryVersion version(int number) {
		for (LibraryVersion v : versions) {
			if (v.version == number) {
				return v;
			}
		}
		return null;
	}

	public long totalSize() {
		long sum = 0;
		for (LibraryVersion v : versions) {
			sum += v.size;
			for (LibraryVersion.PartFile p : v.partFiles) {
				sum += p.size;
			}
		}
		return sum;
	}

	/** Copy without data that only the server needs, ready to be sent to a player. */
	public LibraryItem forPlayer(String playerUuid, boolean admin) {
		LibraryItem copy = new LibraryItem();
		copy.project = project;
		copy.owner = owner;
		copy.ownerUuid = ownerUuid;
		copy.description = description;
		copy.visibility = visibility;
		copy.sharedWith = new ArrayList<>(sharedWith);
		copy.dimension = dimension;
		copy.versions = new ArrayList<>(versions);
		copy.mine = ownerUuid.equals(playerUuid);
		copy.canEdit = copy.mine || admin;
		return copy;
	}
}
