package de.cheeseplate.mirrorforge.link;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** {@code config/mirrorlink.json} on the survival server. */
public final class LinkConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/**
	 * Host of the mirror server, e.g. "144.76.92.72". Several may be listed, separated by
	 * commas; they are tried in order. On a hosting panel the mirror's container name stays the
	 * same after a restart, while its internal address can change.
	 */
	public String host = "";
	/** The extra port opened on the mirror for MirrorLink (not the Minecraft port). */
	public int port = 0;
	/** Must be the same secret as in config/mirrorforge.json on the mirror. */
	public String secret = "";
	/** Set to false to keep collecting changes without connecting. */
	public boolean enabled = true;
	/** Chat shared with the mirror and Discord. */
	public de.cheeseplate.mirrorforge.shared.server.chat.ChatSettings chat = new de.cheeseplate.mirrorforge.shared.server.chat.ChatSettings();

	public boolean isComplete() {
		return !host.isBlank() && port > 0 && port <= 65535 && !secret.isBlank();
	}

	public static LinkConfig loadOrCreate(Path file) throws IOException {
		if (Files.notExists(file)) {
			LinkConfig config = new LinkConfig();
			config.save(file);
			return config;
		}
		LinkConfig config;
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			config = GSON.fromJson(reader, LinkConfig.class);
		}
		if (config == null) {
			config = new LinkConfig();
		}
		if (config.chat == null) {
			config.chat = new de.cheeseplate.mirrorforge.shared.server.chat.ChatSettings();
		}
		config.save(file); // also writes new fields with their defaults
		return config;
	}

	public void save(Path file) throws IOException {
		Files.createDirectories(file.getParent());
		try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			GSON.toJson(this, writer);
		}
	}
}
