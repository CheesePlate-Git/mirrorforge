package de.cheeseplate.mirrorforge.link;

import com.google.gson.reflect.TypeToken;
import de.cheeseplate.mirrorforge.link.mixin.CompoundContainerAccessor;
import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import de.cheeseplate.mirrorforge.shared.model.MaterialList;
import de.cheeseplate.mirrorforge.shared.model.ProjectSign;
import de.cheeseplate.mirrorforge.shared.model.SharedPlacement;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import de.cheeseplate.mirrorforge.shared.server.LibraryWire;
import de.cheeseplate.mirrorforge.shared.server.MaterialViews;
import de.cheeseplate.mirrorforge.shared.server.PlacementService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerBlockEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared material lists of shared placements. Survival owns them, because the build, the marked
 * containers and the inventories are here; the mirror gets a copy. Everything runs on the server
 * thread.
 */
public final class MaterialTracker {
	private static final Logger LOGGER = LoggerFactory.getLogger("MirrorLink");
	private static final int SCAN_TICKS = 100;
	private static final int SAVE_TICKS = 600;
	private static final int MAX_CHESTS = 500;

	/** All signs in loaded chunks. */
	private static final Set<SignBlockEntity> SIGNS = new HashSet<>();

	private static MaterialTracker instance;

	private final MinecraftServer server;
	private final PlacementService placements;
	private final PlacementService.Remote mirror;
	private final MaterialViews views;
	private final Path file;
	private final Map<String, MaterialList> lists = new LinkedHashMap<>();
	private int ticks;
	private boolean unsaved;

	/** Lists the mirror does not have in their current state. */
	private final Set<String> forMirror = new HashSet<>();
	private boolean mirrorOutdated = true;
	private boolean mirrorBusy;
	private boolean mirrorWasConnected;
	/** Tick of the next try after a failed one. */
	private int mirrorRetry;
	/** The connected mirror is too old for material lists. */
	private boolean mirrorRefuses;

	MaterialTracker(MinecraftServer server, PlacementService placements, PlacementService.Remote mirror) {
		this.server = server;
		this.placements = placements;
		this.mirror = mirror;
		this.views = new MaterialViews(server, null);
		this.file = placements.folder().resolve("materials.json");
		Map<String, MaterialList> saved = MaterialViews.read(file, new TypeToken<Map<String, MaterialList>>() {
		});
		if (saved != null) {
			lists.putAll(saved);
		}
		publish();
		ServerTickEvents.END_SERVER_TICK.register(s -> tick());
		ServerPlayNetworking.registerGlobalReceiver(Payloads.MaterialOp.TYPE, (payload, context) -> onOp(context.player(), payload));
		instance = this;
	}

	/** Before the server starts, so that signs in chunks loaded early are known too. */
	static void watchSigns() {
		ServerBlockEntityEvents.BLOCK_ENTITY_LOAD.register((block, level) -> {
			if (block instanceof SignBlockEntity sign) {
				SIGNS.add(sign);
			}
		});
		ServerBlockEntityEvents.BLOCK_ENTITY_UNLOAD.register((block, level) -> {
			if (block instanceof SignBlockEntity sign) {
				SIGNS.remove(sign);
			}
		});
	}

	/** For the container mixin; null before the server has started. */
	public static MaterialTracker get() {
		return instance;
	}

	void sendAll(ServerPlayer player) {
		views.sendAll(player);
	}

	void stop() {
		instance = null;
		SIGNS.clear();
		save();
	}

	private void tick() {
		ticks++;
		if (ticks % SCAN_TICKS == 0) {
			dropRemovedPlacements();
			scan();
			publish();
		}
		if (ticks % SAVE_TICKS == 0) {
			save();
		}
		sendToMirror();
	}

	private void save() {
		if (unsaved) {
			MaterialViews.write(file, lists);
			unsaved = false;
		}
	}

	// ------------------------------------------------------------------ counting

