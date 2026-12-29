package de.cheeseplate.mirrorforge.shared.net;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Network payloads between the server mods (MirrorLink, MirrorForge) and the client mod
 * (Mirrormatica). Both sides call {@link #register()} once during initialisation.
 *
 * <p>Larger data (lists, menus) travels as gzip-compressed JSON. Files travel in parts:
 * client to server at most {@link #UPLOAD_PART_BYTES} per packet (the vanilla limit for
 * client packets is 32 KiB), server to client at most {@link #DOWNLOAD_PART_BYTES}.
 */
public final class Payloads {
	private Payloads() {
	}

	public static final String NAMESPACE = "mirrorforge";
	/** Bumped when payloads change incompatibly. */
	public static final int PROTOCOL = 1;
	public static final int UPLOAD_PART_BYTES = 30_000;
	public static final int DOWNLOAD_PART_BYTES = 512 * 1024;
	/** Largest schematic file that can be shared or downloaded. */
	public static final int MAX_FILE_BYTES = 12 * 1024 * 1024;

	public static final String ROLE_MIRROR = "mirror";
	public static final String ROLE_SURVIVAL = "survival";

	private static boolean registered;

	public static synchronized void register() {
		if (registered) {
			return;
		}
		registered = true;
		PayloadTypeRegistry.clientboundPlay().register(ServerHello.TYPE, ServerHello.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(ClientHello.TYPE, ClientHello.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(PlacementList.TYPE, PlacementList.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(PlacementOp.TYPE, PlacementOp.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(UploadPart.TYPE, UploadPart.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(FileRequest.TYPE, FileRequest.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(FilePart.TYPE, FilePart.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(LibraryPayload.TYPE, LibraryPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(LibraryRequest.TYPE, LibraryRequest.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(ZoneEditPayload.TYPE, ZoneEditPayload.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(LibraryAction.TYPE, LibraryAction.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Materials.TYPE, Materials.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(MaterialOp.TYPE, MaterialOp.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ChestMark.TYPE, ChestMark.CODEC);
	}

	private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> typeOf(String path) {
		return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(NAMESPACE, path));
	}

	// ------------------------------------------------------------------ payloads

	/** Server to client after joining: which server this is. */
	public record ServerHello(String role, int protocol) implements CustomPacketPayload {
		public static final Type<ServerHello> TYPE = typeOf("server_hello");
		public static final StreamCodec<FriendlyByteBuf, ServerHello> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeUtf(p.role);
				buf.writeVarInt(p.protocol);
			},
			buf -> new ServerHello(buf.readUtf(), buf.readVarInt()));

		@Override
		public Type<ServerHello> type() {
			return TYPE;
		}
	}

	/** Client to server: Mirrormatica is installed. */
	public record ClientHello(int protocol, String version) implements CustomPacketPayload {
		public static final Type<ClientHello> TYPE = typeOf("client_hello");
		public static final StreamCodec<FriendlyByteBuf, ClientHello> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeVarInt(p.protocol);
				buf.writeUtf(p.version);
			},
			buf -> new ClientHello(buf.readVarInt(), buf.readUtf()));

		@Override
		public Type<ClientHello> type() {
			return TYPE;
		}
	}

	/** Server to client: the complete list of shared placements (JSON array, gzip). */
	public record PlacementList(byte[] json) implements CustomPacketPayload {
		public static final Type<PlacementList> TYPE = typeOf("placements");
		public static final StreamCodec<FriendlyByteBuf, PlacementList> CODEC = StreamCodec.of(
			(buf, p) -> buf.writeByteArray(p.json),
			buf -> new PlacementList(buf.readByteArray(4 * 1024 * 1024)));

		@Override
		public Type<PlacementList> type() {
			return TYPE;
		}
	}

	/**
	 * Client to server: share, update or remove a placement.
	 *
	 * @param op   {@code share}, {@code update} or {@code remove}
	 * @param json the {@code SharedPlacement} (for remove only the id matters)
	 */
	public record PlacementOp(String op, String json) implements CustomPacketPayload {
		public static final Type<PlacementOp> TYPE = typeOf("placement_op");
		public static final StreamCodec<FriendlyByteBuf, PlacementOp> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeUtf(p.op);
				buf.writeUtf(p.json, 16_000);
			},
			buf -> new PlacementOp(buf.readUtf(), buf.readUtf(16_000)));

		@Override
		public Type<PlacementOp> type() {
			return TYPE;
		}
	}

	/** Client to server: one part of a file the client wants to share. */
	public record UploadPart(String sha256, int index, int total, byte[] data) implements CustomPacketPayload {
		public static final Type<UploadPart> TYPE = typeOf("upload");
		public static final StreamCodec<FriendlyByteBuf, UploadPart> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeUtf(p.sha256);
				buf.writeVarInt(p.index);
				buf.writeVarInt(p.total);
				buf.writeByteArray(p.data);
			},
			buf -> new UploadPart(buf.readUtf(), buf.readVarInt(), buf.readVarInt(), buf.readByteArray(UPLOAD_PART_BYTES)));

		@Override
		public Type<UploadPart> type() {
			return TYPE;
		}
	}

	/** Client to server: send me this file. Kind {@code placement}, key = SHA-256. */
	public record FileRequest(String kind, String key) implements CustomPacketPayload {
		public static final Type<FileRequest> TYPE = typeOf("file_request");
		public static final StreamCodec<FriendlyByteBuf, FileRequest> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeUtf(p.kind);
				buf.writeUtf(p.key);
			},
			buf -> new FileRequest(buf.readUtf(), buf.readUtf()));

		@Override
		public Type<FileRequest> type() {
			return TYPE;
		}
	}

	/**
	 * Server to client: one part of a file.
	 *
	 * @param kind     {@code placement} or {@code library}
	 * @param key      SHA-256 of the whole file
	 * @param fileName suggested file name
	 * @param folder   sub folder below {@code schematics/MirrorForge/}, e.g. the project name
	 */
	public record FilePart(String kind, String key, String fileName, String folder, int index, int total, byte[] data)
		implements CustomPacketPayload {
		public static final Type<FilePart> TYPE = typeOf("file_part");
		public static final StreamCodec<FriendlyByteBuf, FilePart> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeUtf(p.kind);
				buf.writeUtf(p.key);
				buf.writeUtf(p.fileName);
				buf.writeUtf(p.folder);
				buf.writeVarInt(p.index);
				buf.writeVarInt(p.total);
				buf.writeByteArray(p.data);
			},
			buf -> new FilePart(buf.readUtf(), buf.readUtf(), buf.readUtf(), buf.readUtf(), buf.readVarInt(), buf.readVarInt(),
				buf.readByteArray(DOWNLOAD_PART_BYTES)));

		@Override
		public Type<FilePart> type() {
			return TYPE;
		}
	}

	/** Server to client: library menu data (gzip JSON of {@code LibraryData}); {@code open} opens the menu. */
	public record LibraryPayload(boolean open, byte[] json) implements CustomPacketPayload {
		public static final Type<LibraryPayload> TYPE = typeOf("library");
		public static final StreamCodec<FriendlyByteBuf, LibraryPayload> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeBoolean(p.open);
				buf.writeByteArray(p.json);
			},
			buf -> new LibraryPayload(buf.readBoolean(), buf.readByteArray(4 * 1024 * 1024)));

		@Override
		public Type<LibraryPayload> type() {
			return TYPE;
		}
	}

	/** Client to server: please send fresh library data (without opening the menu again). */
	public record LibraryRequest() implements CustomPacketPayload {
		public static final Type<LibraryRequest> TYPE = typeOf("library_request");
		public static final StreamCodec<FriendlyByteBuf, LibraryRequest> CODEC = StreamCodec.unit(new LibraryRequest());

		@Override
		public Type<LibraryRequest> type() {
			return TYPE;
		}
	}

	/**
	 * Client to server (mirror only): zone changes from the menu.
	 *
	 * @param op   {@code create} (json = {@code ZoneEdit}, fails if the name exists), {@code save}
	 *             (create or replace box and parts of the zone), {@code snapshot} (save the current build
	 *             for survival, json = the zone name) or {@code delete} (json = the zone name)
	 */
	public record ZoneEditPayload(String op, String json) implements CustomPacketPayload {
		public static final Type<ZoneEditPayload> TYPE = typeOf("zone_edit");
		public static final StreamCodec<FriendlyByteBuf, ZoneEditPayload> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeUtf(p.op);
				buf.writeUtf(p.json, 16_000);
			},
			buf -> new ZoneEditPayload(buf.readUtf(), buf.readUtf(16_000)));

		@Override
		public Type<ZoneEditPayload> type() {
			return TYPE;
		}
	}

	/**
	 * Client to server (both servers): {@code show} (download and place) or {@code download} (only
	 * save the file); json = {@code {"project", "version", "part"}}.
	 */
	public record LibraryAction(String op, String json) implements CustomPacketPayload {
		public static final Type<LibraryAction> TYPE = typeOf("library_action");
		public static final StreamCodec<FriendlyByteBuf, LibraryAction> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeUtf(p.op);
				buf.writeUtf(p.json, 4000);
			},
			buf -> new LibraryAction(buf.readUtf(), buf.readUtf(4000)));

		@Override
		public Type<LibraryAction> type() {
			return TYPE;
		}
	}

	/**
	 * Server to client: the shared material list of one placement (gzip JSON of {@code
	 * MaterialView}); no data means it is not synced (anymore). Sent once without a placement on
	 * join, so the client knows that this server has material lists.
	 */
	public record Materials(String placementId, byte[] json) implements CustomPacketPayload {
		public static final Type<Materials> TYPE = typeOf("materials");
		public static final StreamCodec<FriendlyByteBuf, Materials> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeUtf(p.placementId);
				buf.writeByteArray(p.json);
			},
			buf -> new Materials(buf.readUtf(), buf.readByteArray(4 * 1024 * 1024)));

		@Override
		public Type<Materials> type() {
			return TYPE;
		}
	}

	/**
	 * Client to server (survival only): change a shared material list.
	 *
	 * @param op   {@code sync} (turn it on or off), {@code count} (new counts), {@code hand} (allow
	 *             ticks by hand), {@code done} (tick one item), {@code chest} (mark the open container
	 *             for this placement, or for none) or {@code chest-ask} (only answer with the mark)
	 * @param data gzip JSON of {@link MaterialEdit}
	 */
	public record MaterialOp(String op, String placementId, byte[] data) implements CustomPacketPayload {
		public static final Type<MaterialOp> TYPE = typeOf("material_op");
		public static final StreamCodec<FriendlyByteBuf, MaterialOp> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeUtf(p.op);
				buf.writeUtf(p.placementId);
				buf.writeByteArray(p.data);
			},
			buf -> new MaterialOp(buf.readUtf(), buf.readUtf(), buf.readByteArray(UPLOAD_PART_BYTES)));

		@Override
		public Type<MaterialOp> type() {
			return TYPE;
		}
	}

	/** Details of a {@link MaterialOp}. */
	public static final class MaterialEdit {
		public boolean on;
		public String item = "";
		/** For {@code count}: item id -> total, missing, mismatched. */
		public java.util.Map<String, int[]> counts = new java.util.LinkedHashMap<>();
	}

	/** Server to client: which placement the open container is marked for, empty = none. */
	public record ChestMark(int containerId, String placementId) implements CustomPacketPayload {
		public static final Type<ChestMark> TYPE = typeOf("chest_mark");
		public static final StreamCodec<FriendlyByteBuf, ChestMark> CODEC = StreamCodec.of(
			(buf, p) -> {
				buf.writeVarInt(p.containerId);
				buf.writeUtf(p.placementId);
			},
			buf -> new ChestMark(buf.readVarInt(), buf.readUtf()));

		@Override
		public Type<ChestMark> type() {
			return TYPE;
		}
	}

	/** What a {@link LibraryAction} asks for. */
	public static final class FileWish {
		public String project = "";
		public int version;
		public String part = "";
	}

	// ------------------------------------------------------------------ helpers

	public static byte[] pack(String text) {
		try {
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
				gzip.write(text.getBytes(StandardCharsets.UTF_8));
			}
			return bytes.toByteArray();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	public static String unpack(byte[] data) {
		try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(data))) {
			return new String(gzip.readNBytes(16 * 1024 * 1024), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
