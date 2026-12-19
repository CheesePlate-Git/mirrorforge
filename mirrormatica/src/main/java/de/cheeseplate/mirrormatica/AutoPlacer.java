package de.cheeseplate.mirrormatica;

import de.cheeseplate.mirrorforge.shared.Hashing;
import de.cheeseplate.mirrorforge.shared.schematic.MirrorForgeTag;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.data.SchematicHolder;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Puts MirrorForge schematics where they belong.
 *
 * <p>Downloads are placed right away. Files loaded by hand through Litematica's menu are moved
 * from the player's position to their stored position (see the placement manager mixin).
 * Placements are only shown in the dimension they belong to.
 */
public final class AutoPlacer {
	private static final Logger LOGGER = LoggerFactory.getLogger("Mirrormatica");
	/** Set while Mirrormatica itself adds a placement, so the mixin leaves it alone. */
	static boolean creating;
	/** Placements whose visibility depends on the dimension -> their dimension. */
	private static final Map<SchematicPlacement, String> DIMENSIONS = new WeakHashMap<>();
	/** Placements Mirrormatica disabled because the player is in another dimension. */
	private static final Map<SchematicPlacement, Boolean> HIDDEN_BY_DIMENSION = new WeakHashMap<>();
	/** Last placement created from a MirrorForge file; target of the build step keys. */
	static SchematicPlacement lastPlaced;

	private AutoPlacer() {
	}

	/** Files fetched only to show them in Litematica: {@code schematics/MirrorForge/temp}. */
	public static final String TEMP = "temp";
	/** Deltas fetched by Show, for the material list: {@code schematics/MirrorForge/Delta}. */
	public static final String DELTA = "Delta";

	/** {@code schematics/MirrorForge/<sub>}: {@link #TEMP}, {@link #DELTA}, "shared" or a project name for saved files. */
	public static Path folder(String sub) {
		return DataManager.getSchematicsBaseDirectory().resolve("MirrorForge").resolve(Hashing.safeFileName(sub));
	}

	/** Reads the MirrorForge tag of a file into the index, or falls back to the index. */
	static ClientIndex.Entry entryFor(Path file) {
		if (file == null || !Files.isRegularFile(file)) {
			return null;
		}
		try {
			CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
			MirrorForgeTag tag = MirrorForgeTag.read(root);
			if (tag != null) {
				ClientIndex.Entry entry = ClientIndex.byPath(file);
				if (entry == null) {
					entry = new ClientIndex.Entry();
					entry.path = ClientIndex.key(file);
				}
				entry.sha256 = Hashing.sha256(file);
				entry.project = tag.project();
				entry.version = tag.version();
				entry.dimension = tag.dimension();
				entry.origin = tag.origin().clone();
				entry.delta = tag.delta();
				entry.parts = new ArrayList<>(tag.parts());
				ClientIndex.put(entry);
				return entry;
			}
			// Litematica may have re-saved the file without our tag: try the index.
			ClientIndex.Entry entry = ClientIndex.byPath(file);
			return entry != null ? entry : ClientIndex.bySha(Hashing.sha256(file));
		} catch (IOException | RuntimeException e) {
			LOGGER.debug("Could not read {}: {}", file, e.getMessage());
			return null;
		}
	}

	/** Loads a downloaded file and creates its placement at the stored position. */
	static SchematicPlacement place(Path file) {
		ClientIndex.Entry entry = entryFor(file);
		if (entry == null) {
			Mirrormatica.chat(Component.literal("Saved " + file.getFileName() + ", but it has no stored position. Place it by hand in Litematica.")
				.withStyle(ChatFormatting.YELLOW));
			return null;
		}
		LitematicaSchematic schematic = SchematicHolder.getInstance().getOrLoad(file);
		if (schematic == null) {
			Mirrormatica.chat(Component.literal("Litematica could not load " + file.getFileName() + ".").withStyle(ChatFormatting.RED));
			return null;
		}
		SchematicPlacementManager manager = DataManager.getSchematicPlacementManager();
		// A re-download of the same file replaces its old placement instead of adding a second one.
		for (SchematicPlacement existing : new ArrayList<>(manager.getAllSchematicsPlacements())) {
			if (existing.getSchematicFile() != null && ClientIndex.key(existing.getSchematicFile()).equals(ClientIndex.key(file))) {
				forget(existing);
				manager.removeSchematicPlacement(existing);
			}
		}
		BlockPos origin = new BlockPos(entry.origin[0], entry.origin[1], entry.origin[2]);
		String name = entry.project + " v" + entry.version + (entry.delta ? " delta" : "");
		SchematicPlacement placement = SchematicPlacement.createFor(schematic, origin, name, true, true);
		creating = true;
		try {
			manager.addSchematicPlacement(placement, false);
		} finally {
			creating = false;
		}
		manager.setSelectedSchematicPlacement(placement);
		track(placement, entry.dimension);
		lastPlaced = placement;
		LOGGER.info("Placed {} at {}", name, origin.toShortString());
		Mirrormatica.chat(Component.literal("Placed " + name + " at " + origin.getX() + " " + origin.getY() + " " + origin.getZ()
			+ "."
			+ (currentDimension().equals(entry.dimension) ? "" : " It shows up in " + entry.dimension + "."))
			.withStyle(ChatFormatting.GREEN));
		return placement;
	}

