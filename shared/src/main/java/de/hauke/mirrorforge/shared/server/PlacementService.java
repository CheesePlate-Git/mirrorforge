package de.hauke.mirrorforge.shared.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import de.hauke.mirrorforge.shared.Hashing;
import de.hauke.mirrorforge.shared.model.LibraryData;
import de.hauke.mirrorforge.shared.model.SharedPlacement;
import de.hauke.mirrorforge.shared.net.Payloads;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared Litematica placements of one server: the replacement for Syncmatica.
 *
 * <p>Everything lives in one folder: {@code placements.json} and the schematic files under
 * {@code files/<sha256>.litematic}. Players with Mirrormatica get the full list on join and after
 * every change; files are sent when a client asks for them.
 */
public final class PlacementService {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");
	private static final int MAX_PLACEMENTS = 2_000;
	private static final int MAX_NAME_LENGTH = 64;
	private static final Set<String> ROTATIONS = Set.of("NONE", "CLOCKWISE_90", "CLOCKWISE_180", "COUNTERCLOCKWISE_90");
	private static final Set<String> MIRRORS = Set.of("NONE", "LEFT_RIGHT", "FRONT_BACK");

	private final Path folder;
	private final Path filesFolder;
	private final Path listFile;
	private final List<SharedPlacement> placements = new ArrayList<>();
	private final Map<UUID, Upload> uploads = new HashMap<>();
	private MinecraftServer server;

	private static final class Upload {
		final String sha256;
		final byte[][] parts;
		int received;
		long bytes;

		Upload(String sha256, int total) {
			this.sha256 = sha256;
			this.parts = new byte[total][];
		}
	}

	public PlacementService(Path folder) {
		this.folder = folder;
		this.filesFolder = folder.resolve("files");
		this.listFile = folder.resolve("placements.json");
	}

	/** Loads the list, imports Syncmatica once and registers the network handlers. */
	public void start(MinecraftServer server) {
		this.server = server;
		load();
		new SyncmaticaImport(this).runOnce(server);
		ServerPlayNetworking.registerGlobalReceiver(Payloads.UploadPart.TYPE, (payload, context) -> onUpload(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.PlacementOp.TYPE, (payload, context) -> onOp(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.FileRequest.TYPE, (payload, context) -> onFileRequest(context.player(), payload));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) -> uploads.remove(handler.getPlayer().getUUID()));
	}

	public Path folder() {
		return folder;
	}

	public synchronized List<SharedPlacement> list() {
		List<SharedPlacement> copy = new ArrayList<>();
		for (SharedPlacement p : placements) {
			copy.add(p.copy());
		}
		return copy;
	}

	/** Sends the current list to one player with Mirrormatica. */
	public void sendList(ServerPlayer player) {
		if (ClientNet.hasMod(player)) {
			ServerPlayNetworking.send(player, new Payloads.PlacementList(Payloads.pack(LibraryData.GSON.toJson(list()))));
		}
	}

	private void broadcast() {
		if (server == null) {
			return;
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			sendList(player);
		}
	}

	// ------------------------------------------------------------------ operations

	/** Adds a placement for a file that is already stored. Used by uploads and the Syncmatica import. */
	public synchronized SharedPlacement add(SharedPlacement placement) {
		placement.id = UUID.randomUUID().toString();
		placement.created = System.currentTimeMillis();
		placement.modified = placement.created;
		placements.add(placement);
		save();
		return placement;
	}

