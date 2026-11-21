package de.hauke.mirrormatica;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import de.hauke.mirrorforge.shared.model.LibraryData;
import de.hauke.mirrorforge.shared.net.Payloads;
import de.hauke.mirrormatica.gui.LibraryScreen;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;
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

	private static KeyMapping openLibrary;
	private static KeyMapping stepNext;
	private static KeyMapping stepPrev;
	private int tick;

	@Override
	public void onInitializeClient() {
		Payloads.register();
		ClientPlayNetworking.registerGlobalReceiver(Payloads.ServerHello.TYPE, (payload, context) -> onHello(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.PlacementList.TYPE, (payload, context) -> SharedSync.onList(payload.json()));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.FilePart.TYPE, (payload, context) -> FileReceiver.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.LibraryPayload.TYPE, (payload, context) -> onLibrary(payload));
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (!overlay && Minecraft.getInstance().screen instanceof LibraryScreen screen) {
				screen.status(message);
			}
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(Mirrormatica::reset));

		KeyMapping.Category category = KeyMapping.Category.register(ResourceLocation.fromNamespaceAndPath("mirrormatica", "main"));
		openLibrary = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.mirrormatica.library", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, category));
		stepNext = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.mirrormatica.step_next", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_BRACKET, category));
		stepPrev = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.mirrormatica.step_prev", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_BRACKET, category));

		ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
			ClientCommandManager.literal("mirrormatica")
				.then(ClientCommandManager.literal("step")
					.then(ClientCommandManager.literal("next").executes(ctx -> {
						BuildSteps.move(1);
						return 1;
					}))
					.then(ClientCommandManager.literal("prev").executes(ctx -> {
						BuildSteps.move(-1);
						return 1;
					}))
					.then(ClientCommandManager.literal("all").executes(ctx -> {
						BuildSteps.show(0);
						return 1;
					}))
					.then(ClientCommandManager.argument("number", IntegerArgumentType.integer(1, 99)).executes(ctx -> {
						BuildSteps.show(IntegerArgumentType.getInteger(ctx, "number"));
						return 1;
					})))
				.then(ClientCommandManager.literal("share").executes(ctx -> {
					if (requireServer()) {
						SharedSync.shareSelected();
					}
					return 1;
				}))
				.then(ClientCommandManager.literal("place").executes(ctx -> {
					placeSelected();
					return 1;
				}))
				.then(ClientCommandManager.literal("status").executes(ctx -> {
					chat(Component.literal("Mirrormatica " + VERSION + ": " + (role == null ? "this server has no MirrorForge"
						: "connected to the " + role + ", " + SharedSync.list().size() + " shared placements")));
					return 1;
				}))));
	}

	private void onTick(Minecraft mc) {
		while (openLibrary.consumeClick()) {
			if (requireServer() && mc.player != null) {
				mc.player.connection.sendCommand("library");
			}
		}
		while (stepNext.consumeClick()) {
			BuildSteps.move(1);
		}
		while (stepPrev.consumeClick()) {
			BuildSteps.move(-1);
		}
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
			mc.setScreen(new LibraryScreen());
		} else {
			refreshScreen();
		}
	}

	static void refreshScreen() {
		if (Minecraft.getInstance().screen instanceof LibraryScreen screen) {
			screen.refresh();
		}
	}

	private static void reset() {
		role = null;
		library = new LibraryData();
		SharedSync.clear();
		FileReceiver.clear();
	}

	// ------------------------------------------------------------------ helpers

	public static String role() {
		return role;
	}

	public static LibraryData library() {
		return library;
	}

	/** Moves Litematica's selected placement to the position stored in its file. */
	private static void placeSelected() {
		SchematicPlacement placement = DataManager.getSchematicPlacementManager().getSelectedSchematicPlacement();
		Path file = placement == null ? null : placement.getSchematicFile();
		ClientIndex.Entry entry = AutoPlacer.entryFor(file);
		if (entry == null) {
			chat(Component.literal("The selected placement is not a MirrorForge schematic.").withStyle(ChatFormatting.RED));
			return;
		}
		placement.setOrigin(new net.minecraft.core.BlockPos(entry.origin[0], entry.origin[1], entry.origin[2]), s -> {
		});
		AutoPlacer.track(placement, entry.dimension);
		chat(Component.literal("Moved " + entry.project + " to " + entry.origin[0] + " " + entry.origin[1] + " " + entry.origin[2] + ".")
			.withStyle(ChatFormatting.GREEN));
	}

	private static boolean requireServer() {
		if (role == null) {
			chat(Component.literal("This server does not run MirrorForge.").withStyle(ChatFormatting.RED));
			return false;
		}
		return true;
	}

	public static void chat(Component message) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) {
			mc.player.displayClientMessage(Component.literal("[Mirrormatica] ").withStyle(ChatFormatting.DARK_AQUA).append(message), false);
		}
	}
}
