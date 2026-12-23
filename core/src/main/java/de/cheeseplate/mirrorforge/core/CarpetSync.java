package de.cheeseplate.mirrorforge.core;

import de.cheeseplate.mirrorforge.core.Messages.CarpetRule;
import de.cheeseplate.mirrorforge.core.Messages.CarpetUpdate;
import de.cheeseplate.mirrorforge.core.Messages.LogSubscription;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Keeps Carpet rules and /log subscriptions the same on survival and mirror. One instance runs on
 * each server; all methods are called on the server thread.
 *
 * <p>A change made here is sent to the other server; a change that came from there is not sent
 * back. After connecting, survival sends everything it has and the mirror takes it over. Carpet
 * forgets subscriptions on a restart, so the mirror then returns the ones survival doesn't know.
 *
 * <p>When both servers change the same thing at the same moment, survival wins: it numbers its
 * updates, the mirror says which one it had seen, and survival ignores a change that was made
 * without knowing survival's own.
 */
public final class CarpetSync {
	/** Carpet on this server. */
	public interface Carpet {
		/** All rules that may be read and changed (none of a locked config). */
		List<CarpetRule> rules();

		/** Returns false if Carpet refused the value. */
		boolean apply(CarpetRule now, CarpetRule wanted);

		/** Returns false if this server doesn't have the logger or it refused the option. */
		boolean apply(LogSubscription wanted);
	}

	/** Carpet rules that belong to one server: its load and its text in the server list. */
	private static final Set<String> SEPARATE = Set.of("viewDistance", "simulationDistance", "customMOTD");

	private record RuleKey(String manager, String name) {
		static RuleKey of(CarpetRule rule) {
			return new RuleKey(rule.manager(), rule.name());
		}
	}

	private record LogKey(String player, String logger) {
		static LogKey of(LogSubscription log) {
			return new LogKey(log.player(), log.logger());
		}
	}

	private final boolean survival;
	private final Carpet carpet;
	private final Consumer<CarpetUpdate> peer;
	private final Consumer<String> logger;
	/** Every choice made since the start, also unsubscribing, so that it reaches the other server later. */
	private final Map<LogKey, LogSubscription> logs = new LinkedHashMap<>();
	/** Survival only: number of the last own update of a rule or subscription. */
	private final Map<Object, Long> sentAt = new HashMap<>();
	/** Starts with the time, so that numbers of a restarted survival server are always higher. */
	private long seq = System.currentTimeMillis();
	/** Mirror only: the last survival update applied here. */
	private long seen;
	private boolean applying;

	/** @param peer sends an update to the other server; drops it when not connected */
	public CarpetSync(boolean survival, Carpet carpet, Consumer<CarpetUpdate> peer, Consumer<String> logger) {
		this.survival = survival;
		this.carpet = carpet;
		this.peer = peer;
		this.logger = logger;
	}

	/** Survival only: the link is up. */
	public void connected() {
		send(true, carpet.rules().stream().filter(rule -> !isSeparate(rule)).toList(), List.copyOf(logs.values()));
	}

	/** A rule or its saved default was changed here. */
	public void ruleChanged(CarpetRule rule) {
		if (!applying && !isSeparate(rule)) {
			send(false, List.of(rule), List.of());
		}
	}

	/** A player subscribed to a logger here, changed the option or unsubscribed. */
	public void subscriptionChanged(LogSubscription log) {
		LogSubscription before = logs.get(LogKey.of(log));
		if (applying || log.equals(before) || before == null && !log.subscribed()) {
			return;
		}
		logs.put(LogKey.of(log), log);
		send(false, List.of(), List.of(log));
	}

	/** An update from the other server. */
	public void receive(CarpetUpdate update) {
		if (!survival) {
			seen = update.seq();
		}
		applying = true;
		try {
			applyRules(update);
			applyLogs(update);
		} finally {
			applying = false;
		}
		if (update.snapshot()) {
			Set<LogKey> known = new HashSet<>();
			update.logs().forEach(log -> known.add(LogKey.of(log)));
			List<LogSubscription> missing = logs.values().stream().filter(log -> !known.contains(LogKey.of(log))).toList();
			if (!missing.isEmpty()) {
				send(false, List.of(), missing);
			}
		}
	}

	private void applyRules(CarpetUpdate update) {
		if (update.rules().isEmpty()) {
			return;
		}
		Map<RuleKey, CarpetRule> current = new HashMap<>();
		carpet.rules().forEach(rule -> current.put(RuleKey.of(rule), rule));
		List<String> changed = new ArrayList<>();
		List<String> unknown = new ArrayList<>();
		List<String> refused = new ArrayList<>();
		for (CarpetRule wanted : update.rules()) {
			if (isSeparate(wanted)) {
				continue;
			}
			CarpetRule now = current.get(RuleKey.of(wanted));
			if (now == null) {
				unknown.add(wanted.name());
			} else if (!now.equals(wanted) && !outdated(RuleKey.of(wanted), update)) {
				String text = wanted.name() + " = " + wanted.value() + (wanted.saved() != null ? " (saved: " + wanted.saved() + ")" : "");
				(carpet.apply(now, wanted) ? changed : refused).add(text);
			}
		}
		log("Carpet rules set by the other server: ", changed);
		log("Carpet rules skipped, not on this server or locked: ", unknown);
		log("Carpet rules skipped, value refused: ", refused);
	}

	private void applyLogs(CarpetUpdate update) {
		List<String> skipped = new ArrayList<>();
		for (LogSubscription wanted : update.logs()) {
			LogKey key = LogKey.of(wanted);
			if (wanted.equals(logs.get(key)) || outdated(key, update)) {
				continue;
			}
			if (carpet.apply(wanted)) {
				logs.put(key, wanted);
			} else {
				skipped.add(wanted.player() + " " + wanted.logger() + (wanted.option() != null ? " " + wanted.option() : ""));
			}
		}
		log("Carpet /log subscriptions skipped, not possible on this server: ", skipped);
	}

	private static boolean isSeparate(CarpetRule rule) {
		return rule.manager().equals("carpet") && SEPARATE.contains(rule.name());
	}

	/** Survival changed this too, and the mirror didn't know yet when it sent the update. */
	private boolean outdated(Object key, CarpetUpdate update) {
		return survival && sentAt.getOrDefault(key, 0L) > update.seen();
	}

	private void send(boolean snapshot, List<CarpetRule> rules, List<LogSubscription> changedLogs) {
		if (survival) {
			seq++;
			rules.forEach(rule -> sentAt.put(RuleKey.of(rule), seq));
			changedLogs.forEach(log -> sentAt.put(LogKey.of(log), seq));
		}
		peer.accept(new CarpetUpdate(snapshot, survival ? seq : 0, seen, rules, changedLogs));
	}

	private void log(String text, List<String> names) {
		if (!names.isEmpty()) {
			logger.accept(text + String.join(", ", names));
		}
	}
}
