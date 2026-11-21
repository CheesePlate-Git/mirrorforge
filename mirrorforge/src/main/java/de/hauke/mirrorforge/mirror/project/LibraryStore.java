package de.hauke.mirrorforge.mirror.project;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import de.hauke.mirrorforge.shared.Hashing;
import de.hauke.mirrorforge.shared.model.LibraryData;
import de.hauke.mirrorforge.shared.model.LibraryItem;
import de.hauke.mirrorforge.shared.model.LibraryVersion;
import de.hauke.mirrorforge.shared.net.Payloads;
import de.hauke.mirrorforge.shared.server.LibraryBackend;
import de.hauke.mirrorforge.shared.server.PlayerRef;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The library on the mirror: every exported version of every project.
 * {@code world/mirrorforge/library/library.json} plus one folder per project with the files.
 *
 * <p>Thread-safe: survival's requests arrive on the link thread, local ones on the server thread.
 */
public final class LibraryStore implements LibraryBackend {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");

	private final Path dir;
	private final Path indexFile;
	private final List<LibraryItem> items = new ArrayList<>();
	/** Adds the player's projects to the menu data; only for players on the mirror itself. */
	private Function<PlayerRef, List<de.hauke.mirrorforge.shared.model.ProjectView>> projectViews = who -> List.of();
	private long maxStoragePerPlayer = 256L * 1024 * 1024;

	public LibraryStore(Path dir) {
		this.dir = dir;
		this.indexFile = dir.resolve("library.json");
	}

	public void setProjectViews(Function<PlayerRef, List<de.hauke.mirrorforge.shared.model.ProjectView>> projectViews) {
		this.projectViews = projectViews;
	}

	public void setMaxStoragePerPlayer(long bytes) {
		this.maxStoragePerPlayer = bytes;
	}

	public Path projectDir(String project) {
		return dir.resolve(Hashing.safeFileName(project));
	}

	// ------------------------------------------------------------------ used by the exporter

	public synchronized LibraryItem item(String project) {
		for (LibraryItem item : items) {
			if (item.project.equals(project)) {
				return item;
			}
		}
		return null;
	}

	public synchronized long storageUsedBy(String ownerUuid) {
		long sum = 0;
		for (LibraryItem item : items) {
			if (item.ownerUuid.equals(ownerUuid)) {
				sum += item.totalSize();
			}
		}
		return sum;
	}

	public long maxStoragePerPlayer() {
		return maxStoragePerPlayer;
	}

	public synchronized void addVersion(Project project, LibraryVersion version) {
		LibraryItem item = item(project.name);
		if (item == null) {
			item = new LibraryItem();
			item.project = project.name;
			item.owner = project.owner;
			item.ownerUuid = project.ownerUuid;
			items.add(item);
		}
		item.dimension = project.dimension;
		item.versions.add(version);
		save();
	}

	// ------------------------------------------------------------------ LibraryBackend

	@Override
	public CompletableFuture<LibraryData> data(PlayerRef who) {
		return CompletableFuture.completedFuture(dataNow(who, true));
	}

	/** {@code withProjects} is false for requests from survival: zones only exist on the mirror. */
	public LibraryData dataNow(PlayerRef who, boolean withProjects) {
		LibraryData data = new LibraryData();
		data.role = Payloads.ROLE_MIRROR;
		data.admin = who.admin();
		synchronized (this) {
			for (LibraryItem item : items) {
				if (item.canSee(who.uuid(), who.name(), who.admin())) {
					data.items.add(item.forPlayer(who.uuid(), who.admin()));
				}
			}
		}
		if (withProjects) {
			data.projects.addAll(projectViews.apply(who));
		}
		return data;
	}

	@Override
	public CompletableFuture<String> action(PlayerRef who, String op, List<String> args) {
		return CompletableFuture.completedFuture(actionNow(who, op, args));
	}

