package de.cheeseplate.mirrorforge.shared.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The shared material list of one placement, as survival keeps it. What the players have
 * collected is what lies in marked containers plus what they carry.
 *
 * <p>Stored as JSON, so it is a plain Gson class.
 */
public final class MaterialList {
	/** Most different items in one list. */
	public static final int MAX_ITEMS = 2_000;

	public String placementId = "";
	public long counted;
	public String countedAt = "";
	public boolean handTicks;
	public Map<String, Item> items = new LinkedHashMap<>();
	public List<Chest> chests = new ArrayList<>();
	/** By player uuid. */
	public Map<String, Player> players = new LinkedHashMap<>();

	public static final class Item {
		public int total;
		public int missing;
		public int mismatched;
		public boolean done;
	}

	/** A marked container; a double chest is two of them. */
	public static final class Chest {
		public String dimension = "";
		public int[] pos = new int[3];
		/** Position of the {@link ProjectSign} that marked it, null if a player did with the button. */
		public int[] sign;
		/** Contents when it was last loaded. */
		public Map<String, Integer> contents = new HashMap<>();

		public boolean isAt(String dimension, int[] pos) {
			return this.dimension.equals(dimension) && Arrays.equals(this.pos, pos);
		}
	}

	public static final class Player {
		/** Put into marked containers by this player. */
		public Map<String, Integer> delivered = new HashMap<>();
		/** Taken out of them and still carried: not collected by this player. */
		public Map<String, Integer> takenOut = new HashMap<>();
		/** In the inventory when the player was last online. */
		public Map<String, Integer> carried = new HashMap<>();
	}

	public Chest chestAt(String dimension, int[] pos) {
		for (Chest chest : chests) {
			if (chest.isAt(dimension, pos)) {
				return chest;
			}
		}
		return null;
	}

	/** Takes a new count. Ticks stay with their item. */
	public void count(Map<String, Item> counts, String spot, long now) {
		for (Map.Entry<String, Item> e : counts.entrySet()) {
			Item before = items.get(e.getKey());
			e.getValue().done = before != null && before.done;
		}
		items = new LinkedHashMap<>(counts);
		countedAt = spot;
		counted = now;
	}

	/**
	 * A player changed a marked container by hand. What a player puts back after taking it out
	 * does not count as delivered again.
	 *
	 * @param change items put in (positive) or taken out (negative)
	 */
	public void moved(String uuid, Map<String, Integer> change) {
		change.forEach((item, amount) -> {
			if (amount == 0 || !items.containsKey(item)) {
				return;
			}
			Player player = players.computeIfAbsent(uuid, id -> new Player());
			if (amount < 0) {
				player.takenOut.merge(item, -amount, Integer::sum);
				return;
			}
			int putBack = Math.min(amount, player.takenOut.getOrDefault(item, 0));
			set(player.takenOut, item, player.takenOut.getOrDefault(item, 0) - putBack);
			if (amount > putBack) {
				player.delivered.merge(item, amount - putBack, Integer::sum);
			}
		});
	}

	/** Sets what a player carries now. */
	public void carries(String uuid, Map<String, Integer> inventory) {
		Player player = players.get(uuid);
		if (player == null) {
			if (items.keySet().stream().noneMatch(inventory::containsKey)) {
				return;
			}
			player = new Player();
			players.put(uuid, player);
		}
		player.carried.clear();
		for (String item : items.keySet()) {
			set(player.carried, item, inventory.getOrDefault(item, 0));
		}
		// What was taken out and is gone from the inventory was used up, usually built.
		Map<String, Integer> carried = player.carried;
		player.takenOut.replaceAll((item, amount) -> Math.min(amount, carried.getOrDefault(item, 0)));
		player.takenOut.values().removeIf(amount -> amount <= 0);
	}

	/** What everyone gets to see. */
	public MaterialView view() {
		MaterialView view = new MaterialView();
		view.placementId = placementId;
		view.counted = counted;
		view.countedAt = countedAt;
		view.handTicks = handTicks;
		view.chests = chests.size();
		items.forEach((id, item) -> {
			MaterialView.Item v = new MaterialView.Item();
			v.total = item.total;
			v.missing = item.missing;
			v.mismatched = item.mismatched;
			v.done = item.done;
			for (Chest chest : chests) {
				v.stored += chest.contents.getOrDefault(id, 0);
			}
			for (Player player : players.values()) {
				v.carried += player.carried.getOrDefault(id, 0);
			}
			view.items.put(id, v);
		});
		players.forEach((uuid, player) -> {
			Map<String, Integer> share = new LinkedHashMap<>();
			for (String id : items.keySet()) {
				int own = Math.max(0, player.carried.getOrDefault(id, 0) - player.takenOut.getOrDefault(id, 0));
				set(share, id, player.delivered.getOrDefault(id, 0) + own);
			}
			if (!share.isEmpty()) {
				view.players.put(uuid, share);
			}
		});
		return view;
	}

	private static void set(Map<String, Integer> map, String item, int amount) {
		if (amount > 0) {
			map.put(item, amount);
		} else {
			map.remove(item);
		}
	}
}
