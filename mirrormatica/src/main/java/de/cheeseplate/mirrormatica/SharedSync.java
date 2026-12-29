package de.cheeseplate.mirrormatica;

import com.google.gson.reflect.TypeToken;
import de.cheeseplate.mirrorforge.shared.Hashing;
import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import de.cheeseplate.mirrorforge.shared.model.SharedPlacement;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.data.SchematicHolder;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;

/**
 * Shared placements on the client: the Syncmatica replacement.
 *
 * <p>The server sends the full list after every change. Entries start hidden: nothing is downloaded
 * or loaded until the player presses Show, so large shared schematics cost nothing until then. A
 * shown entry becomes a Litematica placement (not saved by Litematica, the server is the source).
 * When the owner moves, rotates or mirrors one in Litematica, the change is sent once it has been
 * still for a second.
 */
public final class SharedSync {
	static boolean creating;

	private static final class Managed {
		SharedPlacement info;
		SchematicPlacement placement;
		boolean hiddenLocally;
		/** Local state last seen, to notice when the player stops moving it. */
		String lastSeen = "";
		int stableTicks;
	}

	private static final Map<String, Managed> MANAGED = new LinkedHashMap<>();
	/** Files we just uploaded: the placement that should become the shared one. */
	private static final Map<String, SchematicPlacement> PENDING_ADOPT = new HashMap<>();
	private static final Set<String> REQUESTED = new HashSet<>();
	private static final Map<String, Boolean> SHA_OK = new HashMap<>();
	/** Files the player wants a copy of (the ↓ button), by hash. */
	private static final Set<String> DOWNLOAD_WANTED = new HashSet<>();

	private SharedSync() {
	}

	public static List<SharedPlacement> list() {
		List<SharedPlacement> list = new ArrayList<>();
		for (Managed m : MANAGED.values()) {
			list.add(m.info);
		}
		return list;
	}

	/** The shared placement with this id, or null. */
	public static SharedPlacement info(String id) {
		Managed m = MANAGED.get(id);
		return m == null ? null : m.info;
	}

	static String nameOf(String id) {
		SharedPlacement p = info(id);
		return p == null ? "?" : p.name;
	}

	/** The Litematica placement of a shared placement, or null while it is hidden. */
	static SchematicPlacement placementOf(String id) {
		Managed m = MANAGED.get(id);
		return m == null ? null : m.placement;
	}

	public static boolean isShown(String id) {
		Managed m = MANAGED.get(id);
		return m != null && m.placement != null && !m.hiddenLocally;
	}

	public static boolean isManaged(SchematicPlacement placement) {
		for (Managed m : MANAGED.values()) {
			if (m.placement == placement) {
				return true;
			}
		}
		return false;
	}

	// ------------------------------------------------------------------ from the server

	static void onList(byte[] packed) {
		List<SharedPlacement> list = LibraryData.GSON.fromJson(Payloads.unpack(packed), new TypeToken<List<SharedPlacement>>() {
		}.getType());
		if (list == null) {
			return;
		}
		Mirrormatica.LOGGER.info("{} shared placements on this server", list.size());
		Set<String> seen = new HashSet<>();
		for (SharedPlacement p : list) {
			seen.add(p.id);
			Managed m = MANAGED.get(p.id);
			if (m == null) {
				m = new Managed();
				m.info = p;
				MANAGED.put(p.id, m);
				SchematicPlacement adopt = PENDING_ADOPT.remove(p.sha256);
				if (adopt != null && isMine(p)) {
					m.placement = adopt;
					adopt.setShouldBeSaved(false);
					AutoPlacer.track(adopt, p.dimension);
					m.lastSeen = state(adopt);
				} else {
					// Hidden until the player presses Show: no download, no schematic loaded.
					m.hiddenLocally = true;
				}
			} else {
				boolean moved = m.info.origin[0] != p.origin[0] || m.info.origin[1] != p.origin[1] || m.info.origin[2] != p.origin[2]
					|| !m.info.rotation.equals(p.rotation) || !m.info.mirror.equals(p.mirror);
				m.info = p;
				if (moved && m.placement != null) {
					applyTransform(m);
				}
			}
		}
		for (Managed m : new ArrayList<>(MANAGED.values())) {
			if (!seen.contains(m.info.id)) {
				removeLocal(m);
				MANAGED.remove(m.info.id);
			}
		}
		Mirrormatica.refreshScreen();
	}

	/** A shared file arrived; create every placement that waited for it. */
	static void onFile(String sha, Path file) {
		REQUESTED.remove(sha);
		SHA_OK.put(file.toString(), Boolean.TRUE);
		if (DOWNLOAD_WANTED.remove(sha)) {
			for (Managed m : MANAGED.values()) {
				if (m.info.sha256.equals(sha)) {
					saveCopy(m.info, file);
					break;
				}
			}
		}
		for (Managed m : MANAGED.values()) {
			if (m.info.sha256.equals(sha) && m.placement == null && !m.hiddenLocally) {
				create(m, file);
			}
		}
	}

	// ------------------------------------------------------------------ player actions

