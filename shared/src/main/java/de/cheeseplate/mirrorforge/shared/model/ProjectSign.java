package de.cheeseplate.mirrorforge.shared.model;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A sign with nothing but the name of a shared placement on one side. Chests and barrels in the
 * 3x3 area around it, from its own level down to the bottom of the world, belong to that project.
 */
public final class ProjectSign {
	private static final Pattern SPACES = Pattern.compile("\\s+");

	private ProjectSign() {
	}

	/** Names are compared without spaces and case, because a long name is spread over several lines. */
	public static String key(String text) {
		return SPACES.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
	}

	public static boolean covers(int[] sign, int[] chest) {
		return Math.abs(sign[0] - chest[0]) <= 1 && Math.abs(sign[2] - chest[2]) <= 1 && chest[1] <= sign[1];
	}
}
