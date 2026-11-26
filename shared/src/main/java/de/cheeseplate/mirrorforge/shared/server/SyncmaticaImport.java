package de.cheeseplate.mirrorforge.shared.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import de.cheeseplate.mirrorforge.shared.model.SharedPlacement;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Takes over the placements Syncmatica shared on this server, once.
 *
 * <p>Syncmatica keeps its list in {@code <world>/syncmatica/placements.json} and the files in
 * {@code <server>/syncmatics/<hash>.litematic}. Both stay untouched; a marker file prevents a
 * second import, so Syncmatica can keep running next to MirrorForge until it is removed.
 */
final class SyncmaticaImport {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");

	private final PlacementService service;

	SyncmaticaImport(PlacementService service) {
		this.service = service;
	}

	void runOnce(MinecraftServer server) {
		Path marker = service.folder().resolve("syncmatica-imported");
		Path list = server.getWorldPath(LevelResource.ROOT).resolve("syncmatica").resolve("placements.json");
		if (Files.exists(marker) || !Files.exists(list)) {
			return;
		}
		Path files = server.getServerDirectory().resolve("syncmatics");
		int imported = 0;
		int missing = 0;
		try (Reader reader = Files.newBufferedReader(list, StandardCharsets.UTF_8)) {
			JsonElement root = JsonParser.parseReader(reader);
			JsonArray array = root.getAsJsonObject().getAsJsonArray("placements");
			for (JsonElement element : array) {
				JsonObject o = element.getAsJsonObject();
				String hash = o.get("hash").getAsString();
				Path file = files.resolve(hash + ".litematic");
				if (!Files.exists(file)) {
					missing++;
					continue;
				}
				SharedPlacement p = new SharedPlacement();
				p.sha256 = service.storeFile(Files.readAllBytes(file));
				p.size = Files.size(file);
				p.name = o.has("display_name") ? o.get("display_name").getAsString() : hash;
				String fileName = o.has("file_name") ? o.get("file_name").getAsString() : p.name;
				int slash = Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\'));
				p.fileName = fileName.substring(slash + 1);
				JsonObject origin = o.getAsJsonObject("origin");
				JsonArray pos = origin.getAsJsonArray("position");
				p.origin = new int[] {pos.get(0).getAsInt(), pos.get(1).getAsInt(), pos.get(2).getAsInt()};
				p.dimension = origin.get("dimension").getAsString();
				p.rotation = o.has("rotation") ? o.get("rotation").getAsString() : "NONE";
				p.mirror = o.has("mirror") ? o.get("mirror").getAsString() : "NONE";
				if (o.has("owner")) {
					JsonObject owner = o.getAsJsonObject("owner");
					p.owner = owner.has("name") ? owner.get("name").getAsString() : "";
					p.ownerUuid = owner.has("uuid") ? owner.get("uuid").getAsString() : "";
				}
				service.add(p);
				imported++;
			}
			Files.createDirectories(service.folder());
			Files.writeString(marker, "Imported " + imported + " Syncmatica placements on " + java.time.Instant.now() + "\n");
			LOGGER.info("Imported {} Syncmatica placements{}", imported, missing > 0 ? " (" + missing + " without file skipped)" : "");
		} catch (IOException | RuntimeException e) {
			LOGGER.error("Could not import Syncmatica placements from {}", list, e);
		}
	}
}
