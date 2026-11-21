package de.hauke.mirrorforge.mirror.project;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import de.hauke.mirrorforge.shared.model.LibraryData;
import de.hauke.mirrorforge.shared.model.LibraryVersion;
import de.hauke.mirrorforge.shared.model.ZoneEdit;
import de.hauke.mirrorforge.shared.net.Payloads;
import de.hauke.mirrorforge.shared.server.PlayerRef;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** {@code /project ...} on the mirror: zones, parts and exports. */
public final class ProjectCommands {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorForge");
	private static final int MAX_ZONES_PER_PLAYER = 25;
	private static final int MAX_PARTS = 50;

	private final ProjectStore projects;
	private final BaseStore base;
	private final Exporter exporter;
	private final LibraryStore library;
	private final Runnable onZonesChanged;
	private long maxZoneVolume = 4_000_000;
	private int maxAreaChunks = 1024;
	/** Selection corners per player (not saved). */
	private final Map<UUID, BlockPos[]> selections = new HashMap<>();

	public ProjectCommands(ProjectStore projects, BaseStore base, Exporter exporter, LibraryStore library, Runnable onZonesChanged) {
		this.projects = projects;
		this.base = base;
		this.exporter = exporter;
		this.library = library;
		this.onZonesChanged = onZonesChanged;
	}

	public void setMaxZoneVolume(long volume) {
		this.maxZoneVolume = volume;
	}

	public void setMaxAreaChunks(int chunks) {
		this.maxAreaChunks = chunks;
	}

	public static void register(CommandDispatcher<CommandSourceStack> d, Supplier<ProjectCommands> c) {
		d.register(Commands.literal("project")
			.then(Commands.literal("pos1")
				.executes(ctx -> c.get().setCorner(ctx, 0, null))
				.then(Commands.argument("pos", BlockPosArgument.blockPos())
					.executes(ctx -> c.get().setCorner(ctx, 0, BlockPosArgument.getBlockPos(ctx, "pos")))))
			.then(Commands.literal("pos2")
				.executes(ctx -> c.get().setCorner(ctx, 1, null))
				.then(Commands.argument("pos", BlockPosArgument.blockPos())
					.executes(ctx -> c.get().setCorner(ctx, 1, BlockPosArgument.getBlockPos(ctx, "pos")))))
			.then(Commands.literal("create")
				.then(Commands.argument("name", StringArgumentType.word())
					.executes(ctx -> c.get().create(ctx, null, null))
					.then(Commands.argument("from", BlockPosArgument.blockPos())
						.then(Commands.argument("to", BlockPosArgument.blockPos())
							.executes(ctx -> c.get().create(ctx, BlockPosArgument.getBlockPos(ctx, "from"), BlockPosArgument.getBlockPos(ctx, "to")))))))
			.then(Commands.literal("protect")
				.then(Commands.argument("name", StringArgumentType.word())
					.executes(ctx -> c.get().protect(ctx, null, null))
					.then(Commands.argument("from", BlockPosArgument.blockPos())
						.then(Commands.argument("to", BlockPosArgument.blockPos())
							.executes(ctx -> c.get().protect(ctx, BlockPosArgument.getBlockPos(ctx, "from"), BlockPosArgument.getBlockPos(ctx, "to")))))))
			.then(Commands.literal("resize")
				.then(Commands.argument("name", StringArgumentType.word())
					.executes(ctx -> c.get().resize(ctx))))
			.then(Commands.literal("list").executes(ctx -> c.get().list(ctx)))
			.then(Commands.literal("info")
				.then(Commands.argument("name", StringArgumentType.word()).executes(ctx -> c.get().info(ctx))))
			.then(Commands.literal("show")
				.then(Commands.argument("name", StringArgumentType.word()).executes(ctx -> c.get().show(ctx))))
			.then(Commands.literal("delete")
				.then(Commands.argument("name", StringArgumentType.word()).executes(ctx -> c.get().delete(ctx))))
			.then(Commands.literal("export")
				.then(Commands.argument("name", StringArgumentType.word())
					.executes(ctx -> c.get().export(ctx, ""))
					.then(Commands.argument("options", StringArgumentType.greedyString())
						.suggests((ctx, b) -> {
							for (String s : List.of("delta", "split", "delta split", "delta noair", "delta split noair")) {
								b.suggest(s);
							}
							return b.buildFuture();
						})
						.executes(ctx -> c.get().export(ctx, StringArgumentType.getString(ctx, "options"))))))
			.then(Commands.literal("part")
				.then(Commands.literal("add")
					.then(Commands.argument("zone", StringArgumentType.word())
						.then(Commands.argument("part", StringArgumentType.word())
							.executes(ctx -> c.get().partAdd(ctx, null, null))
							.then(Commands.argument("from", BlockPosArgument.blockPos())
								.then(Commands.argument("to", BlockPosArgument.blockPos())
									.executes(ctx -> c.get().partAdd(ctx, BlockPosArgument.getBlockPos(ctx, "from"),
										BlockPosArgument.getBlockPos(ctx, "to"))))))))
				.then(Commands.literal("remove")
					.then(Commands.argument("zone", StringArgumentType.word())
						.then(Commands.argument("part", StringArgumentType.word()).executes(ctx -> c.get().partRemove(ctx)))))
				.then(Commands.literal("list")
					.then(Commands.argument("zone", StringArgumentType.word()).executes(ctx -> c.get().partList(ctx))))
				.then(Commands.literal("order")
					.then(Commands.argument("zone", StringArgumentType.word())
						.then(Commands.argument("part", StringArgumentType.word())
							.then(Commands.argument("position", IntegerArgumentType.integer(1, 99)).executes(ctx -> c.get().partOrder(ctx))))))
				.then(Commands.literal("layers")
					.then(Commands.argument("zone", StringArgumentType.word())
						.then(Commands.argument("height", IntegerArgumentType.integer(1, 384)).executes(ctx -> c.get().partLayers(ctx)))))));
	}

