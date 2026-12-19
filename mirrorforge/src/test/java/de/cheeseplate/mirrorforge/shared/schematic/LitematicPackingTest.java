package de.cheeseplate.mirrorforge.shared.schematic;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import org.junit.jupiter.api.Test;

class LitematicPackingTest {
	@Test
	void bitsMatchLitematica() {
		// palette size -> bits, as seen in real Litematica files
		assertEquals(2, LitematicWriter.bitsFor(1));
		assertEquals(2, LitematicWriter.bitsFor(2));
		assertEquals(2, LitematicWriter.bitsFor(4));
		assertEquals(3, LitematicWriter.bitsFor(5));
		assertEquals(6, LitematicWriter.bitsFor(54));
		assertEquals(8, LitematicWriter.bitsFor(255));
		assertEquals(9, LitematicWriter.bitsFor(412));
	}

	@Test
	void packedLengthSpansLongs() {
		// 22113 entries with 2 bits -> 692 longs; 35200 entries with 6 bits -> 3300 longs (real files)
		assertEquals(692, LitematicWriter.pack(new int[22113], 2).length);
		assertEquals(3300, LitematicWriter.pack(new int[35200], 6).length);
		assertEquals(6812, LitematicWriter.pack(new int[48438], 9).length);
	}

	@Test
	void roundTrip() {
		Random random = new Random(42);
		for (int bits = 2; bits <= 12; bits++) {
			int[] values = new int[5000];
			for (int i = 0; i < values.length; i++) {
				values[i] = random.nextInt(1 << bits);
			}
			assertArrayEquals(values, LitematicWriter.unpack(LitematicWriter.pack(values, bits), bits, values.length), "bits " + bits);
		}
	}
}
