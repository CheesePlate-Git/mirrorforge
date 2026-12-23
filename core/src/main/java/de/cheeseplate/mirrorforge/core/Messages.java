package de.cheeseplate.mirrorforge.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/** Encoding and decoding of session message payloads. */
public final class Messages {
	private Messages() {
	}

	/**
	 * One chunk record sent from survival to the mirror.
	 *
	 * @param id   sender-chosen id, echoed back in the {@link Ack}
	 * @param key  which record this is
	 * @param data compressed NBT as stored by Minecraft, or {@code null} if the record was deleted
	 */
	public record ChunkData(long id, ChunkKey key, byte[] data) {
		public byte[] encode() {
			return write(out -> {
				out.writeLong(id);
				out.writeUTF(key.dimension());
				out.writeByte(key.kind().id);
				out.writeInt(key.x());
				out.writeInt(key.z());
				if (data == null) {
					out.writeInt(-1);
				} else {
					out.writeInt(data.length);
					out.write(data);
				}
			});
		}

		public static ChunkData decode(byte[] payload) throws IOException {
			DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
			long id = in.readLong();
			String dimension = in.readUTF();
			ChunkKey.Kind kind = ChunkKey.Kind.byId(in.readByte());
			int x = in.readInt();
			int z = in.readInt();
			int length = in.readInt();
			byte[] data = null;
			if (length >= 0) {
				data = in.readNBytes(length);
				if (data.length != length) {
					throw new IOException("chunk payload truncated");
				}
			}
			return new ChunkData(id, new ChunkKey(dimension, kind, x, z), data);
		}
	}

	/** Confirms that the mirror stored a chunk record durably. */
	public record Ack(long id) {
		public byte[] encode() {
			return write(out -> out.writeLong(id));
		}

		public static Ack decode(byte[] payload) throws IOException {
			return new Ack(new DataInputStream(new ByteArrayInputStream(payload)).readLong());
		}
	}

	/** Keep-alive; the timestamp is echoed back in the PONG to measure the round trip. */
	public record Ping(long timestamp) {
		public byte[] encode() {
			return write(out -> out.writeLong(timestamp));
		}

		public static Ping decode(byte[] payload) throws IOException {
			return new Ping(new DataInputStream(new ByteArrayInputStream(payload)).readLong());
		}
	}

	/** Mirror asks survival to send these chunk records (they arrive as normal CHUNK frames). */
	public record ChunkRequest(java.util.List<ChunkKey> keys) {
		public static final int MAX_KEYS = 4096;

		public byte[] encode() {
			return write(out -> {
				out.writeInt(keys.size());
				for (ChunkKey key : keys) {
					out.writeUTF(key.serialize());
				}
			});
		}

		public static ChunkRequest decode(byte[] payload) throws IOException {
			DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
			int count = in.readInt();
			if (count < 0 || count > MAX_KEYS) {
				throw new IOException("invalid chunk request size " + count);
			}
			java.util.List<ChunkKey> keys = new java.util.ArrayList<>(count);
			for (int i = 0; i < count; i++) {
				try {
					keys.add(ChunkKey.parse(in.readUTF()));
				} catch (IllegalArgumentException e) {
					throw new IOException("invalid chunk key in request", e);
				}
			}
			return new ChunkRequest(keys);
		}
	}

	/**
	 * Library request from survival, or the mirror's answer.
	 *
	 * @param id   chosen by survival, echoed in the answer
	 * @param op   operation (request) or empty (answer)
	 * @param json arguments or result as JSON
	 * @param data file contents for downloads, otherwise empty
	 */
	public record LibraryMessage(long id, String op, String json, byte[] data) {
		public byte[] encode() {
			return write(out -> {
				out.writeLong(id);
				out.writeUTF(op);
				byte[] text = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
				out.writeInt(text.length);
				out.write(text);
				out.writeInt(data.length);
				out.write(data);
			});
		}

		public static LibraryMessage decode(byte[] payload) throws IOException {
			DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
			long id = in.readLong();
			String op = in.readUTF();
			int textLength = in.readInt();
			if (textLength < 0 || textLength > payload.length) {
				throw new IOException("invalid library message");
			}
			String json = new String(in.readNBytes(textLength), java.nio.charset.StandardCharsets.UTF_8);
			int dataLength = in.readInt();
			if (dataLength < 0 || dataLength > payload.length) {
				throw new IOException("invalid library message");
			}
			byte[] data = in.readNBytes(dataLength);
			return new LibraryMessage(id, op, json, data);
		}
	}