	// ------------------------------------------------------------------ selection

	private int setCorner(CommandContext<CommandSourceStack> ctx, int index, BlockPos given) throws CommandSyntaxException {
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		BlockPos pos = given != null ? given : player.blockPosition();
		BlockPos[] corners = selections.computeIfAbsent(player.getUUID(), u -> new BlockPos[2]);
		corners[index] = pos.immutable();
		String text = "Corner " + (index + 1) + " set to " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + ".";
		if (corners[0] != null && corners[1] != null) {
			text += " Selection: " + Project.Box.of(corners[0], corners[1]).describe() + ".";
		}
		String msg = text;
		ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
		return 1;
	}

	private Project.Box selection(ServerPlayer player, BlockPos from, BlockPos to) {
		if (from != null && to != null) {
			return Project.Box.of(from, to);
		}
		if (player == null) {
			return null;
		}
		BlockPos[] corners = selections.get(player.getUUID());
		if (corners == null || corners[0] == null || corners[1] == null) {
			return null;
		}
		return Project.Box.of(corners[0], corners[1]);
	}

	// ------------------------------------------------------------------ zones

	private int create(CommandContext<CommandSourceStack> ctx, BlockPos from, BlockPos to) {
		return createFromCommand(ctx, from, to, ZoneEdit.KIND_PROJECT);
	}

	private int protect(CommandContext<CommandSourceStack> ctx, BlockPos from, BlockPos to) {
		return createFromCommand(ctx, from, to, ZoneEdit.KIND_AREA);
	}

	private int createFromCommand(CommandContext<CommandSourceStack> ctx, BlockPos from, BlockPos to, String kind) {
		CommandSourceStack source = ctx.getSource();
		ServerPlayer player = source.getPlayer();
		Project.Box box = selection(player, from, to);
		if (box == null) {
			return fail(source, "Select two corners first with /project pos1 and /project pos2, or give them: /project "
				+ (ZoneEdit.KIND_AREA.equals(kind) ? "protect" : "create") + " <name> <from> <to>.");
		}
		ZoneEdit edit = new ZoneEdit();
		edit.name = StringArgumentType.getString(ctx, "name");
		edit.kind = kind;
		edit.min = box.minArray();
		edit.max = box.maxArray();
		return reply(source, saveZone(PlayerRef.of(source), source.getLevel(), player, edit, true));
	}

