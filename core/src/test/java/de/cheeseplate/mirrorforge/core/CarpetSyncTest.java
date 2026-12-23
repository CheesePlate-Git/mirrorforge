package de.cheeseplate.mirrorforge.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.cheeseplate.mirrorforge.core.Messages.CarpetRule;
import de.cheeseplate.mirrorforge.core.Messages.CarpetUpdate;
import de.cheeseplate.mirrorforge.core.Messages.LogSubscription;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CarpetSyncTest {
	/** A server with a stand-in for Carpet, which reports every change to the sync like the real one. */
	private static final class Server implements CarpetSync.Carpet {
		final Map<String, CarpetRule> rules = new HashMap<>();
		final Map<String, String> logs = new HashMap<>();
		final Deque<byte[]> sent = new ArrayDeque<>();
		final List<String> messages = new ArrayList<>();
		final CarpetSync sync;
		boolean linked = true;

		Server(boolean survival, String... ruleNames) {
			for (String name : ruleNames) {
				rules.put(name, new CarpetRule("carpet", name, "false", null));
			}
			sync = new CarpetSync(survival, this, update -> {
				if (linked) {
					sent.add(update.encode());
				}
			}, messages::add);
		}

		void set(String name, String value, String saved) {
			CarpetRule rule = new CarpetRule("carpet", name, value, saved);
			rules.put(name, rule);
			sync.ruleChanged(rule);
		}

		void log(String player, String logger, String option) {
			logs.put(player + " " + logger, option);
			sync.subscriptionChanged(new LogSubscription(player, logger, true, option));
		}

		void unlog(String player, String logger) {
			logs.remove(player + " " + logger);
			sync.subscriptionChanged(new LogSubscription(player, logger, false, null));
		}

		String value(String name) {
			return rules.get(name).value();
		}

		@Override
		public List<CarpetRule> rules() {
			return List.copyOf(rules.values());
		}

		@Override
		public boolean apply(CarpetRule now, CarpetRule wanted) {
			if (wanted.value().equals("bad")) {
				return false;
			}
			set(wanted.name(), wanted.value(), wanted.saved());
			return true;
		}

		@Override
		public boolean apply(LogSubscription wanted) {
			if (wanted.logger().equals("unknown")) {
				return false;
			}
			if (wanted.subscribed()) {
				log(wanted.player(), wanted.logger(), wanted.option());
			} else {
				unlog(wanted.player(), wanted.logger());
			}
			return true;
		}
	}

	private final Server survival = new Server(true, "tnt", "xp");
	private final Server mirror = new Server(false, "tnt", "xp");

	/** Delivers everything until nobody has anything left to say; returns the number of updates. */
	private int deliver() throws IOException {
		int count = 0;
		while (!survival.sent.isEmpty() || !mirror.sent.isEmpty()) {
			assertTrue(++count < 20, "the servers keep answering each other");
			if (!survival.sent.isEmpty()) {
				mirror.sync.receive(CarpetUpdate.decode(survival.sent.poll()));
			} else {
				survival.sync.receive(CarpetUpdate.decode(mirror.sent.poll()));
			}
		}
		return count;
	}

	private void connect() throws IOException {
		survival.linked = true;
		mirror.linked = true;
		survival.sync.connected();
		deliver();
	}

	private void disconnect() {
		survival.linked = false;
		mirror.linked = false;
	}

	@Test
	void updateRoundTrip() throws IOException {
		CarpetUpdate update = new CarpetUpdate(true, 7, 3,
			List.of(new CarpetRule("carpet", "tnt", "true", null), new CarpetRule("addon", "motd", "a b", "c")),
			List.of(new LogSubscription("Steve", "tps", true, null), new LogSubscription("Alex", "tnt", false, null),
				new LogSubscription("Alex", "mobcaps", true, "nether")));
		assertEquals(update, CarpetUpdate.decode(update.encode()));
	}

	@Test
	void changesGoBothWaysWithoutEcho() throws IOException {
		connect();
		survival.set("tnt", "true", null);
		assertEquals(1, deliver());
		assertEquals("true", mirror.value("tnt"));

		mirror.set("xp", "true", "true");
		assertEquals(1, deliver());
		assertEquals(new CarpetRule("carpet", "xp", "true", "true"), survival.rules.get("xp"));

		mirror.log("Steve", "tps", null);
		survival.log("Steve", "mobcaps", "nether");
		assertEquals(2, deliver());
		assertTrue(survival.logs.containsKey("Steve tps"));
		assertEquals("nether", mirror.logs.get("Steve mobcaps"));

		mirror.unlog("Steve", "mobcaps");
		assertEquals(1, deliver());
		assertEquals(java.util.Set.of("Steve tps"), survival.logs.keySet());
	}

	@Test
	void survivalWinsWhenBothChangeAtOnce() throws IOException {
		connect();
		survival.set("tnt", "1", null);
		mirror.set("tnt", "2", null);
		survival.log("Steve", "tnt", "brief");
		mirror.log("Steve", "tnt", "full");
		deliver();
		assertEquals("1", survival.value("tnt"));
		assertEquals("1", mirror.value("tnt"));
		assertEquals("brief", survival.logs.get("Steve tnt"));
		assertEquals("brief", mirror.logs.get("Steve tnt"));

		// The mirror knows survival's value now, so its next change counts again.
		mirror.set("tnt", "3", null);
		deliver();
		assertEquals("3", survival.value("tnt"));
	}

	@Test
	void survivalWinsAfterReconnect() throws IOException {
		connect();
		disconnect();
		survival.set("tnt", "true", "true");
		mirror.set("tnt", "7", null);
		mirror.set("xp", "7", "7");
		survival.log("Steve", "tnt", "brief");
		survival.unlog("Steve", "tnt");
		mirror.log("Steve", "tnt", "full");
		connect();
		assertEquals(survival.rules, mirror.rules);
		assertEquals(new CarpetRule("carpet", "tnt", "true", "true"), mirror.rules.get("tnt"));
		assertEquals("false", mirror.value("xp"));
		assertNull(mirror.rules.get("xp").saved());
		assertTrue(mirror.logs.isEmpty());
	}

	@Test
	void restartedSurvivalGetsItsSubscriptionsBack() throws IOException {
		connect();
		survival.log("Steve", "tps", null);
		survival.log("Alex", "tnt", "full");
		survival.unlog("Alex", "tnt");
		deliver();

		Server restarted = new Server(true, "tnt", "xp");
		restarted.sync.connected();
		mirror.sync.receive(CarpetUpdate.decode(restarted.sent.poll()));
		assertTrue(mirror.logs.containsKey("Steve tps"));
		CarpetUpdate answer = CarpetUpdate.decode(mirror.sent.poll());
		// The unsubscribed one too, so that defaultLoggers doesn't bring it back.
		assertEquals(2, answer.logs().size());
		restarted.sync.receive(answer);
		assertEquals(1, restarted.logs.size());
		assertTrue(restarted.logs.containsKey("Steve tps"));
		assertTrue(restarted.sent.isEmpty());
	}

	@Test
	void separateRulesStayOnTheirServer() throws IOException {
		List<String> separate = List.of("viewDistance", "simulationDistance", "customMOTD");
		for (String name : separate) {
			survival.rules.put(name, new CarpetRule("carpet", name, "10", "10"));
			mirror.rules.put(name, new CarpetRule("carpet", name, "4", null));
		}
		survival.set("tnt", "true", null);
		survival.sync.connected();
		survival.sent.forEach(bytes -> assertTrue(decode(bytes).rules().stream().noneMatch(rule -> separate.contains(rule.name()))));
		deliver();
		assertEquals("true", mirror.value("tnt"));

		for (String name : separate) {
			survival.set(name, "12", "12");
			mirror.set(name, "5", "5");
		}
		assertEquals(0, deliver());
		mirror.set("xp", "true", null);
		assertEquals(1, deliver());
		assertEquals("true", survival.value("xp"));

		// Even if the other server sends them.
		for (String name : separate) {
			CarpetUpdate update = new CarpetUpdate(false, 0, Long.MAX_VALUE, List.of(new CarpetRule("carpet", name, "99", "99")), List.of());
			survival.sync.receive(update);
			mirror.sync.receive(update);
			assertEquals(new CarpetRule("carpet", name, "12", "12"), survival.rules.get(name));
			assertEquals(new CarpetRule("carpet", name, "5", "5"), mirror.rules.get(name));
		}
	}

	private static CarpetUpdate decode(byte[] bytes) {
		try {
			return CarpetUpdate.decode(bytes);
		} catch (IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	@Test
	void unknownAndRefusedAreSkipped() throws IOException {
		survival.rules.put("addon", new CarpetRule("carpet", "addon", "true", null));
		survival.set("tnt", "bad", null);
		survival.log("Steve", "unknown", null);
		survival.sent.clear();
		connect();
		assertEquals("false", mirror.value("tnt"));
		assertEquals(2, mirror.rules.size());
		assertTrue(mirror.logs.isEmpty());
		assertEquals(3, mirror.messages.size(), mirror.messages.toString());
		assertEquals("bad", survival.value("tnt"));
	}
}
