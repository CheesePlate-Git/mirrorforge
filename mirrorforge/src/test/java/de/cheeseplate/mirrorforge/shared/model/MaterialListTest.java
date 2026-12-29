package de.cheeseplate.mirrorforge.shared.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MaterialListTest {
	private static final String STONE = "minecraft:stone";
	private static final String DIRT = "minecraft:dirt";
	private static final String A = "player-a";
	private static final String B = "player-b";

	private MaterialList list;
	private MaterialList.Chest chest;

	@BeforeEach
	void setUp() {
		list = new MaterialList();
		list.count(counts(1000, 1000), "0,0,0,NONE,NONE", 1);
		chest = new MaterialList.Chest();
		list.chests.add(chest);
	}

	private static Map<String, MaterialList.Item> counts(int total, int missing) {
		MaterialList.Item item = new MaterialList.Item();
		item.total = total;
		item.missing = missing;
		return new HashMap<>(Map.of(STONE, item));
	}

	/** What the server does: a click moves items between inventory and chest, then the scan runs. */
	private void puts(String player, int amount, int carriedAfter) {
		chest.contents.merge(STONE, amount, Integer::sum);
		list.moved(player, Map.of(STONE, amount));
		list.carries(player, Map.of(STONE, carriedAfter));
	}

	private int share(String player) {
		return list.view().players.getOrDefault(player, Map.of()).getOrDefault(STONE, 0);
	}

	private int have() {
		MaterialView view = list.view();
		return view.have(view.items.get(STONE));
	}

	@Test
	void carriedAndStoredAddUp() {
		list.carries(A, Map.of(STONE, 100, DIRT, 5));
		list.carries(B, Map.of(STONE, 50));
		assertEquals(150, have());
		puts(A, 100, 0);
		assertEquals(150, have());
		assertEquals(100, share(A));
		assertEquals(50, share(B));
		assertFalse(list.view().players.get(A).containsKey(DIRT));
	}

	@Test
	void inAndOutEarnsNothing() {
		puts(A, 100, 0);
		for (int i = 0; i < 3; i++) {
			puts(A, -100, 100);
			assertEquals(100, share(A));
			puts(A, 100, 0);
			assertEquals(100, share(A));
		}
		assertEquals(100, have());
	}

	@Test
	void takingWhatOthersCollectedEarnsNothing() {
		puts(A, 100, 0);
		puts(B, -100, 100);
		assertEquals(100, share(A));
		assertEquals(0, share(B));
		assertEquals(100, have());
	}

	@Test
	void builderEarnsAgainAfterUsingUpTheItems() {
		puts(A, 100, 0);
		puts(B, -100, 100);
		list.carries(B, Map.of()); // placed
		list.carries(B, Map.of(STONE, 30)); // freshly collected
		assertEquals(30, share(B));
		puts(B, 30, 0);
		assertEquals(30, share(B));
	}

	@Test
	void neverMoreThanNeeded() {
		list.count(counts(1000, 400), "", 2);
		puts(A, 5000, 0);
		assertEquals(1000, have());
		assertEquals(1.0, list.view().progress());
	}

	@Test
	void builtCountsForTheProgress() {
		list.count(counts(1000, 400), "", 2);
		assertEquals(600, have());
		assertEquals(0.6, list.view().progress(), 1e-9);
	}

	@Test
	void newCountKeepsTicksAndAmounts() {
		puts(A, 100, 0);
		list.items.get(STONE).done = true;
		list.count(counts(1000, 900), "1,2,3,NONE,NONE", 5);
		assertTrue(list.items.get(STONE).done);
		assertEquals(100, share(A));
		assertEquals(5, list.view().counted);
		assertEquals("1,2,3,NONE,NONE", list.view().countedAt);
	}

	@Test
	void ticksOnlyCountWhileSwitchedOn() {
		list.items.get(STONE).done = true;
		assertEquals(0, have());
		list.handTicks = true;
		assertEquals(1000, have());
	}

	@Test
	void otherItemsAreIgnored() {
		list.moved(A, Map.of(DIRT, 64));
		list.carries(A, Map.of(DIRT, 64));
		assertTrue(list.players.isEmpty());
	}

	@Test
	void survivesJson() {
		puts(A, 100, 7);
		chest.dimension = "minecraft:overworld";
		chest.pos = new int[] {1, 2, 3};
		MaterialList copy = LibraryData.GSON.fromJson(LibraryData.GSON.toJson(list), MaterialList.class);
		assertEquals(LibraryData.GSON.toJson(list.view()), LibraryData.GSON.toJson(copy.view()));
		assertEquals(chest.contents, copy.chestAt("minecraft:overworld", new int[] {1, 2, 3}).contents);
		assertNull(copy.chestAt("minecraft:the_nether", new int[] {1, 2, 3}));
	}

	@Test
	void signNameMayBeSpreadOverLines() {
		assertEquals(ProjectSign.key("Storage Hall North"), ProjectSign.key("storage Hall" + "" + "North "));
		assertNotEquals(ProjectSign.key("Storage"), ProjectSign.key("Storage 2"));
		assertEquals("", ProjectSign.key("   "));
	}

	@Test
	void signCoversThreeByThreeFromItsLevelDown() {
		int[] sign = {10, 64, -5};
		assertTrue(ProjectSign.covers(sign, new int[] {11, 64, -6}));
		assertTrue(ProjectSign.covers(sign, new int[] {9, -64, -4}));
		assertFalse(ProjectSign.covers(sign, new int[] {12, 60, -5}));
		assertFalse(ProjectSign.covers(sign, new int[] {10, 60, -7}));
		assertFalse(ProjectSign.covers(sign, new int[] {10, 65, -5}));
	}
}