	private void dropRemovedPlacements() {
		if (lists.isEmpty()) {
			return;
		}
		Set<String> ids = new HashSet<>();
		for (SharedPlacement p : placements.list()) {
			ids.add(p.id);
		}
		lists.keySet().retainAll(ids);
	}

	/** Reads marked containers in loaded chunks and the inventories of online players. */
	private void scan() {
		if (lists.isEmpty()) {
			return;
		}
		readSigns();
		for (MaterialList list : lists.values()) {
			list.chests.removeIf(chest -> !read(chest));
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (player.isCreative()) {
				continue; // endless items are nothing collected
			}
			Map<String, Integer> carried = contents(player.getInventory());
			add(carried, player.containerMenu.getCarried());
			for (MaterialList list : lists.values()) {
				list.carries(player.getUUID().toString(), carried);
			}
		}
	}

	/** Updates the contents of a marked container; false if the container is gone. */
	private boolean read(MaterialList.Chest chest) {
		LevelChunk chunk = loadedChunk(chest.dimension, chest.pos[0], chest.pos[2]);
		if (chunk == null) {
			return true; // not loaded: nothing changed there
		}
		BlockEntity block = chunk.getBlockEntity(new BlockPos(chest.pos[0], chest.pos[1], chest.pos[2]));
		if (!(block instanceof BaseContainerBlockEntity container)) {
			return false;
		}
		chest.contents = contents(container);
		return true;
	}

	/** The chunk of a block position, or null while it is not loaded. */
	private LevelChunk loadedChunk(String dimension, int x, int z) {
		for (ServerLevel level : server.getAllLevels()) {
			if (level.dimension().identifier().toString().equals(dimension)) {
				return level.getChunkSource().getChunkNow(x >> 4, z >> 4);
			}
		}
		return null;
	}

	private static Map<String, Integer> contents(Container container) {
		Map<String, Integer> counts = new HashMap<>();
		for (int slot = 0; slot < container.getContainerSize(); slot++) {
			add(counts, container.getItem(slot));
		}
		return counts;
	}

	/** Filled shulker boxes and bundles count as what is inside, like in Litematica. */
	private static void add(Map<String, Integer> counts, ItemStack stack) {
		if (stack.isEmpty()) {
			return;
		}
		List<ItemStack> inside = new ArrayList<>();
		var box = stack.get(DataComponents.CONTAINER);
		if (box != null) {
			box.nonEmptyItemCopyStream().forEach(inside::add);
		}
		var bundle = stack.get(DataComponents.BUNDLE_CONTENTS);
		if (bundle != null) {
			bundle.itemCopies().forEach(inside::add);
		}
		if (inside.isEmpty()) {
			counts.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
			return;
		}
		for (ItemStack content : inside) {
			add(counts, content);
		}
	}

	// ------------------------------------------------------------------ marked containers

	/** The blocks behind an open chest or barrel; empty for everything else, e.g. ender chests. */
	private static List<BaseContainerBlockEntity> blocks(AbstractContainerMenu menu) {
		List<BaseContainerBlockEntity> blocks = new ArrayList<>();
		if (menu instanceof ChestMenu chest) {
			List<Container> parts = chest.getContainer() instanceof CompoundContainer both
				? List.of(((CompoundContainerAccessor) both).mirrorlink$first(), ((CompoundContainerAccessor) both).mirrorlink$second())
				: List.of(chest.getContainer());
			for (Container part : parts) {
				if (part instanceof BaseContainerBlockEntity block && block.getLevel() != null) {
					blocks.add(block);
				}
			}
		}
		return blocks;
	}

	private static String dimension(BlockEntity block) {
		return block.getLevel().dimension().identifier().toString();
	}

	private static int[] position(BlockEntity block) {
		BlockPos pos = block.getBlockPos();
		return new int[] {pos.getX(), pos.getY(), pos.getZ()};
	}