	private int resize(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CommandSourceStack source = ctx.getSource();
		ServerPlayer player = source.getPlayerOrException();
		Project p = ownProject(source, StringArgumentType.getString(ctx, "name"));
		if (p == null) {
			return 0;
		}
		Project.Box box = selection(player, null, null);
		if (box == null) {
			return fail(source, "Select the new corners with /project pos1 and /project pos2 first.");
		}
		ZoneEdit edit = editOf(p);
		edit.min = box.minArray();
		edit.max = box.maxArray();
		return reply(source, saveZone(PlayerRef.of(source), player.level(), player, edit, false));
	}

	/** The zone as an edit, to change one thing and save it again. */
	private static ZoneEdit editOf(Project p) {
		ZoneEdit edit = new ZoneEdit();
		edit.name = p.name;
		edit.kind = p.isArea() ? ZoneEdit.KIND_AREA : ZoneEdit.KIND_PROJECT;
		edit.min = p.min.clone();
		edit.max = p.max.clone();
		for (Project.Part part : p.partsInOrder()) {
			ZoneEdit.Part ep = new ZoneEdit.Part();
			ep.name = part.name;
			ep.order = part.order;
			ep.min = part.min.clone();
			ep.max = part.max.clone();
			edit.parts.add(ep);
		}
		return edit;
	}

	// ------------------------------------------------------------------ zones from Mirrormatica

	/** A zone change sent from the menu. Runs on the server thread. */
	public void handleEdit(ServerPlayer player, Payloads.ZoneEditPayload payload) {
		String result;
		try {
			result = switch (payload.op()) {
				case "create", "save" -> saveZone(PlayerRef.of(player), player.level(), player,
					LibraryData.GSON.fromJson(payload.json(), ZoneEdit.class), payload.op().equals("create"));
				case "delete" -> deleteZone(PlayerRef.of(player), payload.json());
				case "snapshot" -> snapshot(player, payload.json());
				default -> "!Unknown zone operation \"" + payload.op() + "\".";
			};
		} catch (RuntimeException e) {
			LOGGER.warn("Bad zone edit from {}", player.getName().getString(), e);
			result = "!Could not read the zone your client sent.";
		}
		boolean error = result.startsWith("!");
		player.sendSystemMessage(Component.literal(error ? result.substring(1) : result).withStyle(error ? ChatFormatting.RED : ChatFormatting.GREEN));
	}

