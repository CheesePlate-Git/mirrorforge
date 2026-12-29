package de.cheeseplate.mirrormatica;

import de.cheeseplate.mirrorforge.shared.model.LibraryData;
import de.cheeseplate.mirrorforge.shared.net.Payloads;
import de.cheeseplate.mirrormatica.gui.LibraryScreen;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Client entry point of Mirrormatica. */
public final class Mirrormatica implements ClientModInitializer {
	public static final Logger LOGGER = LoggerFactory.getLogger("Mirrormatica");
	public static final String VERSION = FabricLoader.getInstance().getModContainer("mirrormatica")
		.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("dev");

	/** "mirror" or "survival" while connected to a MirrorForge server, otherwise null. */
	private static String role;
	private static LibraryData library = new LibraryData();

	private int tick;

	@Override
	public void onInitializeClient() {
		Payloads.register();
		ClientPlayNetworking.registerGlobalReceiver(Payloads.ServerHello.TYPE, (payload, context) -> onHello(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.PlacementList.TYPE, (payload, context) -> SharedSync.onList(payload.json()));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.FilePart.TYPE, (payload, context) -> FileReceiver.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.LibraryPayload.TYPE, (payload, context) -> onLibrary(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Materials.TYPE, (payload, context) -> SharedMaterials.onList(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.ChestMark.TYPE, (payload, context) -> ChestButton.onMark(payload));
		ChestButton.register();
		SignSuggestions.register();
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (!overlay && Minecraft.getInstance().gui.screen() instanceof LibraryScreen screen) {
				screen.status(message);
			}
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(Mirrormatica::reset));


		ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
	}

	private void onTick(Minecraft mc) {
		if (mc.player == null) {
			return;
		}
		if (role != null) {
			SharedSync.tick();
		}
		if (++tick % 10 == 0) {
			AutoPlacer.tickDimensions();
		}
	}

	// ------------------------------------------------------------------ network

	private static void onHello(Payloads.ServerHello hello) {
		role = hello.role();
		LOGGER.info("Connected to a MirrorForge server ({}, protocol {})", hello.role(), hello.protocol());
		ClientPlayNetworking.send(new Payloads.ClientHello(Payloads.PROTOCOL, VERSION));
		if (hello.protocol() != Payloads.PROTOCOL) {
			chat(Component.literal("Mirrormatica and the server's MirrorForge version do not match. Please update both.").withStyle(ChatFormatting.RED));
		}
	}

	private static void onLibrary(Payloads.LibraryPayload payload) {
		library = LibraryData.fromJson(Payloads.unpack(payload.json()));
		LOGGER.info("Library data: {} items, {} projects (open menu: {})", library.items.size(), library.projects.size(), payload.open());
		Minecraft mc = Minecraft.getInstance();
		if (payload.open()) {
			mc.gui.setScreen(new LibraryScreen());
		} else {
			refreshScreen();
		}
	}

	static void refreshScreen() {
		if (Minecraft.getInstance().gui.screen() instanceof LibraryScreen screen) {
			screen.refresh();
		}
	}

	private static void reset() {
		role = null;
		library = new LibraryData();
		SharedSync.clear();
		SharedMaterials.clear();
		FileReceiver.clear();
	}

	// ------------------------------------------------------------------ helpers

	public static String role() {
		return role;
	}

	public static LibraryData library() {
		return library;
	}

	/** Opens the project library (the Litematica menu button). The server answers with the menu. */
	public static void openLibrary() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) {
			return;
		}
		if (role == null) {
			chat(Component.literal("This server has no project library.").withStyle(ChatFormatting.RED));
			return;
		}
		mc.player.connection.sendCommand("library");
	}

	public static void chat(Component message) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) {
			mc.player.sendSystemMessage(Component.literal("[Mirrormatica] ").withStyle(ChatFormatting.DARK_AQUA).append(message));
		}
		if (mc.gui.screen() instanceof de.cheeseplate.mirrormatica.gui.LibraryScreen screen) {
			// Chat is hidden behind the menu.
			screen.status(message);
		}
	}
}
