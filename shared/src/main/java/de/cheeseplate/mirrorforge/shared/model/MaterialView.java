package de.cheeseplate.mirrorforge.shared.model;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The shared material list of one placement as clients and the mirror see it. Built by
 * {@link MaterialList#view()} on survival, which owns the lists; sent and stored as JSON.
 */
public final class MaterialView {
	/** Id of the {@link SharedPlacement}. */
	public String placementId = "";
	/** Time of the last count, 0 = never counted. */
	public long counted;
	/** {@link SharedPlacement#spot()} at that count; differs once the placement was moved. */
	public String countedAt = "";
	/** Items may be ticked off by hand. */
	public boolean handTicks;
	/** Containers marked as storage of this project. */
	public int chests;
	/** By item id, e.g. {@code minecraft:stone}. */
	public Map<String, Item> items = new LinkedHashMap<>();
	/** Player uuid -> item id -> how much of it came from this player. */
	public Map<String, Map<String, Integer>> players = new LinkedHashMap<>();

	public static final class Item {
		public int total;
		/** Not built yet, wrong blocks included. */
		public int missing;
		public int mismatched;
		/** Ticked off by hand; only counts while {@link MaterialView#handTicks} is on. */
		public boolean done;
		/** In marked containers. */
		public int stored;
		/** In the inventories of all players. */
		public int carried;

		public int built() {
			return Math.max(0, total - missing);
		}
	}

	/** Ticked off by hand, and that counts. */
	public boolean ticked(Item item) {
		return handTicks && item.done;
	}

	/** How much of an item is there: built, stored or carried, at most what is needed. */
	public int have(Item item) {
		if (ticked(item)) {
			return item.total;
		}
		return (int) Math.min(item.total, (long) item.built() + item.stored + item.carried);
	}

	/** Progress of the whole list from 0 to 1. */
	public double progress() {
		long total = 0;
		long have = 0;
		for (Item item : items.values()) {
			total += item.total;
			have += have(item);
		}
		return total == 0 ? 0 : (double) have / total;
	}
}