	/**
	 * Creates a zone or replaces box and parts of an existing one (same name). All checks live here,
	 * for commands and for Mirrormatica alike.
	 *
	 * @return a message for the player; errors start with "!"
	 */
	public String saveZone(PlayerRef who, ServerLevel level, ServerPlayer viewer, ZoneEdit edit, boolean createOnly) {
		if (edit == null) {
			return "!The zone is empty.";
		}
		String name = ProjectStore.normalize(edit.name == null ? "" : edit.name);
		if (!ProjectStore.NAME.matcher(name).matches()) {
			return "!Zone names use a-z, 0-9, - and _ (max 32), e.g. iron-farm.";
		}
		boolean area = ZoneEdit.KIND_AREA.equals(edit.kind);
		String dimension = level.dimension().location().toString();
		Project existing = projects.get(name);
		if (existing != null) {
			if (createOnly) {
				return "!A zone called \"" + name + "\" already exists.";
			}
			if (!existing.dimension.equals(dimension)) {
				return "!\"" + name + "\" is in " + existing.dimension + ". Go there to change it.";
			}
		} else if (!who.admin() && projects.ownedBy(who.uuid()).size() >= MAX_ZONES_PER_PLAYER) {
			return "!You already have " + MAX_ZONES_PER_PLAYER + " zones. Delete one first.";
		}

		List<ZoneEdit.Part> partsIn = new ArrayList<>(edit.parts == null ? List.of() : edit.parts);
		if (partsIn.size() > MAX_PARTS) {
			return "!A zone can have at most " + MAX_PARTS + " parts.";
		}
		Project.Box around = null;
		for (ZoneEdit.Part part : partsIn) {
			Project.Box b = boxOf(part.min, part.max);
			if (b == null) {
				return "!A part has no corners.";
			}
			around = around == null ? b : union(around, b);
		}
		Project.Box zone = boxOf(edit.min, edit.max);
		if (zone == null) {
			zone = around;
		}
		if (zone == null) {
			return "!The selection has no boxes.";
		}

		Project result = new Project();
		result.kind = area ? ZoneEdit.KIND_AREA : ZoneEdit.KIND_PROJECT;
		if (area) {
			zone = new Project.Box(zone.minX(), level.getMinY(), zone.minZ(), zone.maxX(), level.getMaxY(), zone.maxZ());
			int chunks = zone.chunks().size();
			if (chunks > maxAreaChunks) {
				return "!That area covers " + chunks + " chunks; protected areas can have at most " + maxAreaChunks + ".";
			}
			List<Project> overlaps = projects.overlapping(dimension, zone, existing);
			if (!overlaps.isEmpty()) {
				return "!This overlaps the zone \"" + overlaps.get(0).name + "\".";
			}
			result.min = zone.minArray();
			result.max = zone.maxArray();
		} else {
			String problem = checkBox(level, zone, existing);
			if (problem != null) {
				return "!" + problem;
			}
			result.min = zone.minArray();
			result.max = zone.maxArray();
			partsIn.sort(Comparator.comparingInt((ZoneEdit.Part p) -> p.order).thenComparing(p -> p.name == null ? "" : p.name));
			int order = 1;
			for (ZoneEdit.Part part : partsIn) {
				String partName = ProjectStore.normalize(part.name == null ? "" : part.name);
				if (!ProjectStore.NAME.matcher(partName).matches()) {
					return "!Part names use a-z, 0-9, - and _ (max 32); \"" + part.name + "\" does not.";
				}
				if (result.part(partName) != null) {
					return "!Two parts are called \"" + partName + "\".";
				}
				String problem2 = addPart(result, partName, boxOf(part.min, part.max), order++);
				if (problem2 != null) {
					return "!Part \"" + partName + "\": " + problem2;
				}
			}
		}

		Project p = existing != null ? existing : new Project();
		if (existing == null) {
			p.name = name;
			p.owner = who.name();
			p.ownerUuid = who.uuid();
			p.dimension = dimension;
			p.created = System.currentTimeMillis();
		}
		p.kind = result.kind;
		p.min = result.min;
		p.max = result.max;
		p.parts = result.parts;
		if (existing == null) {
			projects.add(p);
		} else {
			projects.changed();
		}
		Project.Box saved = p.box();
		base.requestMissing(p.dimension, saved);
		onZonesChanged.run();
		if (viewer != null) {
			showOutline(viewer, saved);
		}
		LOGGER.info("{} {} {} {} at {} ({} parts)", who.name(), existing == null ? "created" : "updated", area ? "area" : "zone", name,
			saved.describe(), p.parts.size());
		if (area) {
			return (existing == null ? "Protected area \"" + name + "\" created" : "Updated protected area \"" + name + "\"")
				+ ": " + saved.chunks().size() + " chunks, full height. The sync never changes anything there.";
		}
		String steps = p.parts.isEmpty() ? "" : " with " + p.parts.size() + (p.parts.size() == 1 ? " section" : " sections");
		return (existing == null ? "Created zone \"" + name + "\"" : "Updated zone \"" + name + "\"") + steps + ": " + saved.describe()
			+ ". The sync no longer overwrites it.";
	}

	private static Project.Box boxOf(int[] min, int[] max) {
		if (min == null || max == null || min.length != 3 || max.length != 3) {
			return null;
		}
		return new Project.Box(Math.min(min[0], max[0]), Math.min(min[1], max[1]), Math.min(min[2], max[2]),
			Math.max(min[0], max[0]), Math.max(min[1], max[1]), Math.max(min[2], max[2]));
	}

	private static Project.Box union(Project.Box a, Project.Box b) {
		return new Project.Box(Math.min(a.minX(), b.minX()), Math.min(a.minY(), b.minY()), Math.min(a.minZ(), b.minZ()),
			Math.max(a.maxX(), b.maxX()), Math.max(a.maxY(), b.maxY()), Math.max(a.maxZ(), b.maxZ()));
	}

