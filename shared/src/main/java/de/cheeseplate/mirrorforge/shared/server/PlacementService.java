package de.cheeseplate.mirrorforge.shared.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import de.cheeseplate.mirrorforge.shared.Hashing;
import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import de.cheeseplate.mirrorforge.shared.model.SharedPlacement;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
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
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared Litematica placements: the replacement for Syncmatica. Both servers show the same list.
 *
 * <p>The mirror keeps the list: {@code placements.json} and the schematic files under
 * {@code files/<sha256>.litematic}. Survival has a {@link Remote}: every change goes over
 * MirrorLink to the mirror, and survival asks for the list every two seconds and keeps a copy
 * (with the files players asked for), so shared placements still show while the mirror is down.
 * Placements survival had before (its own or from Syncmatica) are handed to the mirror once.
 *
 * <p>Players with Mirrormatica get the full list on join and after every change; files are sent
 * when a client asks for them.
 */
public final class PlacementService {
	/** Requests from survival to the mirror (sent as library requests over MirrorLink). */
	public static final String OP_LIST = "placement-list";
	public static final String OP_SHARE = "placement-share";
	public static final String OP_UPDATE = "placement-update";
	public static final String OP_REMOVE = "placement-remove";
	public static final String OP_FILE = "placement-file";
	/** Survival's shared material lists, for the mirror to show. */
	public static final String OP_MATERIALS = "placement-materials";
	private static final int POLL_TICKS = 40;

	/** Survival's way to the mirror. */
	public interface Remote {
		boolean connected();

		CompletableFuture<Answer> request(String op, String json, byte[] data);
	}

	public record Answer(String json, byte[] data) {
	}

	public static boolean isRemoteOp(String op) {
		return op != null && op.startsWith("placement-");
	}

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
	/** Survival only: the mirror, which keeps the list. */
	private final Remote remote;
	/** Mirror: changes with every change of the list; starts new after a restart. */
	private long revision = System.currentTimeMillis();
	/** Survival: revision of the copy we have. */
	private long mirrorRevision = -1;
	/** Survival: placements of its own that the mirror does not have yet. */
	private final List<SharedPlacement> toMirror = new ArrayList<>();
	private final Path toMirrorFile;
	private boolean polling;
	private boolean pollAgain;
	private int ticks;
	/** Mirror only: its copy of the material lists. */
	private MaterialViews materials;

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

	/** The mirror's service, which keeps the list. */
	public PlacementService(Path folder) {
		this(folder, null);
	}

	/** Survival's service: {@code remote} reaches the mirror. */
	public PlacementService(Path folder, Remote remote) {
		this.folder = folder;
		this.filesFolder = folder.resolve("files");
		this.listFile = folder.resolve("placements.json");
		this.toMirrorFile = folder.resolve("to-mirror.json");
		this.remote = remote;
	}

	/** Loads the list, imports Syncmatica once and registers the network handlers. */
	public void start(MinecraftServer server) {
		this.server = server;
		load();
		if (remote != null) {
			loadToMirror();
			ServerTickEvents.END_SERVER_TICK.register(s -> {
				if (++ticks % POLL_TICKS == 0) {
					poll();
				}
			});
		}
		new SyncmaticaImport(this).runOnce(server);
		ServerPlayNetworking.registerGlobalReceiver(Payloads.UploadPart.TYPE, (payload, context) -> onUpload(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.PlacementOp.TYPE, (payload, context) -> onOp(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.FileRequest.TYPE, (payload, context) -> onFileRequest(context.player(), payload));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) -> uploads.remove(handler.getPlayer().getUUID()));
	}

	public Path folder() {
		return folder;
	}

	/** Mirror: where the material lists from survival go. */
	public void setMaterials(MaterialViews materials) {
		this.materials = materials;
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

	/** Sends the list to everyone; safe from any thread. */
	private void broadcast() {
		if (server == null) {
			return;
		}
		server.execute(() -> {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				sendList(player);
			}
		});
	}

	// ------------------------------------------------------------------ operations

