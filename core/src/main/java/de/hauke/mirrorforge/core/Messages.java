package de.hauke.mirrorforge.core;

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