	private MaterialList listOf(List<BaseContainerBlockEntity> blocks) {
		for (BaseContainerBlockEntity block : blocks) {
			for (MaterialList list : lists.values()) {
				if (list.chestAt(dimension(block), position(block)) != null) {
					return list;
				}
			}
		}
		return null;
	}

	/**
	 * Marks a container for one list, or for none.
	 *
	 * @param sign position of the sign that marks it, null for a player
	 */
	private void mark(List<BaseContainerBlockEntity> blocks, MaterialList target, int[] sign) {
		for (BaseContainerBlockEntity block : blocks) {
			for (MaterialList list : lists.values()) {
				list.chests.removeIf(chest -> chest.isAt(dimension(block), position(block)));
			}
			if (target != null && target.chests.size() < MAX_CHESTS) {
				MaterialList.Chest chest = new MaterialList.Chest();
				chest.dimension = dimension(block);
				chest.pos = position(block);
				chest.sign = sign;
				chest.contents = contents(block);
				target.chests.add(chest);
			}
		}
	}

	/** Marks what is not marked yet. A marked half of a double chest decides for the other one. */
	private void markRest(List<BaseContainerBlockEntity> blocks, MaterialList target, int[] sign) {
		MaterialList owner = listOf(blocks);
		if (owner != null) {
			target = owner;
			for (BaseContainerBlockEntity block : blocks) {
				MaterialList.Chest half = owner.chestAt(dimension(block), position(block));
				if (half != null) {
					sign = half.sign;
				}
			}
		}
		for (BaseContainerBlockEntity block : blocks) {
			if (target.chestAt(dimension(block), position(block)) == null) {
				mark(List.of(block), target, sign);
			}
		}
	}

	// ------------------------------------------------------------------ project signs

	/** Marks the containers at project signs and releases those whose sign is gone. */
	private void readSigns() {
		Map<String, MaterialList> byName = new HashMap<>();
		for (SharedPlacement p : placements.list()) {
			MaterialList list = lists.get(p.id);
			String key = ProjectSign.key(p.name);
			if (list != null && !key.isEmpty()) {
				byName.putIfAbsent(key, list);
			}
		}
		record Covered(List<BaseContainerBlockEntity> blocks, MaterialList list, int[] sign) {
		}
		List<Covered> covered = new ArrayList<>();
		Set<String> places = new HashSet<>();
		for (SignBlockEntity sign : SIGNS) {
			MaterialList list = byName.get(textOf(sign, SignTextSlot.FRONT));
			if (list == null) {
				list = byName.get(textOf(sign, SignTextSlot.BACK));
			}
			if (list == null) {
				continue;
			}
			for (BaseContainerBlockEntity block : containersAt(sign)) {
				List<BaseContainerBlockEntity> blocks = halves(block);
				covered.add(new Covered(blocks, list, position(sign)));
				for (BaseContainerBlockEntity half : blocks) {
					places.add(place(list, dimension(half), position(half)));
				}
			}
		}
		for (MaterialList list : lists.values()) {
			list.chests.removeIf(chest -> chest.sign != null && !places.contains(place(list, chest.dimension, chest.pos))
				&& loadedChunk(chest.dimension, chest.pos[0], chest.pos[2]) != null && !chunksAt(chest.dimension, chest.sign).contains(null));
		}
		for (Covered c : covered) {
			markRest(c.blocks, c.list, c.sign);
		}
	}

	private static String textOf(SignBlockEntity sign, SignTextSlot side) {
		StringBuilder text = new StringBuilder();
		for (Component line : sign.getText(side).getMessages(false)) {
			text.append(line.getString());
		}
		return ProjectSign.key(text.toString());
	}

	private static String place(MaterialList list, String dimension, int[] pos) {
		return list.placementId + " " + dimension + " " + pos[0] + " " + pos[1] + " " + pos[2];
	}

