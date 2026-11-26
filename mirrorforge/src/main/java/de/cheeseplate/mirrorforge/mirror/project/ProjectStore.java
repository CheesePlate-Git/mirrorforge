package de.cheeseplate.mirrorforge.mirror.project;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import net.minecraft.world.level.ChunkPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * All project zones of the mirror, saved in {@code world/mirrorforge/projects.json}.
 * Also answers "is this chunk protected?" quickly for the chunk applier.
 * Used only on the server thread.
 */
public final class ProjectStore {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	public static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");

	private final Path file;
	private final List<Project> projects = new ArrayList<>();
	/** dimension -> packed chunk positions covered by at least one zone. */
	/** Replaced as a whole, never edited, so the sync never sees a half-built index while a zone is overwritten. */
	private volatile Map<String, Set<Long>> protectedChunks = new HashMap<>();

	public ProjectStore(Path file) {
		this.file = file;
	}

	public static String normalize(String name) {
		return name.toLowerCase(Locale.ROOT).trim();
	}

	public List<Project> all() {
		return List.copyOf(projects);
	}

	public Project get(String name) {
		String n = normalize(name);
		for (Project p : projects) {
			if (p.name.equals(n)) {
				return p;
			}
		}
		return null;
	}

	public List<Project> ownedBy(String uuid) {
		List<Project> list = new ArrayList<>();
		for (Project p : projects) {
			if (p.ownerUuid.equals(uuid)) {
				list.add(p);
			}
		}
		return list;
	}

	public void add(Project project) {
		projects.add(project);
		changed();
	}

	public void remove(Project project) {
		projects.remove(project);
		changed();
	}

	/** Call after changing a project in place. */
	public void changed() {
		rebuildIndex();
		save();
	}

	/** The zones that overlap a box in a dimension. */
	public List<Project> overlapping(String dimension, Project.Box box, Project except) {
		List<Project> list = new ArrayList<>();
		for (Project p : projects) {
			if (p != except && p.dimension.equals(dimension) && p.box().intersects(box)) {
				list.add(p);
			}
		}
		return list;
	}

	/** True if any zone touches this chunk: the sync must not write it into the world. */
	public boolean isProtected(String dimension, int chunkX, int chunkZ) {
		Set<Long> set = protectedChunks.get(dimension);
		return set != null && set.contains(ChunkPos.asLong(chunkX, chunkZ));
	}

	public Set<Long> protectedChunks(String dimension) {
		Set<Long> set = protectedChunks.get(dimension);
		return set == null ? Set.of() : Set.copyOf(set);
	}

	private void rebuildIndex() {
		Map<String, Set<Long>> index = new HashMap<>();
		for (Project p : projects) {
			Set<Long> set = index.computeIfAbsent(p.dimension, d -> new HashSet<>());
			for (ChunkPos pos : p.box().chunks()) {
				set.add(pos.toLong());
			}
		}
		protectedChunks = index;
	}

	public void load() {
		projects.clear();
		if (Files.exists(file)) {
			try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
				List<Project> loaded = GSON.fromJson(root.get("projects"), new TypeToken<List<Project>>() {
				}.getType());
				if (loaded != null) {
					projects.addAll(loaded);
				}
			} catch (IOException | RuntimeException e) {
				LOGGER.error("Could not read {}. Zones are NOT protected until this is fixed!", file, e);
			}
		}
		rebuildIndex();
	}

	public void save() {
		try {
			Files.createDirectories(file.getParent());
			JsonObject root = new JsonObject();
			root.add("projects", GSON.toJsonTree(projects));
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
				GSON.toJson(root, writer);
			}
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			LOGGER.error("Could not save {}", file, e);
		}
	}
}