	public synchronized String actionNow(PlayerRef who, String op, List<String> args) {
		if (args.isEmpty()) {
			return "!Missing project name.";
		}
		LibraryItem item = item(ProjectStore.normalize(args.get(0)));
		if (item == null || !item.canSee(who.uuid(), who.name(), who.admin())) {
			return "!No project \"" + args.get(0) + "\" in the library.";
		}
		boolean allowed = who.admin() || item.ownerUuid.equals(who.uuid());
		if (!allowed) {
			return "!Only " + item.owner + " or an admin can change \"" + item.project + "\".";
		}
		switch (op) {
			case "share" -> {
				if (args.size() < 2) {
					return "!Use /share <project> <public|player>.";
				}
				String target = args.get(1);
				if (target.equalsIgnoreCase("public") || target.equalsIgnoreCase("everyone")) {
					item.visibility = LibraryItem.VISIBILITY_PUBLIC;
					save();
					return "\"" + item.project + "\" is now public.";
				}
				if (!target.matches("[A-Za-z0-9_]{1,16}")) {
					return "!\"" + target + "\" is not a valid player name.";
				}
				if (!item.isSharedWith(target)) {
					item.sharedWith.add(target);
				}
				save();
				return "Shared \"" + item.project + "\" with " + target + ".";
			}
			case "unshare" -> {
				if (args.size() < 2) {
					item.visibility = LibraryItem.VISIBILITY_PRIVATE;
					item.sharedWith.clear();
					save();
					return "\"" + item.project + "\" is private again.";
				}
				String target = args.get(1);
				boolean removed = item.sharedWith.removeIf(n -> n.equalsIgnoreCase(target));
				save();
				return removed ? "\"" + item.project + "\" is no longer shared with " + target + "."
					: "!\"" + item.project + "\" was not shared with " + target + ".";
			}
			case "describe" -> {
				String text = args.size() > 1 ? args.get(1) : "";
				item.description = text.length() > 256 ? text.substring(0, 256) : text;
				save();
				return "Description of \"" + item.project + "\" updated.";
			}
			case "delete" -> {
				items.remove(item);
				deleteFolder(projectDir(item.project));
				save();
				return "Removed \"" + item.project + "\" and all its exports from the library. The zone stays.";
			}
			default -> {
				return "!Unknown library action " + op + ".";
			}
		}
	}

	@Override
	public CompletableFuture<Download> download(PlayerRef who, String project, int version, String part) {
		return CompletableFuture.completedFuture(downloadNow(who, project, version, part));
	}

	public Download downloadNow(PlayerRef who, String project, int version, String part) {
		LibraryVersion v;
		LibraryItem item;
		synchronized (this) {
			item = item(ProjectStore.normalize(project));
			if (item == null || !item.canSee(who.uuid(), who.name(), who.admin())) {
				return Download.failed("No project \"" + project + "\" in the library.");
			}
			v = version <= 0 ? item.latest() : item.version(version);
			if (v == null) {
				return Download.failed("\"" + item.project + "\" has no version " + version + ".");
			}
		}
		String fileName = v.file;
		String sha = v.sha256;
		if (part != null && !part.isBlank()) {
			LibraryVersion.PartFile match = null;
			for (LibraryVersion.PartFile pf : v.partFiles) {
				if (pf.part.equalsIgnoreCase(part) || pf.part.endsWith(" " + part)) {
					match = pf;
				}
			}
			if (match == null) {
				return Download.failed("Version " + v.version + " of \"" + item.project + "\" has no separate file for part \"" + part
					+ "\". Export with /project export " + item.project + " split.");
			}
			fileName = match.file;
			sha = match.sha256;
		}
		try {
			byte[] data = Files.readAllBytes(projectDir(item.project).resolve(fileName));
			return new Download(null, item.project + "-" + fileName, item.project, sha, data);
		} catch (IOException e) {
			LOGGER.warn("Could not read library file {} of {}", fileName, item.project, e);
			return Download.failed("The file is missing on the mirror.");
		}
	}

	// ------------------------------------------------------------------ storage

	public synchronized void load() {
		items.clear();
		if (!Files.exists(indexFile)) {
			return;
		}
		try (Reader reader = Files.newBufferedReader(indexFile, StandardCharsets.UTF_8)) {
			JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
			List<LibraryItem> loaded = LibraryData.GSON.fromJson(root.get("items"), new TypeToken<List<LibraryItem>>() {
			}.getType());
			if (loaded != null) {
				items.addAll(loaded);
			}
		} catch (IOException | RuntimeException e) {
			LOGGER.error("Could not read {}", indexFile, e);
		}
	}

	private void save() {
		try {
			Files.createDirectories(dir);
			JsonObject root = new JsonObject();
			root.add("items", LibraryData.GSON.toJsonTree(items));
			Path tmp = indexFile.resolveSibling("library.json.tmp");
			try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
				LibraryData.GSON.toJson(root, writer);
			}
			Files.move(tmp, indexFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			LOGGER.error("Could not save {}", indexFile, e);
		}
	}

	private static void deleteFolder(Path folder) {
		if (!Files.isDirectory(folder)) {
			return;
		}
		try (DirectoryStream<Path> files = Files.newDirectoryStream(folder)) {
			for (Path f : files) {
				Files.deleteIfExists(f);
			}
			Files.deleteIfExists(folder);
		} catch (IOException e) {
			LOGGER.warn("Could not delete {}", folder, e);
		}
	}
}