	/** Called by the mixin for every placement Litematica adds. */
	public static void onPlacementAdded(SchematicPlacement placement) {
		if (creating || SharedSync.creating) {
			return;
		}
		Path file = placement.getSchematicFile();
		Minecraft mc = Minecraft.getInstance();
		if (file == null || mc.player == null) {
			return;
		}
		// Only freshly loaded schematics sit at the player's feet; saved placements are left alone.
		if (placement.getOrigin().distManhattan(mc.player.blockPosition()) > 3) {
			return;
		}
		ClientIndex.Entry entry = entryFor(file);
		if (entry == null) {
			return;
		}
		BlockPos origin = new BlockPos(entry.origin[0], entry.origin[1], entry.origin[2]);
		placement.setOrigin(origin, s -> {
		});
		track(placement, entry.dimension);
		lastPlaced = placement;
		Mirrormatica.chat(Component.literal("Mirrormatica moved " + entry.project + " v" + entry.version + (entry.delta ? " delta" : "")
			+ " to its spot: " + origin.getX() + " " + origin.getY() + " " + origin.getZ() + ".").withStyle(ChatFormatting.GREEN));
		if (entry.delta && completeShown(entry.project, placement)) {
			// Two overlays on top of each other are confusing; the delta is only needed for its material list.
			placement.setRenderSchematic(false);
			Mirrormatica.chat(Component.literal("The complete schematic of " + entry.project + " is already shown, so this delta is not drawn. "
				+ "Use it for the material list.").withStyle(ChatFormatting.GRAY));
		}
	}

	/** Whether a complete (not delta) schematic of the project is placed, other than {@code except}. */
	private static boolean completeShown(String project, SchematicPlacement except) {
		for (SchematicPlacement p : DataManager.getSchematicPlacementManager().getAllSchematicsPlacements()) {
			if (p == except || p.getSchematicFile() == null || !p.isRenderingEnabled()) {
				continue;
			}
			ClientIndex.Entry other = ClientIndex.byPath(p.getSchematicFile());
			if (other != null && !other.delta && other.project.equals(project)) {
				return true;
			}
		}
		return false;
	}

	static void track(SchematicPlacement placement, String dimension) {
		DIMENSIONS.put(placement, dimension);
		updateDimension(placement, dimension);
	}

	/**
	 * Shows placements only in their own dimension. Placements that are no longer in Litematica's
	 * list are dropped first: enabling one again would put it back into Litematica's render cache,
	 * and it would show up as a ghost with no entry in the placement list.
	 */
	static void tickDimensions() {
		if (DIMENSIONS.isEmpty()) {
			return;
		}
		Set<SchematicPlacement> present = Collections.newSetFromMap(new IdentityHashMap<>());
		present.addAll(DataManager.getSchematicPlacementManager().getAllSchematicsPlacements());
		for (Map.Entry<SchematicPlacement, String> e : new ArrayList<>(DIMENSIONS.entrySet())) {
			if (present.contains(e.getKey())) {
				updateDimension(e.getKey(), e.getValue());
			} else {
				forget(e.getKey());
			}
		}
	}

	private static void updateDimension(SchematicPlacement placement, String dimension) {
		boolean here = currentDimension().equals(dimension);
		if (!here && placement.isEnabled()) {
			placement.setEnabled(false);
			HIDDEN_BY_DIMENSION.put(placement, Boolean.TRUE);
			DataManager.getSchematicPlacementManager().markChunksForRebuild(placement);
		} else if (here && HIDDEN_BY_DIMENSION.remove(placement) != null && !placement.isEnabled()) {
			placement.setEnabled(true);
			DataManager.getSchematicPlacementManager().markChunksForRebuild(placement);
		}
	}

	public static void forget(SchematicPlacement placement) {
		DIMENSIONS.remove(placement);
		HIDDEN_BY_DIMENSION.remove(placement);
		if (lastPlaced == placement) {
			lastPlaced = null;
		}
	}

	static String currentDimension() {
		Minecraft mc = Minecraft.getInstance();
		return mc.level == null ? "" : mc.level.dimension().identifier().toString();
	}
}
