package de.cheeseplate.mirrormatica;

import de.cheeseplate.mirrorforge.shared.Hashing;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

/**
 * Puts file parts from the server back together and stores the file below {@code schematics/MirrorForge/}.
 *
 * <p>Folders: files that are only shown go to {@code temp}, deltas fetched by Show to {@code Delta},
 * and files the player saves with ↓ to the project's own folder.
 */
public final class FileReceiver {
	private static final Map<String, Assembly> PENDING = new HashMap<>();
	/** sha256 of a delta requested by Show -> it goes to {@link AutoPlacer#DELTA}, not the project folder. */
	private static final Set<String> SHOW_DELTAS = new HashSet<>();

	private static final class Assembly {
		final byte[][] parts;
		int received;
		long bytes;

		Assembly(int total) {
			parts = new byte[total][];
		}
	}

	private FileReceiver() {
	}

	static void accept(Payloads.FilePart part) {
		if (part.total() <= 0 || part.total() > Payloads.MAX_FILE_BYTES / Payloads.DOWNLOAD_PART_BYTES + 2
			|| part.index() < 0 || part.index() >= part.total() || !Hashing.isSha256(part.key())) {
			return;
		}
		String id = part.kind() + ":" + part.key();
		Assembly a = PENDING.computeIfAbsent(id, k -> new Assembly(part.total()));
		if (a.parts.length != part.total() || a.parts[part.index()] != null) {
			return;
		}
		a.parts[part.index()] = part.data();
		a.received++;
		a.bytes += part.data().length;
		if (a.received < a.parts.length) {
			return;
		}
		PENDING.remove(id);
		byte[] data = new byte[(int) a.bytes];
		int pos = 0;
		for (byte[] p : a.parts) {
			System.arraycopy(p, 0, data, pos, p.length);
			pos += p.length;
		}
		if (!Hashing.sha256(data).equals(part.key())) {
			Mirrormatica.chat(Component.literal("A download from the server was damaged. Please try again.").withStyle(ChatFormatting.RED));
			return;
		}
		Mirrormatica.LOGGER.info("Received {} file {} ({} bytes)", part.kind(), part.fileName(), data.length);
		try {
			if ("placement".equals(part.kind())) {
				Path file = SharedSync.fileFor(part.key(), part.fileName());
				write(file, data);
				SharedSync.onFile(part.key(), file);
			} else if ("download".equals(part.kind()) && SHOW_DELTAS.remove(part.key())) {
				// The delta Show fetches for the material list: kept apart from saved files.
				write(AutoPlacer.folder(AutoPlacer.DELTA).resolve(Hashing.safeFileName(part.fileName())), data);
			} else if ("download".equals(part.kind())) {
				Path file = AutoPlacer.folder(part.folder()).resolve(Hashing.safeFileName(part.fileName()));
				write(file, data);
				String where = "schematics/MirrorForge/" + file.getParent().getFileName() + "/" + file.getFileName();
				Mirrormatica.chat(Component.literal(file.getFileName().toString().contains("-delta")
					? "Saved " + where + ": only what is still missing, for Litematica's material list."
					: "Downloaded to " + where).withStyle(ChatFormatting.GREEN));
			} else if ("library".equals(part.kind())) {
				// Show: only placed, not saved by the player.
				Path file = AutoPlacer.folder(AutoPlacer.TEMP).resolve(Hashing.safeFileName(part.fileName()));
				write(file, data);
				AutoPlacer.place(file);
			}
		} catch (IOException e) {
			Mirrormatica.chat(Component.literal("Could not save the schematic: " + e.getMessage()).withStyle(ChatFormatting.RED));
		}
	}

	/** The next download with this sha256 is a delta for Show and goes to {@link AutoPlacer#DELTA}. */
	public static void expectShowDelta(String sha256) {
		if (sha256 != null && !sha256.isEmpty()) {
			SHOW_DELTAS.add(sha256);
		}
	}

	/** A ↓ download of this sha256 goes to the project folder, even if Show asked for it too. */
	public static void expectSave(String sha256) {
		SHOW_DELTAS.remove(sha256);
	}

	static void clear() {
		PENDING.clear();
		SHOW_DELTAS.clear();
	}

	private static void write(Path file, byte[] data) throws IOException {
		Files.createDirectories(file.getParent());
		Path tmp = file.resolveSibling(file.getFileName() + ".part");
		Files.write(tmp, data);
		Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
	}
}
