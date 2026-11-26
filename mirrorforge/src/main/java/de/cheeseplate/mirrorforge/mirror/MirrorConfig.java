package de.cheeseplate.mirrorforge.mirror;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** {@code config/mirrorforge.json} on the mirror server. */
public final class MirrorConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/** The extra port opened in the panel for MirrorLink. 0 = not set up yet. */
	public int listenPort = 0;
	/** Network interface to listen on. 0.0.0.0 = all, which is what hosting panels expect. */
	public String bindAddress = "0.0.0.0";
	/** Shared secret. Generated on first start; copy it into config/mirrorlink.json on survival. */
	public String secret = "";
	/** Set to false to receive and store chunks without writing them into the world. */
	public boolean applyChanges = true;
	/** Largest project zone in blocks. Bigger zones make big files and slow exports. */
	public long maxZoneVolume = 4_000_000;
	/** Largest protected area in chunks (areas always span the full height and are never exported). */
	public int maxAreaChunks = 1024;
	/** Library storage per player in MB (all versions of all their projects). */
	public int maxLibraryMbPerPlayer = 256;
	/** Chat shared with survival and Discord. */
	public de.cheeseplate.mirrorforge.shared.server.chat.ChatSettings chat = new de.cheeseplate.mirrorforge.shared.server.chat.ChatSettings();

	public static MirrorConfig load(Path file) throws IOException {
		if (Files.notExists(file)) {
			return new MirrorConfig();
		}
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			MirrorConfig config = GSON.fromJson(reader, MirrorConfig.class);
			return config != null ? config : new MirrorConfig();
		}
	}

	public void save(Path file) throws IOException {
		Files.createDirectories(file.getParent());
		try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			GSON.toJson(this, writer);
		}
	}
}