	/** Stores file bytes under their hash; returns the hash. */
	public String storeFile(byte[] data) throws IOException {
		String sha = Hashing.sha256(data);
		Path target = filesFolder.resolve(sha + ".litematic");
		if (!Files.exists(target)) {
			Files.createDirectories(filesFolder);
			Path tmp = filesFolder.resolve(sha + ".tmp");
			Files.write(tmp, data);
			Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		return sha;
	}

	public boolean hasFile(String sha) {
		return Hashing.isSha256(sha) && Files.exists(filesFolder.resolve(sha + ".litematic"));
	}

	/** Removes a placement if the player may do so. Returns a message for the player. */
	public synchronized Component remove(String idOrName, PlayerRef who) {
		SharedPlacement target = find(idOrName);
		if (target == null) {
			return Component.literal("No shared placement \"" + idOrName + "\".").withStyle(ChatFormatting.RED);
		}
		if (!who.admin() && !target.ownerUuid.equals(who.uuid())) {
			return Component.literal("Only " + target.owner + " or an admin can remove \"" + target.name + "\".").withStyle(ChatFormatting.RED);
		}
		placements.remove(target);
		deleteFileIfUnused(target.sha256);
		save();
		broadcast();
		return Component.literal("Removed shared placement \"" + target.name + "\".").withStyle(ChatFormatting.GREEN);
	}

	public synchronized SharedPlacement find(String idOrName) {
		for (SharedPlacement p : placements) {
			if (p.id.equals(idOrName)) {
				return p;
			}
		}
		for (SharedPlacement p : placements) {
			if (p.name.equalsIgnoreCase(idOrName)) {
				return p;
			}
		}
		return null;
	}

	// ------------------------------------------------------------------ network handlers (server thread)

	private void onUpload(ServerPlayer player, Payloads.UploadPart part) {
		if (!Hashing.isSha256(part.sha256()) || part.total() <= 0
			|| (long) part.total() * Payloads.UPLOAD_PART_BYTES > Payloads.MAX_FILE_BYTES + Payloads.UPLOAD_PART_BYTES
			|| part.index() < 0 || part.index() >= part.total()) {
			uploads.remove(player.getUUID());
			return;
		}
		Upload upload = uploads.get(player.getUUID());
		if (upload == null || !upload.sha256.equals(part.sha256()) || upload.parts.length != part.total()) {
			upload = new Upload(part.sha256(), part.total());
			uploads.put(player.getUUID(), upload);
		}
		if (upload.parts[part.index()] == null) {
			upload.parts[part.index()] = part.data();
			upload.received++;
			upload.bytes += part.data().length;
		}
		if (upload.bytes > Payloads.MAX_FILE_BYTES) {
			uploads.remove(player.getUUID());
			player.sendSystemMessage(Component.literal("That schematic is too large to share (max 12 MB).").withStyle(ChatFormatting.RED));
			return;
		}
		if (upload.received == upload.parts.length) {
			uploads.remove(player.getUUID());
			byte[] data = new byte[(int) upload.bytes];
			int pos = 0;
			for (byte[] p : upload.parts) {
				System.arraycopy(p, 0, data, pos, p.length);
				pos += p.length;
			}
			try {
				String sha = storeFile(data);
				if (!sha.equals(upload.sha256)) {
					player.sendSystemMessage(Component.literal("Upload was damaged, please share again.").withStyle(ChatFormatting.RED));
				}
			} catch (IOException e) {
				LOGGER.error("Could not store uploaded schematic", e);
				player.sendSystemMessage(Component.literal("The server could not store the schematic.").withStyle(ChatFormatting.RED));
			}
		}
	}

	private void onOp(ServerPlayer player, Payloads.PlacementOp op) {
		PlayerRef who = PlayerRef.of(player);
		SharedPlacement incoming;
		try {
			incoming = LibraryData.GSON.fromJson(op.json(), SharedPlacement.class);
		} catch (RuntimeException e) {
			return;
		}
		if (incoming == null) {
			return;
		}
		switch (op.op()) {
			case "share" -> share(player, who, incoming);
			case "update" -> update(player, who, incoming);
			case "remove" -> player.sendSystemMessage(remove(incoming.id, who));
			default -> {
			}
		}
	}

	private synchronized void share(ServerPlayer player, PlayerRef who, SharedPlacement incoming) {
		if (!hasFile(incoming.sha256)) {
			player.sendSystemMessage(Component.literal("The schematic did not arrive on the server, please share again.").withStyle(ChatFormatting.RED));
			return;
		}
		if (placements.size() >= MAX_PLACEMENTS) {
			player.sendSystemMessage(Component.literal("Too many shared placements on this server.").withStyle(ChatFormatting.RED));
			return;
		}
		SharedPlacement p = sanitize(incoming);
		p.owner = who.name();
		p.ownerUuid = who.uuid();
		try {
			p.size = Files.size(filesFolder.resolve(p.sha256 + ".litematic"));
		} catch (IOException e) {
			p.size = 0;
		}
		add(p);
		broadcast();
		player.sendSystemMessage(Component.literal("Shared \"" + p.name + "\" with everyone on this server.").withStyle(ChatFormatting.GREEN));
		LOGGER.info("{} shared placement {} at {} {} {}", who.name(), p.name, p.origin[0], p.origin[1], p.origin[2]);
	}

	private synchronized void update(ServerPlayer player, PlayerRef who, SharedPlacement incoming) {
		SharedPlacement target = find(incoming.id);
		if (target == null) {
			return;
		}
		if (!who.admin() && !target.ownerUuid.equals(who.uuid())) {
			player.sendSystemMessage(Component.literal("Only " + target.owner + " or an admin can move \"" + target.name + "\".").withStyle(ChatFormatting.RED));
			sendList(player); // undo the local change
			return;
		}
		SharedPlacement clean = sanitize(incoming);
		target.name = clean.name;
		target.dimension = clean.dimension;
		target.origin = clean.origin;
		target.rotation = clean.rotation;
		target.mirror = clean.mirror;
		target.modified = System.currentTimeMillis();
		save();
		broadcast();
	}

	private void onFileRequest(ServerPlayer player, Payloads.FileRequest request) {
		if (!"placement".equals(request.kind()) || !hasFile(request.key())) {
			return;
		}
		SharedPlacement owner = null;
		synchronized (this) {
			for (SharedPlacement p : placements) {
				if (p.sha256.equals(request.key())) {
					owner = p;
					break;
				}
			}
		}
		if (owner == null) {
			return; // only files of current placements are handed out
		}
		try {
			byte[] data = Files.readAllBytes(filesFolder.resolve(request.key() + ".litematic"));
			ClientNet.sendFile(player, "placement", request.key(), owner.fileName, "shared", data);
		} catch (IOException e) {
			LOGGER.warn("Could not read shared schematic {}", request.key(), e);
		}
	}

	private static SharedPlacement sanitize(SharedPlacement in) {
		SharedPlacement p = in.copy();
		p.name = trim(p.name == null || p.name.isBlank() ? "Unnamed" : p.name, MAX_NAME_LENGTH);
		p.fileName = Hashing.safeFileName(p.fileName == null || p.fileName.isBlank() ? p.name + ".litematic" : p.fileName);
		if (!p.fileName.endsWith(".litematic")) {
			p.fileName += ".litematic";
		}
		if (p.dimension == null || !p.dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
			p.dimension = "minecraft:overworld";
		}
		if (p.origin == null || p.origin.length != 3) {
			p.origin = new int[3];
		}
		if (!ROTATIONS.contains(p.rotation)) {
			p.rotation = "NONE";
		}
		if (!MIRRORS.contains(p.mirror)) {
			p.mirror = "NONE";
		}
		return p;
	}

	private static String trim(String s, int max) {
		String t = s.strip();
		return t.length() > max ? t.substring(0, max) : t;
	}

	private void deleteFileIfUnused(String sha) {
		for (SharedPlacement p : placements) {
			if (p.sha256.equals(sha)) {
				return;
			}
		}
		try {
			Files.deleteIfExists(filesFolder.resolve(sha + ".litematic"));
		} catch (IOException e) {
			LOGGER.warn("Could not delete unused schematic {}", sha);
		}
	}

	// ------------------------------------------------------------------ storage

	private synchronized void load() {
		placements.clear();
		if (!Files.exists(listFile)) {
			return;
		}
		try (Reader reader = Files.newBufferedReader(listFile, StandardCharsets.UTF_8)) {
			JsonElement root = JsonParser.parseReader(reader);
			JsonArray array = root.isJsonObject() ? root.getAsJsonObject().getAsJsonArray("placements") : root.getAsJsonArray();
			List<SharedPlacement> loaded = LibraryData.GSON.fromJson(array, new TypeToken<List<SharedPlacement>>() {
			}.getType());
			if (loaded != null) {
				placements.addAll(loaded);
			}
		} catch (IOException | RuntimeException e) {
			LOGGER.error("Could not read {}; starting without shared placements", listFile, e);
		}
	}

	private synchronized void save() {
		try {
			Files.createDirectories(folder);
			JsonObject root = new JsonObject();
			root.add("placements", LibraryData.GSON.toJsonTree(placements));
			Path tmp = listFile.resolveSibling("placements.json.tmp");
			try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
				LibraryData.GSON.toJson(root, writer);
			}
			Files.move(tmp, listFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			LOGGER.error("Could not save {}", listFile, e);
		}
	}
}
