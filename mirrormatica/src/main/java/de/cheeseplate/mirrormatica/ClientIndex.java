package de.cheeseplate.mirrormatica;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Remembers where MirrorForge schematics belong, in {@code config/mirrorforge/index.json}.
 *
 * <p>The position is stored inside each {@code .litematic}, but Litematica drops unknown tags
 * when it saves a file again. This index is the backup, keyed by file path and by file hash,
 * and it also keeps the current build step of each file. Nothing is written next to the
 * schematics themselves.
 */
final class ClientIndex {
	private static final Logger LOGGER = LoggerFactory.getLogger("Mirrormatica");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	static final class Entry {
		String path = "";
		String sha256 = "";
		String project = "";
		int version;
		String dimension = "minecraft:overworld";
		int[] origin = new int[3];
		boolean delta;
		List<String> parts = new ArrayList<>();
		/** 0 = all parts visible, otherwise the 1-based build step shown. */
		int step;
	}

	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("mirrorforge").resolve("index.json");
	private static final Map<String, Entry> BY_PATH = new HashMap<>();
	private static boolean loaded;

	private ClientIndex() {
	}

	static synchronized Entry byPath(Path path) {
		load();
		return BY_PATH.get(key(path));
	}

	static synchronized Entry bySha(String sha) {
		load();
		for (Entry e : BY_PATH.values()) {
			if (e.sha256.equals(sha)) {
				return e;
			}
		}
		return null;
	}

	static synchronized void put(Entry entry) {
		load();
		BY_PATH.put(entry.path, entry);
		save();
	}

	static synchronized void save() {
		try {
			Files.createDirectories(FILE.getParent());
			try (Writer writer = Files.newBufferedWriter(FILE, StandardCharsets.UTF_8)) {
				GSON.toJson(new ArrayList<>(BY_PATH.values()), writer);
			}
		} catch (IOException e) {
			LOGGER.warn("Could not save {}", FILE, e);
		}
	}

	static String key(Path path) {
		return path.toAbsolutePath().normalize().toString();
	}

	private static void load() {
		if (loaded) {
			return;
		}
		loaded = true;
		if (!Files.exists(FILE)) {
			return;
		}
		try (Reader reader = Files.newBufferedReader(FILE, StandardCharsets.UTF_8)) {
			List<Entry> list = GSON.fromJson(reader, new TypeToken<List<Entry>>() {
			}.getType());
			if (list != null) {
				for (Entry e : list) {
					BY_PATH.put(e.path, e);
				}
			}
		} catch (IOException | RuntimeException e) {
			LOGGER.warn("Could not read {}", FILE, e);
		}
	}
}
