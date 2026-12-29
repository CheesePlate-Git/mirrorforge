package de.cheeseplate.mirrorforge.shared.server;

import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import de.cheeseplate.mirrorforge.shared.model.MaterialView;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The shared material lists as players see them, on both servers. Survival fills this from its
 * own lists; the mirror gets a copy over MirrorLink and only shows it.
 */
public final class MaterialViews {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");

	private final MinecraftServer server;
	/** Placement id -> JSON of its {@link MaterialView}. */
	private final Map<String, String> lists = new LinkedHashMap<>();
	/** The mirror's copy on disk; survival keeps its own file and has none here. */
	private final Path file;

	public MaterialViews(MinecraftServer server, Path file) {
		this.server = server;
		this.file = file;
		if (file != null) {
			Map<String, MaterialView> saved = read(file, new TypeToken<Map<String, MaterialView>>() {
			});
			if (saved != null) {
				saved.forEach((id, view) -> lists.put(id, LibraryData.GSON.toJson(view)));
			}
		}
	}

	/** Everything for a player who just joined. */
	public synchronized void sendAll(ServerPlayer player) {
		send(player, "", "");
		lists.forEach((id, json) -> send(player, id, json));
	}

	/** Shows the current state of a list; returns true if anything changed. */
	public synchronized boolean put(MaterialView view) {
		String json = LibraryData.GSON.toJson(view);
		if (json.equals(lists.put(view.placementId, json))) {
			return false;
		}
		broadcast(view.placementId, json);
		return true;
	}

	/** Drops every list that is not in {@code ids}; returns true if there was one. */
	public synchronized boolean keepOnly(Set<String> ids) {
		List<String> gone = new ArrayList<>(lists.keySet());
		gone.removeAll(ids);
		for (String id : gone) {
			lists.remove(id);
			broadcast(id, "");
		}
		return !gone.isEmpty();
	}

	/** Survival: a message for {@link #takeFromSurvival} with these lists. */
	public synchronized JsonObject message(Set<String> changed) {
		Map<String, MaterialView> views = new LinkedHashMap<>();
		for (String id : changed) {
			if (lists.containsKey(id)) {
				views.put(id, LibraryData.GSON.fromJson(lists.get(id), MaterialView.class));
			}
		}
		JsonObject o = new JsonObject();
		o.add("ids", LibraryData.GSON.toJsonTree(new TreeSet<>(lists.keySet())));
		o.add("lists", LibraryData.GSON.toJsonTree(views));
		return o;
	}

	/** Mirror: takes changed lists from survival. Runs on the link thread. */
	public synchronized void takeFromSurvival(JsonObject message) {
		Map<String, MaterialView> views = LibraryData.GSON.fromJson(message.get("lists"), new TypeToken<Map<String, MaterialView>>() {
		}.getType());
		Set<String> ids = LibraryData.GSON.fromJson(message.get("ids"), new TypeToken<Set<String>>() {
		}.getType());
		boolean changed = keepOnly(ids);
		for (MaterialView view : views.values()) {
			changed |= put(view);
		}
		if (changed && file != null) {
			Map<String, MaterialView> all = new LinkedHashMap<>();
			lists.forEach((id, json) -> all.put(id, LibraryData.GSON.fromJson(json, MaterialView.class)));
			write(file, all);
		}
	}

	/** Safe from any thread. */
	private void broadcast(String id, String json) {
		server.execute(() -> {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				send(player, id, json);
			}
		});
	}

	private static void send(ServerPlayer player, String id, String json) {
		if (ServerPlayNetworking.canSend(player, Payloads.Materials.TYPE)) {
			ServerPlayNetworking.send(player, new Payloads.Materials(id, json.isEmpty() ? new byte[0] : Payloads.pack(json)));
		}
	}

	// ------------------------------------------------------------------ files

	public static <T> T read(Path file, TypeToken<T> type) {
		if (!Files.exists(file)) {
			return null;
		}
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			return LibraryData.GSON.fromJson(reader, type.getType());
		} catch (IOException | RuntimeException e) {
			LOGGER.error("Could not read {}; starting without material lists", file, e);
			return null;
		}
	}

	public static void write(Path file, Object data) {
		try {
			Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
				LibraryData.GSON.toJson(data, writer);
			}
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			LOGGER.error("Could not save {}", file, e);
		}
	}
}
