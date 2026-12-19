package de.cheeseplate.mirrorforge.shared.compat;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionLevel;
import org.jspecify.annotations.Nullable;

/** Calls that changed between Minecraft versions. Keep version-specific code here. */
public final class McCompat {
	private McCompat() {
	}

	/** Operator level check, e.g. 3 = admins (since 26.1 permissions are sets, not a number). */
	public static boolean hasLevel(CommandSourceStack source, int level) {
		return source.permissions().hasPermission(new Permission.HasCommandLevel(PermissionLevel.byId(level)));
	}

	/** A named Minecraft color ("green", "aqua", …), or null. Hex colors are not accepted. */
	public static @Nullable TextColor namedColor(@Nullable String name) {
		if (name == null || name.isBlank() || name.trim().startsWith("#")) {
			return null;
		}
		return TextColor.parseColor(name.trim().toLowerCase(java.util.Locale.ROOT)).result().orElse(null);
	}
}