	/** The one to four chunks of a sign's 3x3 area; null for each that is not loaded. */
	private Set<LevelChunk> chunksAt(String dimension, int[] sign) {
		Set<LevelChunk> chunks = new HashSet<>();
		for (int x = -1; x <= 1; x += 2) {
			for (int z = -1; z <= 1; z += 2) {
				chunks.add(loadedChunk(dimension, sign[0] + x, sign[2] + z));
			}
		}
		return chunks;
	}

	private List<BaseContainerBlockEntity> containersAt(SignBlockEntity sign) {
		List<BaseContainerBlockEntity> containers = new ArrayList<>();
		for (LevelChunk chunk : chunksAt(dimension(sign), position(sign))) {
			if (chunk == null) {
				continue;
			}
			for (BlockEntity block : chunk.getBlockEntities().values()) {
				if ((block instanceof ChestBlockEntity || block instanceof BarrelBlockEntity) && ProjectSign.covers(position(sign), position(block))) {
					containers.add((BaseContainerBlockEntity) block);
				}
			}
		}
		return containers;
	}

	/** A container and, for a double chest, its other half. */
	private List<BaseContainerBlockEntity> halves(BaseContainerBlockEntity block) {
		if (block instanceof ChestBlockEntity && block.getBlockState().getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
			BlockPos pos = ChestBlock.getConnectedBlockPos(block.getBlockPos(), block.getBlockState());
			LevelChunk chunk = loadedChunk(dimension(block), pos.getX(), pos.getZ());
			if (chunk != null && chunk.getBlockEntity(pos) instanceof ChestBlockEntity other) {
				return List.of(block, other);
			}
		}
		return List.of(block);
	}

	// ------------------------------------------------------------------ deliveries

	/** Before a click in a container: its contents, or null if it is not marked. */
	public Map<String, Integer> beforeClick(AbstractContainerMenu menu, ServerPlayer player) {
		if (lists.isEmpty() || player.isCreative()) {
			return null;
		}
		List<BaseContainerBlockEntity> blocks = blocks(menu);
		return blocks.isEmpty() || listOf(blocks) == null ? null : contents(((ChestMenu) menu).getContainer());
	}

	/** After that click: what changed goes to the player's account. */
	public void afterClick(AbstractContainerMenu menu, ServerPlayer player, Map<String, Integer> before) {
		List<BaseContainerBlockEntity> blocks = blocks(menu);
		MaterialList list = listOf(blocks);
		if (list == null) {
			return;
		}
		Map<String, Integer> change = contents(((ChestMenu) menu).getContainer());
		before.forEach((item, amount) -> change.merge(item, -amount, Integer::sum));
		change.values().removeIf(amount -> amount == 0);
		if (change.isEmpty()) {
			return;
		}
		markRest(blocks, list, null); // a second chest may have been placed next to a marked one
		list.moved(player.getUUID().toString(), change);
		unsaved = true;
	}

	// ------------------------------------------------------------------ players

	private void onOp(ServerPlayer player, Payloads.MaterialOp op) {
		Payloads.MaterialEdit edit;
		try {
			edit = LibraryData.GSON.fromJson(Payloads.unpack(op.data()), Payloads.MaterialEdit.class);
		} catch (RuntimeException e) {
			return;
		}
		if (edit == null) {
			return;
		}
		if (op.op().equals("chest-ask") || op.op().equals("chest")) {
			onChest(player, op);
			return;
		}
		SharedPlacement placement = null;
		for (SharedPlacement p : placements.list()) {
			if (p.id.equals(op.placementId())) {
				placement = p;
			}
		}
		if (placement == null) {
			return;
		}
		MaterialList list = lists.get(placement.id);
		if (op.op().equals("sync")) {
			if (edit.on && list == null) {
				list = new MaterialList();
				list.placementId = placement.id;
				lists.put(placement.id, list);
			} else if (!edit.on) {
				lists.remove(placement.id);
			}
		} else if (list == null) {
			return;
		} else {
			switch (op.op()) {
				case "count" -> {
					Map<String, MaterialList.Item> counts = readCounts(edit.counts);
					if (counts == null) {
						return;
					}
					list.count(counts, placement.spot(), System.currentTimeMillis());
				}
				case "hand" -> list.handTicks = edit.on;
				case "done" -> {
					MaterialList.Item item = list.items.get(edit.item);
					if (item == null || !list.handTicks) {
						return;
					}
					item.done = edit.on;
				}
				default -> {
					return;
				}
			}
		}
		scan();
		publish();
	}