	/**
	 * Adds a placement for a file that is already stored. Used by uploads and the Syncmatica
	 * import; on survival it is handed to the mirror.
	 */
	public synchronized SharedPlacement add(SharedPlacement placement) {
		placement.id = UUID.randomUUID().toString();
		placement.created = System.currentTimeMillis();
		placement.modified = placement.created;
		if (remote != null) {
			toMirror.add(placement);
			saveToMirror();
			return placement;
		}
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

	/** Removes a placement for everyone. Returns a message for the player. */
	public synchronized Component remove(String idOrName, PlayerRef who) {
		SharedPlacement target = find(idOrName);
		if (target == null) {
			return Component.literal("No shared placement \"" + idOrName + "\".").withStyle(ChatFormatting.RED);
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
			case "remove" -> {
				if (remote != null) {
					forward(player, OP_REMOVE, incoming, new byte[0]);
				} else {
					player.sendSystemMessage(remove(incoming.id, who));
				}
			}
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
		if (remote != null) {
			try {
				forward(player, OP_SHARE, p, Files.readAllBytes(filesFolder.resolve(p.sha256 + ".litematic")));
			} catch (IOException e) {
				player.sendSystemMessage(Component.literal("The server could not read the schematic.").withStyle(ChatFormatting.RED));
			}
			return;
		}
		add(p);
		broadcast();
		player.sendSystemMessage(Component.literal("Shared \"" + p.name + "\" with everyone on both servers.").withStyle(ChatFormatting.GREEN));
		LOGGER.info("{} shared placement {} at {} {} {}", who.name(), p.name, p.origin[0], p.origin[1], p.origin[2]);
	}

	private synchronized void update(ServerPlayer player, PlayerRef who, SharedPlacement incoming) {
		if (remote != null) {
			forward(player, OP_UPDATE, sanitize(incoming), new byte[0]);
			return;
		}
		applyUpdate(incoming);
	}

	private synchronized boolean applyUpdate(SharedPlacement incoming) {
		SharedPlacement target = find(incoming.id);
		if (target == null) {
			return false;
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
		return true;
	}

	private void onFileRequest(ServerPlayer player, Payloads.FileRequest request) {
		if (!"placement".equals(request.kind()) || !Hashing.isSha256(request.key())) {
			return;
		}
		if (!hasFile(request.key())) {
			if (remote != null && remote.connected() && isListed(request.key())) {
				fetchFromMirror(player, request);
			}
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

	private synchronized boolean isListed(String sha) {
		for (SharedPlacement p : placements) {
			if (p.sha256.equals(sha)) {
				return true;
			}
		}
		return false;
	}

	// ------------------------------------------------------------------ survival: talking to the mirror

	/** Sends a change of a player to the mirror and tells the player the answer. */
	private void forward(ServerPlayer player, String op, SharedPlacement placement, byte[] data) {
		if (!remote.connected()) {
			player.sendSystemMessage(Component.literal("The mirror is not connected, so shared placements cannot be changed right now.")
				.withStyle(ChatFormatting.RED));
			return;
		}
		JsonObject o = new JsonObject();
		o.add("placement", LibraryData.GSON.toJsonTree(placement));
		remote.request(op, o.toString(), data).whenComplete((answer, error) -> server.execute(() -> {
			String text = error != null || answer == null ? "!The mirror did not answer. Try again in a moment." : LibraryWire.readMessage(answer.json());
			if (!text.isEmpty() && !player.hasDisconnected()) {
				boolean failed = text.startsWith("!");
				player.sendSystemMessage(Component.literal(failed ? text.substring(1) : text)
					.withStyle(failed ? ChatFormatting.RED : ChatFormatting.GREEN));
			}
			pollAgain = true;
			poll();
		}));
	}

	/** Asks the mirror for its list (or hands over survival's own placements first). Server thread. */
	private void poll() {
		if (remote == null || polling || !remote.connected()) {
			return;
		}
		pollAgain = false;
		polling = true;
		SharedPlacement next;
		synchronized (this) {
			next = toMirror.isEmpty() ? null : toMirror.get(0);
		}
		if (next != null) {
			handOver(next);
			return;
		}
		JsonObject q = new JsonObject();
		q.addProperty("revision", mirrorRevision);
		remote.request(OP_LIST, q.toString(), new byte[0]).whenComplete((answer, error) -> server.execute(() -> {
			polling = false;
			if (error == null && answer != null) {
				takeList(answer.json());
			}
			if (pollAgain) {
				poll();
			}
		}));
	}

	/** Gives one placement survival had before to the mirror. */
	private void handOver(SharedPlacement p) {
		byte[] data;
		try {
			data = Files.readAllBytes(filesFolder.resolve(p.sha256 + ".litematic"));
		} catch (IOException e) {
			LOGGER.warn("Shared placement {} has no file, it is not handed to the mirror", p.name);
			doneHandingOver(p);
			polling = false;
			return;
		}
		JsonObject o = new JsonObject();
		o.add("placement", LibraryData.GSON.toJsonTree(p));
		remote.request(OP_SHARE, o.toString(), data).whenComplete((answer, error) -> server.execute(() -> {
			polling = false;
			if (error == null && answer != null) {
				String text = LibraryWire.readMessage(answer.json());
				if (text.startsWith("!")) {
					LOGGER.warn("The mirror did not take shared placement {}: {}", p.name, text.substring(1));
				}
				doneHandingOver(p);
				mirrorRevision = -1;
				poll();
			}
		}));
	}

	private synchronized void doneHandingOver(SharedPlacement p) {
		toMirror.remove(p);
		saveToMirror();
		if (toMirror.isEmpty()) {
			LOGGER.info("All shared placements of this server are now kept by the mirror");
		}
	}

	/** Takes the mirror's list if it changed. */
	private void takeList(String json) {
		JsonObject o;
		try {
			o = JsonParser.parseString(json).getAsJsonObject();
		} catch (RuntimeException e) {
			return;
		}
		if (o.has("error") || !o.has("revision")) {
			return;
		}
		long rev = o.get("revision").getAsLong();
		if (!o.has("placements")) {
			mirrorRevision = rev;
			return;
		}
		List<SharedPlacement> list = LibraryData.GSON.fromJson(o.get("placements"), new TypeToken<List<SharedPlacement>>() {
		}.getType());
		if (list == null) {
			return;
		}
		synchronized (this) {
			Set<String> before = new java.util.HashSet<>();
			placements.forEach(p -> before.add(p.sha256));
			placements.clear();
			placements.addAll(list);
			mirrorRevision = rev;
			save();
			for (String sha : before) {
				deleteFileIfUnused(sha);
			}
		}
		broadcast();
	}

	/** Gets a file from the mirror, keeps a copy and sends it to the player. */
	private void fetchFromMirror(ServerPlayer player, Payloads.FileRequest request) {
		JsonObject q = new JsonObject();
		q.addProperty("sha256", request.key());
		remote.request(OP_FILE, q.toString(), new byte[0]).whenComplete((answer, error) -> server.execute(() -> {
			if (error != null || answer == null || answer.data().length == 0) {
				return;
			}
			try {
				if (storeFile(answer.data()).equals(request.key()) && !player.hasDisconnected()) {
					onFileRequest(player, request);
				}
			} catch (IOException e) {
				LOGGER.warn("Could not keep shared schematic {}", request.key(), e);
			}
		}));
	}

	// ------------------------------------------------------------------ mirror: answering survival

	/** Answers a request from survival. Runs on the link thread. */
	public Answer answerRemote(String op, String json, byte[] data) {
		JsonObject o;
		try {
			o = JsonParser.parseString(json).getAsJsonObject();
		} catch (RuntimeException e) {
			return new Answer(LibraryWire.error("Bad request."), new byte[0]);
		}
		return switch (op) {
			case OP_LIST -> listAnswer(o.has("revision") ? o.get("revision").getAsLong() : -1);
			case OP_SHARE -> new Answer(shareFromSurvival(readPlacement(o), data), new byte[0]);
			case OP_UPDATE -> {
				SharedPlacement p = readPlacement(o);
				if (p != null) {
					applyUpdate(p);
				}
				yield new Answer(LibraryWire.message(""), new byte[0]);
			}
			case OP_REMOVE -> {
				SharedPlacement p = readPlacement(o);
				Component text = p == null ? Component.literal("Bad request.") : remove(p.id, null);
				yield new Answer(LibraryWire.message(text.getString()), new byte[0]);
			}
			case OP_FILE -> fileAnswer(o.has("sha256") ? o.get("sha256").getAsString() : "");
			case OP_MATERIALS -> {
				if (materials == null) {
					yield new Answer(LibraryWire.error("No material lists here."), new byte[0]);
				}
				materials.takeFromSurvival(o);
				yield new Answer(LibraryWire.message(""), new byte[0]);
			}
			default -> new Answer(LibraryWire.error("Unknown request " + op), new byte[0]);
		};
	}

	private synchronized Answer listAnswer(long known) {
		JsonObject a = new JsonObject();
		a.addProperty("revision", revision);
		if (known != revision) {
			a.add("placements", LibraryData.GSON.toJsonTree(placements));
		}
		return new Answer(a.toString(), new byte[0]);
	}

	private synchronized String shareFromSurvival(SharedPlacement incoming, byte[] data) {
		if (incoming == null) {
			return LibraryWire.error("Bad request.");
		}
		if (data.length == 0 || data.length > Payloads.MAX_FILE_BYTES) {
			return LibraryWire.error("That schematic is too large to share (max 12 MB).");
		}
		SharedPlacement p = sanitize(incoming);
		for (SharedPlacement other : placements) {
			if (other.sha256.equals(p.sha256) && other.dimension.equals(p.dimension) && java.util.Arrays.equals(other.origin, p.origin)
				&& other.rotation.equals(p.rotation) && other.mirror.equals(p.mirror)) {
				return LibraryWire.message("\"" + other.name + "\" is already shared.");
			}
		}
		if (placements.size() >= MAX_PLACEMENTS) {
			return LibraryWire.error("Too many shared placements.");
		}
		try {
			if (!storeFile(data).equals(p.sha256)) {
				return LibraryWire.error("Upload was damaged, please share again.");
			}
		} catch (IOException e) {
			LOGGER.error("Could not store a schematic from survival", e);
			return LibraryWire.error("The mirror could not store the schematic.");
		}
		p.size = data.length;
		long created = p.created;
		add(p);
		if (created > 0) {
			p.created = created; // handed over from survival: keep its age
		}
		broadcast();
		LOGGER.info("{} shared placement {} from survival", p.owner, p.name);
		return LibraryWire.message("Shared \"" + p.name + "\" with everyone on both servers.");
	}

	private synchronized Answer fileAnswer(String sha) {
		if (!hasFile(sha) || !isListed(sha)) {
			return new Answer(LibraryWire.error("No such file."), new byte[0]);
		}
		try {
			return new Answer("{}", Files.readAllBytes(filesFolder.resolve(sha + ".litematic")));
		} catch (IOException e) {
			return new Answer(LibraryWire.error("The file is missing on the mirror."), new byte[0]);
		}
	}

	private static SharedPlacement readPlacement(JsonObject o) {
		try {
			return o.has("placement") ? LibraryData.GSON.fromJson(o.get("placement"), SharedPlacement.class) : null;
		} catch (RuntimeException e) {
			return null;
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
		for (SharedPlacement p : toMirror) {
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
			boolean fromMirror = root.isJsonObject() && root.getAsJsonObject().has("fromMirror");
			if (loaded != null) {
				if (remote != null && !fromMirror) {
					// Survival's own list from before both servers shared one: the mirror takes it over.
					toMirror.addAll(loaded);
				} else {
					placements.addAll(loaded);
				}
			}
		} catch (IOException | RuntimeException e) {
			LOGGER.error("Could not read {}; starting without shared placements", listFile, e);
		}
	}

	private void loadToMirror() {
		if (Files.exists(toMirrorFile)) {
			try (Reader reader = Files.newBufferedReader(toMirrorFile, StandardCharsets.UTF_8)) {
				List<SharedPlacement> loaded = LibraryData.GSON.fromJson(reader, new TypeToken<List<SharedPlacement>>() {
				}.getType());
				if (loaded != null) {
					toMirror.addAll(loaded);
				}
			} catch (IOException | RuntimeException e) {
				LOGGER.error("Could not read {}", toMirrorFile, e);
			}
		}
		if (!toMirror.isEmpty()) {
			LOGGER.info("{} shared placements of this server are handed to the mirror once it is connected", toMirror.size());
			saveToMirror();
			save();
		}
	}

	private synchronized void saveToMirror() {
		try {
			Files.createDirectories(folder);
			if (toMirror.isEmpty()) {
				Files.deleteIfExists(toMirrorFile);
				return;
			}
			Path tmp = toMirrorFile.resolveSibling("to-mirror.json.tmp");
			try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
				LibraryData.GSON.toJson(toMirror, writer);
			}
			Files.move(tmp, toMirrorFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			LOGGER.error("Could not save {}", toMirrorFile, e);
		}
	}

	private synchronized void save() {
		try {
			Files.createDirectories(folder);
			revision++;
			JsonObject root = new JsonObject();
			if (remote != null) {
				root.addProperty("fromMirror", true);
			}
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