	/**
	 * A chat line shared between the servers.
	 *
	 * @param kind   {@link #CHAT} (a player wrote something), {@link #EVENT} (joins, deaths, …,
	 *               already worded in {@code text}) or {@link #DISCORD} (written in Discord)
	 * @param server name of the server it happened on ("Survival", "Mirror", "Discord")
	 * @param color  color of the server's tag, a Minecraft color name like "green"
	 * @param name   player name, empty for events
	 * @param uuid   player uuid as text, empty if unknown
	 * @param text   the message
	 */
	public record ChatLine(byte kind, String server, String color, String name, String uuid, String text) {
		public static final byte CHAT = 0;
		public static final byte EVENT = 1;
		public static final byte DISCORD = 2;
		/** Longest text sent over the link; writeUTF allows 65535 bytes. */
		public static final int MAX_TEXT = 4000;

		public byte[] encode() {
			return write(out -> {
				out.writeByte(kind);
				out.writeUTF(server);
				out.writeUTF(color);
				out.writeUTF(name);
				out.writeUTF(uuid);
				out.writeUTF(text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text);
			});
		}

		public static ChatLine decode(byte[] payload) throws IOException {
			DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
			return new ChatLine(in.readByte(), in.readUTF(), in.readUTF(), in.readUTF(), in.readUTF(), in.readUTF());
		}
	}

	/**
	 * A Carpet rule of one server.
	 *
	 * @param manager settings manager the rule belongs to: "carpet", or the name an add-on chose
	 * @param saved   value in the manager's .conf file (/carpet setDefault), {@code null} if it has none
	 */
	public record CarpetRule(String manager, String name, String value, String saved) {
	}

	/**
	 * What a player chose for one Carpet logger. Carpet knows players by name, not by UUID.
	 *
	 * @param option {@code null} for loggers without options
	 */
	public record LogSubscription(String player, String logger, boolean subscribed, String option) {
	}

	/**
	 * Changed Carpet rules and /log subscriptions.
	 *
	 * @param snapshot everything survival has, sent after connecting
	 * @param seq      number of this update; only survival counts, the mirror sends 0
	 * @param seen     the last survival update the mirror had applied; 0 from survival
	 */
	public record CarpetUpdate(boolean snapshot, long seq, long seen, java.util.List<CarpetRule> rules, java.util.List<LogSubscription> logs) {
		private static final int MAX_ENTRIES = 100_000;

		public byte[] encode() {
			return write(out -> {
				out.writeBoolean(snapshot);
				out.writeLong(seq);
				out.writeLong(seen);
				out.writeInt(rules.size());
				for (CarpetRule rule : rules) {
					out.writeUTF(rule.manager());
					out.writeUTF(rule.name());
					out.writeUTF(rule.value());
					writeOptional(out, rule.saved());
				}
				out.writeInt(logs.size());
				for (LogSubscription log : logs) {
					out.writeUTF(log.player());
					out.writeUTF(log.logger());
					out.writeBoolean(log.subscribed());
					writeOptional(out, log.option());
				}
			});
		}

		public static CarpetUpdate decode(byte[] payload) throws IOException {
			DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
			boolean snapshot = in.readBoolean();
			long seq = in.readLong();
			long seen = in.readLong();
			java.util.List<CarpetRule> rules = new java.util.ArrayList<>();
			for (int i = readCount(in); i > 0; i--) {
				rules.add(new CarpetRule(in.readUTF(), in.readUTF(), in.readUTF(), readOptional(in)));
			}
			java.util.List<LogSubscription> logs = new java.util.ArrayList<>();
			for (int i = readCount(in); i > 0; i--) {
				logs.add(new LogSubscription(in.readUTF(), in.readUTF(), in.readBoolean(), readOptional(in)));
			}
			return new CarpetUpdate(snapshot, seq, seen, rules, logs);
		}

		private static int readCount(DataInputStream in) throws IOException {
			int count = in.readInt();
			if (count < 0 || count > MAX_ENTRIES) {
				throw new IOException("invalid carpet update size " + count);
			}
			return count;
		}

		private static void writeOptional(DataOutputStream out, String text) throws IOException {
			out.writeBoolean(text != null);
			if (text != null) {
				out.writeUTF(text);
			}
		}

		private static String readOptional(DataInputStream in) throws IOException {
			return in.readBoolean() ? in.readUTF() : null;
		}
	}

	@FunctionalInterface
	private interface Writer {
		void write(DataOutputStream out) throws IOException;
	}

	private static byte[] write(Writer writer) {
		try {
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			writer.write(new DataOutputStream(bytes));
			return bytes.toByteArray();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