	/**
	 * "Save" in the menu: keeps the current build as the new state for survival. Writes a full copy
	 * (for downloads) and, once the survival state is known, a delta (what survival still needs),
	 * both with one file per section.
	 */
	private String snapshot(ServerPlayer player, String rawName) {
		Project p = projects.get(rawName);
		if (p == null) {
			return "!There is no project called \"" + rawName + "\".";
		}
		if (p.isArea()) {
			return "Saved \"" + p.name + "\".";
		}
		ServerLevel level = player.level().getServer().getLevel(net.minecraft.resources.ResourceKey.create(
			net.minecraft.core.registries.Registries.DIMENSION, net.minecraft.resources.ResourceLocation.parse(p.dimension)));
		if (level == null) {
			return "!The dimension " + p.dimension + " does not exist here.";
		}
		try {
			long start = System.currentTimeMillis();
			exporter.export(level, p, new Exporter.Options(false, true, true));
			String survival;
			try {
				exporter.export(level, p, new Exporter.Options(true, true, true));
				survival = " Survival can see it now.";
			} catch (Exporter.ExportException e) {
				survival = " Survival will only see what is missing once its state of this area has arrived.";
			}
			projects.changed();
			LOGGER.info("{} saved {} ({} ms)", player.getName().getString(), p.name, System.currentTimeMillis() - start);
			return "Saved \"" + p.name + "\"." + survival;
		} catch (Exporter.ExportException e) {
			return "!" + e.getMessage();
		} catch (IOException | RuntimeException e) {
			LOGGER.error("Saving {} failed", p.name, e);
			return "!Saving failed: " + e.getMessage();
		}
	}

	private String deleteZone(PlayerRef who, String rawName) {
		Project p = projects.get(rawName);
		if (p == null) {
			return "!There is no zone called \"" + rawName + "\".";
		}
		projects.remove(p);
		if (!p.isArea()) {
			library.actionNow(who, "delete", List.of(p.name));
		}
		base.prune(p.dimension, projects.protectedChunks(p.dimension));
		onZonesChanged.run();
		LOGGER.info("{} deleted zone {}", who.name(), p.name);
		return "Deleted \"" + p.name + "\". The blocks stay, but the sync can overwrite them again.";
	}

	private static int reply(CommandSourceStack source, String result) {
		if (result.startsWith("!")) {
			return fail(source, result.substring(1));
		}
		source.sendSuccess(() -> Component.literal(result).withStyle(ChatFormatting.GREEN), false);
		return 1;
	}

	private String checkBox(ServerLevel level, Project.Box box, Project except) {
		if (box.volume() > maxZoneVolume) {
			return "That is " + box.volume() + " blocks; zones can have at most " + maxZoneVolume + ".";
		}
		if (box.minY() < level.getMinY() || box.maxY() > level.getMaxY()) {
			return "The zone must stay between Y " + level.getMinY() + " and " + level.getMaxY() + ".";
		}
		List<Project> overlaps = projects.overlapping(level.dimension().location().toString(), box, except);
		if (!overlaps.isEmpty()) {
			return "This overlaps the zone \"" + overlaps.get(0).name + "\".";
		}
		return null;
	}

