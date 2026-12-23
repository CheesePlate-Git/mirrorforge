package de.cheeseplate.mirrorforge.shared.carpet;

import carpet.CarpetServer;
import carpet.api.settings.InvalidRuleValueException;
import carpet.api.settings.RuleHelper;
import carpet.api.settings.SettingsManager;
import carpet.logging.Logger;
import carpet.logging.LoggerRegistry;
import de.cheeseplate.mirrorforge.core.CarpetSync;
import de.cheeseplate.mirrorforge.core.Messages.CarpetRule;
import de.cheeseplate.mirrorforge.core.Messages.CarpetUpdate;
import de.cheeseplate.mirrorforge.core.Messages.LogSubscription;
import de.cheeseplate.mirrorforge.shared.carpet.mixin.LoggerRegistryAccessor;
import de.cheeseplate.mirrorforge.shared.carpet.mixin.SettingsManagerInvoker;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.LoggerFactory;

/**
 * Connects {@link CarpetSync} with Carpet. Carpet is optional: only touch this class when it is
 * loaded.
 */
public final class CarpetBridge implements CarpetSync.Carpet {
	private static final org.slf4j.Logger LOGGER = LoggerFactory.getLogger("CarpetSync");
	private static CarpetSync active;
	private static CarpetBridge bridge;

	private final MinecraftServer server;

	private CarpetBridge(MinecraftServer server) {
		this.server = server;
	}

	/** Call once the server has started: Carpet has read its .conf files by then. */
	public static CarpetSync start(MinecraftServer server, boolean survival, Consumer<CarpetUpdate> peer) {
		bridge = new CarpetBridge(server);
		active = new CarpetSync(survival, bridge, peer, LOGGER::info);
		SettingsManager.registerGlobalRuleObserver((source, rule, input) -> ruleChanged(rule));
		return active;
	}

	// ------------------------------------------------------------------ changes on this server

	/** Also called for changes of the saved default only, which Carpet doesn't tell its observers. */
	public static void ruleChanged(carpet.api.settings.CarpetRule<?> rule) {
		SettingsManager manager = rule.settingsManager();
		if (active != null && !manager.locked()) {
			active.ruleChanged(describe(manager, rule, bridge.savedValues(manager)));
		}
	}

	public static void subscriptionChanged(String player, String logger) {
		if (active != null) {
			Map<String, String> all = LoggerRegistry.getPlayerSubscriptions(player);
			boolean subscribed = all != null && all.containsKey(logger);
			active.subscriptionChanged(new LogSubscription(player, logger, subscribed, subscribed ? all.get(logger) : null));
		}
	}

	// ------------------------------------------------------------------ changes from the other server

	@Override
	public List<CarpetRule> rules() {
		List<CarpetRule> list = new ArrayList<>();
		CarpetServer.forEachManager(manager -> {
			if (!manager.locked()) {
				Map<String, String> saved = savedValues(manager);
				manager.getCarpetRules().forEach(rule -> list.add(describe(manager, rule, saved)));
			}
		});
		return list;
	}

	@Override
	public boolean apply(CarpetRule now, CarpetRule wanted) {
		carpet.api.settings.CarpetRule<?>[] found = new carpet.api.settings.CarpetRule<?>[1];
		CarpetServer.forEachManager(manager -> {
			if (manager.identifier().equals(wanted.manager())) {
				found[0] = manager.getCarpetRule(wanted.name());
			}
		});
		carpet.api.settings.CarpetRule<?> rule = found[0];
		SettingsManagerInvoker manager = (SettingsManagerInvoker) rule.settingsManager();
		CommandSourceStack source = server.createCommandSourceStack().withSuppressedOutput();
		try {
			boolean accepted = true;
			// Like the commands: setDefault also sets the value, removeDefault also resets it.
			if (!Objects.equals(now.saved(), wanted.saved())) {
				accepted = (wanted.saved() != null ? manager.mirrorforge$setDefault(source, rule, wanted.saved())
					: manager.mirrorforge$removeDefault(source, rule)) == 1;
			}
			if (!RuleHelper.toRuleString(rule.value()).equals(wanted.value())) {
				rule.set(source, wanted.value());
			}
			return accepted;
		} catch (InvalidRuleValueException e) {
			return false;
		} catch (RuntimeException e) {
			LOGGER.warn("Carpet rule {} could not be set to {}", wanted.name(), wanted.value(), e);
			return false;
		}
	}

	@Override
	public boolean apply(LogSubscription wanted) {
		Logger logger = LoggerRegistry.getLogger(wanted.logger());
		if (logger == null || wanted.option() != null && !logger.isOptionValid(wanted.option())) {
			return false;
		}
		if (wanted.subscribed()) {
			LoggerRegistry.subscribePlayer(wanted.player(), wanted.logger(), wanted.option());
		} else {
			LoggerRegistry.unsubscribePlayer(wanted.player(), wanted.logger());
		}
		// The player already chose on the other server: joining here must not subscribe them to defaultLoggers.
		LoggerRegistryAccessor.mirrorforge$seenPlayers().add(wanted.player());
		return true;
	}

	// ------------------------------------------------------------------ helpers

	private static CarpetRule describe(SettingsManager manager, carpet.api.settings.CarpetRule<?> rule, Map<String, String> saved) {
		return new CarpetRule(manager.identifier(), rule.name(), RuleHelper.toRuleString(rule.value()), saved.get(rule.name()));
	}

	/** The rules in world/carpet.conf, read the way Carpet does (its own method is private and returns a private type). */
	private Map<String, String> savedValues(SettingsManager manager) {
		Path file = server.getWorldPath(LevelResource.ROOT).resolve(manager.identifier() + ".conf");
		Map<String, String> saved = new HashMap<>();
		try {
			for (String line : Files.readAllLines(file)) {
				String[] fields = line.split("\\s+", 2);
				if (fields.length > 1 && !fields[0].startsWith("#") && !fields[1].startsWith("#")) {
					saved.put(fields[0], fields[1]);
				}
			}
		} catch (NoSuchFileException e) {
			// nothing saved yet
		} catch (IOException e) {
			LOGGER.warn("Could not read {}: {}", file, e.getMessage());
		}
		return saved;
	}
}