	/** Show or hide one shared placement on this client only. */
	public static void toggle(String id) {
		Managed m = MANAGED.get(id);
		if (m == null) {
			return;
		}
		if (m.placement != null) {
			removeLocal(m);
			m.hiddenLocally = true;
		} else {
			m.hiddenLocally = false;
			show(m);
		}
	}

	/** Saves a copy of a shared schematic under its own name, without placing it. */
	public static void download(String id) {
		Managed m = MANAGED.get(id);
		if (m == null) {
			return;
		}
		Path cached = fileFor(m.info);
		if (Files.isRegularFile(cached) && shaMatches(cached, m.info.sha256)) {
			saveCopy(m.info, cached);
			return;
		}
		DOWNLOAD_WANTED.add(m.info.sha256);
		if (REQUESTED.add(m.info.sha256)) {
			ClientPlayNetworking.send(new Payloads.FileRequest("placement", m.info.sha256));
		}
		Mirrormatica.chat(Component.literal("Downloading \"" + m.info.name + "\"...").withStyle(ChatFormatting.GRAY));
	}

	private static void saveCopy(SharedPlacement p, Path from) {
		String name = Hashing.safeFileName(p.fileName.isBlank() ? p.name + ".litematic" : p.fileName);
		if (!name.endsWith(".litematic")) {
			name += ".litematic";
		}
		Path target = AutoPlacer.folder("shared").resolve(name);
		try {
			if (Files.isRegularFile(target) && !Hashing.sha256(target).equals(p.sha256)) {
				// Another schematic has that name already: keep both.
				target = target.resolveSibling(name.substring(0, name.length() - ".litematic".length()) + "-" + p.sha256.substring(0, 8) + ".litematic");
			}
			if (!target.equals(from)) {
				Files.createDirectories(target.getParent());
				Files.copy(from, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
			Mirrormatica.chat(Component.literal("Downloaded to schematics/MirrorForge/shared/" + target.getFileName()).withStyle(ChatFormatting.GREEN));
		} catch (IOException e) {
			Mirrormatica.chat(Component.literal("Could not save " + name + ": " + e.getMessage()).withStyle(ChatFormatting.RED));
		}
	}

	public static void requestRemove(String id) {
		Managed m = MANAGED.get(id);
		if (m != null) {
			ClientPlayNetworking.send(new Payloads.PlacementOp("remove", LibraryData.GSON.toJson(m.info)));
		}
	}

	/** Shares Litematica's selected placement with everyone on the server. */
	public static void shareSelected() {
		share(DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement());
	}

	/** The shared id of a placement, or null if it is not shared. */
	public static String idOf(SchematicPlacement placement) {
		for (Map.Entry<String, Managed> e : MANAGED.entrySet()) {
			if (e.getValue().placement == placement) {
				return e.getKey();
			}
		}
		return null;
	}

	/** Shares a placement with everyone on the server (the Share button in Litematica's placement list). */
	public static void share(SchematicPlacement placement) {
		if (placement == null) {
			Mirrormatica.chat(Component.literal("Select a placement in Litematica first.").withStyle(ChatFormatting.RED));
			return;
		}
		if (isManaged(placement)) {
			Mirrormatica.chat(Component.literal("\"" + placement.getName() + "\" is already shared.").withStyle(ChatFormatting.YELLOW));
			return;
		}
		Path file = placement.getSchematicFile();
		if (file == null || !Files.isRegularFile(file)) {
			Mirrormatica.chat(Component.literal("Only schematics saved as a file can be shared. Save it in Litematica first.").withStyle(ChatFormatting.RED));
			return;
		}
		byte[] data;
		try {
			data = Files.readAllBytes(file);
		} catch (IOException e) {
			Mirrormatica.chat(Component.literal("Could not read " + file.getFileName() + ".").withStyle(ChatFormatting.RED));
			return;
		}
		if (data.length > Payloads.MAX_FILE_BYTES) {
			Mirrormatica.chat(Component.literal("That schematic is too large to share (max 12 MB).").withStyle(ChatFormatting.RED));
			return;
		}
		String sha = Hashing.sha256(data);
		int part = Payloads.UPLOAD_PART_BYTES;
		int total = Math.max(1, (data.length + part - 1) / part);
		for (int i = 0; i < total; i++) {
			byte[] chunk = java.util.Arrays.copyOfRange(data, i * part, Math.min(data.length, (i + 1) * part));
			ClientPlayNetworking.send(new Payloads.UploadPart(sha, i, total, chunk));
		}
		SharedPlacement p = new SharedPlacement();
		p.name = placement.getName();
		p.fileName = file.getFileName().toString();
		p.sha256 = sha;
		p.dimension = AutoPlacer.currentDimension();
		BlockPos o = placement.getOrigin();
		p.origin = new int[] {o.getX(), o.getY(), o.getZ()};
		p.rotation = placement.getRotation().name();
		p.mirror = placement.getMirror().name();
		PENDING_ADOPT.put(sha, placement);
		ClientPlayNetworking.send(new Payloads.PlacementOp("share", LibraryData.GSON.toJson(p)));
		Mirrormatica.chat(Component.literal("Sharing \"" + p.name + "\" (" + (data.length / 1024) + " KB)...").withStyle(ChatFormatting.GRAY));
	}

	// ------------------------------------------------------------------ every tick

	static void tick() {
		SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
		List<SchematicPlacement> present = manager.getAllSchematicsPlacements();
		for (Managed m : MANAGED.values()) {
			if (m.placement == null) {
				continue;
			}
			if (!present.contains(m.placement)) {
				// Removed in Litematica's menu: treat as hidden on this client.
				AutoPlacer.forget(m.placement);
				m.placement = null;
				m.hiddenLocally = true;
				continue;
			}
			String now = state(m.placement);
			if (!now.equals(m.lastSeen)) {
				m.lastSeen = now;
				m.stableTicks = 0;
				continue;
			}
			if (m.stableTicks < 20) {
				m.stableTicks++;
				if (m.stableTicks == 20 && !now.equals(m.info.spot())) {
					sendUpdate(m);
				}
			}
		}
	}

	static void clear() {
		for (Managed m : MANAGED.values()) {
			removeLocal(m);
		}
		MANAGED.clear();
		PENDING_ADOPT.clear();
		REQUESTED.clear();
		DOWNLOAD_WANTED.clear();
	}

	// ------------------------------------------------------------------ helpers

	private static void sendUpdate(Managed m) {
		SharedPlacement changed = m.info.copy();
		BlockPos o = m.placement.getOrigin();
		changed.origin = new int[] {o.getX(), o.getY(), o.getZ()};
		changed.rotation = m.placement.getRotation().name();
		changed.mirror = m.placement.getMirror().name();
		m.info = changed;
		ClientPlayNetworking.send(new Payloads.PlacementOp("update", LibraryData.GSON.toJson(changed)));
	}

	private static void show(Managed m) {
		Path file = fileFor(m.info);
		if (Files.isRegularFile(file) && shaMatches(file, m.info.sha256)) {
			create(m, file);
		} else if (REQUESTED.add(m.info.sha256)) {
			ClientPlayNetworking.send(new Payloads.FileRequest("placement", m.info.sha256));
		}
	}

	private static void create(Managed m, Path file) {
		LitematicaSchematic schematic = SchematicHolder.getInstance().getOrLoad(file);
		if (schematic == null) {
			return;
		}
		BlockPos origin = new BlockPos(m.info.origin[0], m.info.origin[1], m.info.origin[2]);
		SchematicPlacement placement = SchematicPlacement.createFor(schematic, origin, m.info.name, true, true);
		placement.setShouldBeSaved(false);
		creating = true;
		try {
			DataManager.getSchematicPlacementManager().addSchematicPlacement(placement, false);
		} finally {
			creating = false;
		}
		m.placement = placement;
		applyTransform(m);
		Mirrormatica.LOGGER.info("Showing shared placement {} at {}", m.info.name, origin.toShortString());
		AutoPlacer.track(placement, m.info.dimension);
	}

	private static void applyTransform(Managed m) {
		SchematicPlacement p = m.placement;
		creating = true;
		try {
			p.setOrigin(new BlockPos(m.info.origin[0], m.info.origin[1], m.info.origin[2]), s -> {
			});
			p.setRotation(parse(Rotation.class, m.info.rotation, Rotation.NONE), NoopMessages.INSTANCE);
			p.setMirror(parse(Mirror.class, m.info.mirror, Mirror.NONE), NoopMessages.INSTANCE);
		} finally {
			creating = false;
		}
		m.lastSeen = state(p);
		m.stableTicks = 20;
	}

	private static void removeLocal(Managed m) {
		if (m.placement != null) {
			AutoPlacer.forget(m.placement);
			DataManager.getSchematicPlacementManager().removeSchematicPlacement(m.placement);
			m.placement = null;
		}
	}

	static Path fileFor(SharedPlacement p) {
		return fileFor(p.sha256, p.fileName);
	}

	/** Shared placements are only shown, so their files live in {@code temp}. */
	static Path fileFor(String sha256, String fileName) {
		return AutoPlacer.folder(AutoPlacer.TEMP).resolve(sha256.substring(0, 8) + "-" + Hashing.safeFileName(fileName));
	}

	private static boolean shaMatches(Path file, String sha) {
		Boolean ok = SHA_OK.get(file.toString());
		if (ok != null) {
			return ok;
		}
		try {
			boolean result = Hashing.sha256(file).equals(sha);
			SHA_OK.put(file.toString(), result);
			return result;
		} catch (IOException e) {
			return false;
		}
	}

	private static String state(SchematicPlacement p) {
		BlockPos o = p.getOrigin();
		return o.getX() + "," + o.getY() + "," + o.getZ() + "," + p.getRotation().name() + "," + p.getMirror().name();
	}

	private static boolean isMine(SharedPlacement p) {
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && mc.player.getUUID().toString().equals(p.ownerUuid);
	}

	private static <E extends Enum<E>> E parse(Class<E> type, String name, E fallback) {
		try {
			return Enum.valueOf(type, name);
		} catch (IllegalArgumentException e) {
			return fallback;
		}
	}
}