	private void onChest(ServerPlayer player, Payloads.MaterialOp op) {
		List<BaseContainerBlockEntity> blocks = blocks(player.containerMenu);
		if (blocks.isEmpty()) {
			return;
		}
		if (op.op().equals("chest")) {
			mark(blocks, lists.get(op.placementId()), null);
			scan();
			publish();
		} else {
			readSigns(); // so that the first items put into a new chest count for the player
		}
		MaterialList list = listOf(blocks);
		ServerPlayNetworking.send(player, new Payloads.ChestMark(player.containerMenu.containerId, list == null ? "" : list.placementId));
	}

	/** Checks counts from a client; null if they make no sense. */
	private static Map<String, MaterialList.Item> readCounts(Map<String, int[]> counts) {
		if (counts == null || counts.isEmpty() || counts.size() > MaterialList.MAX_ITEMS) {
			return null;
		}
		Map<String, MaterialList.Item> items = new LinkedHashMap<>();
		for (Map.Entry<String, int[]> e : counts.entrySet()) {
			Identifier id = Identifier.tryParse(e.getKey());
			int[] c = e.getValue();
			if (id == null || !BuiltInRegistries.ITEM.containsKey(id) || c == null || c.length != 3
				|| c[0] <= 0 || c[1] < 0 || c[1] > c[0] || c[2] < 0) {
				return null;
			}
			MaterialList.Item item = new MaterialList.Item();
			item.total = c[0];
			item.missing = c[1];
			item.mismatched = c[2];
			items.put(id.toString(), item);
		}
		return items;
	}

	// ------------------------------------------------------------------ showing

	/** Sends what changed to the players here and notes it for the mirror. */
	private void publish() {
		boolean changed = views.keepOnly(lists.keySet());
		for (MaterialList list : lists.values()) {
			if (views.put(list.view())) {
				forMirror.add(list.placementId);
				changed = true;
			}
		}
		if (changed) {
			mirrorOutdated = true;
			unsaved = true;
		}
	}

	private void sendToMirror() {
		boolean connected = mirror.connected();
		if (connected != mirrorWasConnected) {
			mirrorWasConnected = connected;
			mirrorRefuses = false;
			// It may be another state than the one we knew: send everything again.
			forMirror.addAll(lists.keySet());
			mirrorOutdated = true;
		}
		if (!connected || !mirrorOutdated || mirrorBusy || mirrorRefuses || ticks < mirrorRetry) {
			return;
		}
		mirrorBusy = true;
		mirrorOutdated = false;
		Set<String> sent = new HashSet<>(forMirror);
		forMirror.clear();
		mirror.request(PlacementService.OP_MATERIALS, views.message(sent).toString(), new byte[0])
			.whenComplete((answer, error) -> server.execute(() -> {
				mirrorBusy = false;
				String problem = error != null || answer == null ? "!" : LibraryWire.readMessage(answer.json());
				if (!problem.startsWith("!")) {
					return;
				}
				forMirror.addAll(sent);
				mirrorOutdated = true;
				mirrorRetry = ticks + SCAN_TICKS;
				if (problem.startsWith("!Unknown request")) {
					mirrorRefuses = true;
					LOGGER.info("The mirror does not know material lists yet; they only show on this server");
				}
			}));
	}
}