	private int list(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		PlayerRef who = PlayerRef.of(source);
		List<Project> visible = projects.all();
		if (visible.isEmpty()) {
			source.sendSuccess(() -> Component.literal("No zones yet. Create one with /project pos1, /project pos2 and /project create <name>."), false);
			return 1;
		}
		source.sendSuccess(() -> Component.literal("Zones (" + visible.size() + "):").withStyle(ChatFormatting.GOLD), false);
		for (Project p : visible) {
			MutableComponent line = Component.literal(" " + p.name).withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
					.withClickEvent(new ClickEvent.RunCommand("/project info " + p.name))
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("Show details"))))
				.append(Component.literal(" " + (p.isArea() ? "protected area, " + p.box().chunks().size() + " chunks"
					: p.box().describe() + ", " + p.parts.size() + " parts, " + p.versions + " exports")
					+ ", by " + p.owner).withStyle(ChatFormatting.GRAY));
			source.sendSuccess(() -> line, false);
		}
		return 1;
	}

	private int info(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		Project p = visibleProject(source, StringArgumentType.getString(ctx, "name"));
		if (p == null) {
			return 0;
		}
		int missing = base.missingCount(p.dimension, p.box());
		source.sendSuccess(() -> Component.literal((p.isArea() ? "Protected area \"" : "Zone \"") + p.name + "\" by " + p.owner).withStyle(ChatFormatting.GOLD), false);
		source.sendSuccess(() -> Component.literal(" " + p.dimension + ", " + p.box().describe()), false);
		source.sendSuccess(() -> Component.literal(" Survival base: " + (missing == 0 ? "complete" : missing + " chunks still missing")
			+ ", exports: " + p.versions), false);
		for (Project.Part part : p.partsInOrder()) {
			source.sendSuccess(() -> Component.literal("  " + part.regionName() + ": " + part.box().describe()).withStyle(ChatFormatting.GRAY), false);
		}
		return 1;
	}

	private int show(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		Project p = visibleProject(ctx.getSource(), StringArgumentType.getString(ctx, "name"));
		if (p == null) {
			return 0;
		}
		showOutline(player, p.box());
		return 1;
	}

	private int delete(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		return reply(source, deleteZone(PlayerRef.of(source), StringArgumentType.getString(ctx, "name")));
	}

	// ------------------------------------------------------------------ export

	private int export(CommandContext<CommandSourceStack> ctx, String optionText) {
		CommandSourceStack source = ctx.getSource();
		Project p = visibleProject(source, StringArgumentType.getString(ctx, "name"));
		if (p == null) {
			return 0;
		}
		if (p.isArea()) {
			return fail(source, "\"" + p.name + "\" is a protected area; areas are not exported. Make a project zone for builds you want to export.");
		}
		Set<String> flags = new HashSet<>(List.of(optionText.toLowerCase(Locale.ROOT).trim().split("\\s+")));
		flags.remove("");
		for (String f : flags) {
			if (!Set.of("delta", "split", "noair").contains(f)) {
				return fail(source, "Unknown option \"" + f + "\". Options: delta, split, noair.");
			}
		}
		ServerLevel level = source.getServer().getLevel(net.minecraft.resources.ResourceKey.create(
			net.minecraft.core.registries.Registries.DIMENSION, net.minecraft.resources.ResourceLocation.parse(p.dimension)));
		if (level == null) {
			return fail(source, "The dimension " + p.dimension + " does not exist here.");
		}
		Exporter.Options options = new Exporter.Options(flags.contains("delta"), flags.contains("split"), !flags.contains("noair"));
		try {
			long start = System.currentTimeMillis();
			Exporter.Result result = exporter.export(level, p, options);
			projects.changed();
			LibraryVersion v = result.version();
			long ms = System.currentTimeMillis() - start;
			LOGGER.info("Exported {} v{} ({} bytes, {} ms)", p.name, v.version, v.size, ms);
			MutableComponent msg = Component.literal("Exported \"" + p.name + "\" as version " + v.version + (v.delta ? " (delta)" : "")
				+ ": " + v.blockCount + " blocks, " + (v.size / 1024) + " KB" + (v.partFiles.isEmpty() ? "" : ", plus " + v.partFiles.size() + " part files")
				+ ". Everyone can find it in /library (/unshare " + p.name + " makes it private). ").withStyle(ChatFormatting.GREEN);
			msg.append(Component.literal("[Download]").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
				.withClickEvent(new ClickEvent.RunCommand("/library download " + p.name + " " + v.version))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Download and place it (Mirrormatica)")))));
			source.sendSuccess(() -> msg, false);
			if (result.skippedOutsideParts() > 0) {
				source.sendSuccess(() -> Component.literal(result.skippedOutsideParts()
					+ " blocks lie outside all parts and were not exported. Add a part for them if they belong to the build.")
					.withStyle(ChatFormatting.YELLOW), false);
			}
			return 1;
		} catch (Exporter.ExportException e) {
			return fail(source, e.getMessage());
		} catch (IOException | RuntimeException e) {
			LOGGER.error("Export of {} failed", p.name, e);
			return fail(source, "Export failed: " + e.getMessage());
		}
	}

	// ------------------------------------------------------------------ parts

	private int partAdd(CommandContext<CommandSourceStack> ctx, BlockPos from, BlockPos to) throws CommandSyntaxException {
		CommandSourceStack source = ctx.getSource();
		ServerPlayer player = source.getPlayer();
		Project p = ownProject(source, StringArgumentType.getString(ctx, "zone"));
		if (p == null) {
			return 0;
		}
		if (p.isArea()) {
			return fail(source, "Protected areas have no parts.");
		}
		String name = ProjectStore.normalize(StringArgumentType.getString(ctx, "part"));
		if (!ProjectStore.NAME.matcher(name).matches()) {
			return fail(source, "Part names use a-z, 0-9, - and _ (max 32), e.g. redstone.");
		}
		if (p.part(name) != null) {
			return fail(source, "The zone already has a part called \"" + name + "\".");
		}
		if (p.parts.size() >= MAX_PARTS) {
			return fail(source, "A zone can have at most " + MAX_PARTS + " parts.");
		}
		Project.Box box = selection(player, from, to);
		if (box == null) {
			return fail(source, "Select the part with /project pos1 and /project pos2 first, or give the corners.");
		}
		String problem = addPart(p, name, box, nextOrder(p));
		if (problem != null) {
			return fail(source, problem);
		}
		projects.changed();
		source.sendSuccess(() -> Component.literal("Added part \"" + name + "\" to \"" + p.name + "\": " + box.describe() + ".")
			.withStyle(ChatFormatting.GREEN), false);
		return 1;
	}

	private static String addPart(Project p, String name, Project.Box box, int order) {
		if (!p.box().containsBox(box)) {
			return "The part must lie completely inside the zone (" + p.box().describe() + ").";
		}
		for (Project.Part other : p.parts) {
			if (other.box().intersects(box)) {
				return "This overlaps the part \"" + other.name + "\". Parts must not overlap.";
			}
		}
		Project.Part part = new Project.Part();
		part.name = name;
		part.order = order;
		part.min = box.minArray();
		part.max = box.maxArray();
		p.parts.add(part);
		return null;
	}

	private static int nextOrder(Project p) {
		int max = 0;
		for (Project.Part part : p.parts) {
			max = Math.max(max, part.order);
		}
		return max + 1;
	}

	private int partRemove(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		Project p = ownProject(source, StringArgumentType.getString(ctx, "zone"));
		if (p == null) {
			return 0;
		}
		Project.Part part = p.part(StringArgumentType.getString(ctx, "part"));
		if (part == null) {
			return fail(source, "No part \"" + StringArgumentType.getString(ctx, "part") + "\" in \"" + p.name + "\".");
		}
		p.parts.remove(part);
		projects.changed();
		source.sendSuccess(() -> Component.literal("Removed part \"" + part.name + "\".").withStyle(ChatFormatting.GREEN), false);
		return 1;
	}

	private int partList(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		Project p = visibleProject(source, StringArgumentType.getString(ctx, "zone"));
		if (p == null) {
			return 0;
		}
		if (p.parts.isEmpty()) {
			source.sendSuccess(() -> Component.literal("\"" + p.name + "\" has no parts; it is exported as one region."), false);
			return 1;
		}
		source.sendSuccess(() -> Component.literal("Parts of \"" + p.name + "\" in build order:").withStyle(ChatFormatting.GOLD), false);
		for (Project.Part part : p.partsInOrder()) {
			source.sendSuccess(() -> Component.literal(" " + part.regionName() + ": " + part.box().describe()), false);
		}
		return 1;
	}

	private int partOrder(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		Project p = ownProject(source, StringArgumentType.getString(ctx, "zone"));
		if (p == null) {
			return 0;
		}
		Project.Part part = p.part(StringArgumentType.getString(ctx, "part"));
		if (part == null) {
			return fail(source, "No part \"" + StringArgumentType.getString(ctx, "part") + "\" in \"" + p.name + "\".");
		}
		int position = IntegerArgumentType.getInteger(ctx, "position");
		List<Project.Part> ordered = new ArrayList<>(p.partsInOrder());
		ordered.remove(part);
		ordered.add(Math.min(position - 1, ordered.size()), part);
		for (int i = 0; i < ordered.size(); i++) {
			ordered.get(i).order = i + 1;
		}
		projects.changed();
		return partList(ctx);
	}

	private int partLayers(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		Project p = ownProject(source, StringArgumentType.getString(ctx, "zone"));
		if (p == null) {
			return 0;
		}
		if (p.isArea()) {
			return fail(source, "Protected areas have no parts.");
		}
		int height = IntegerArgumentType.getInteger(ctx, "height");
		Project.Box zone = p.box();
		int count = (zone.sizeY() + height - 1) / height;
		if (count > MAX_PARTS) {
			return fail(source, "That would be " + count + " parts; use a larger height.");
		}
		p.parts.clear();
		int order = 1;
		for (int y = zone.minY(); y <= zone.maxY(); y += height) {
			int top = Math.min(zone.maxY(), y + height - 1);
			addPart(p, "layer" + order, new Project.Box(zone.minX(), y, zone.minZ(), zone.maxX(), top, zone.maxZ()), order);
			order++;
		}
		projects.changed();
		int made = order - 1;
		source.sendSuccess(() -> Component.literal("Split \"" + p.name + "\" into " + made + " layers of " + height + " blocks, bottom first.")
			.withStyle(ChatFormatting.GREEN), false);
		return 1;
	}

	// ------------------------------------------------------------------ helpers

	/** Any zone: everyone can see and export every project. */
	private Project visibleProject(CommandSourceStack source, String name) {
		Project p = projects.get(name);
		if (p == null) {
			fail(source, "There is no zone called \"" + name + "\". See /project list.");
		}
		return p;
	}

	/** A zone the player may change: their own, or any for admins. */
	private Project ownProject(CommandSourceStack source, String name) {
		Project p = projects.get(name);
		PlayerRef who = PlayerRef.of(source);
		if (p == null || (!who.admin() && !p.ownerUuid.equals(who.uuid()))) {
			fail(source, "You have no zone called \"" + name + "\". See /project list.");
			return null;
		}
		return p;
	}

	private static int fail(CommandSourceStack source, String message) {
		source.sendFailure(Component.literal(message));
		return 0;
	}

	/** Outlines a box with particles for a few seconds (only the player sees them). */
	private static void showOutline(ServerPlayer player, Project.Box box) {
		ServerLevel level = player.level();
		DustParticleOptions dust = new DustParticleOptions(0x33CCFF, 1.5f);
		int step = Math.max(1, (int) Math.ceil(Math.max(box.sizeX(), Math.max(box.sizeY(), box.sizeZ())) / 48.0));
		double x0 = box.minX(), y0 = box.minY(), z0 = box.minZ();
		double x1 = box.maxX() + 1, y1 = box.maxY() + 1, z1 = box.maxZ() + 1;
		List<double[]> points = new ArrayList<>();
		for (double x = x0; x <= x1; x += step) {
			points.add(new double[] {x, y0, z0});
			points.add(new double[] {x, y1, z0});
			points.add(new double[] {x, y0, z1});
			points.add(new double[] {x, y1, z1});
		}
		for (double y = y0; y <= y1; y += step) {
			points.add(new double[] {x0, y, z0});
			points.add(new double[] {x1, y, z0});
			points.add(new double[] {x0, y, z1});
			points.add(new double[] {x1, y, z1});
		}
		for (double z = z0; z <= z1; z += step) {
			points.add(new double[] {x0, y0, z});
			points.add(new double[] {x1, y0, z});
			points.add(new double[] {x0, y1, z});
			points.add(new double[] {x1, y1, z});
		}
		for (int repeat = 0; repeat < 3; repeat++) {
			int delay = repeat * 20;
			player.level().getServer().schedule(new net.minecraft.server.TickTask(player.level().getServer().getTickCount() + delay, () -> {
				for (double[] pt : points) {
					level.sendParticles(player, dust, true, false, pt[0], pt[1], pt[2], 1, 0, 0, 0, 0);
				}
			}));
		}
	}
}
