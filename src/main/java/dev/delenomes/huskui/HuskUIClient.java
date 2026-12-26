package dev.delenomes.huskui;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public class HuskUIClient implements ClientModInitializer {
	public static KeyBinding openKey, settingsKey, checklistKey, stashKey, plannerKey, markKey;
	private final ContainerTracker tracker = new ContainerTracker();

	@Override
	public void onInitializeClient() {
		Blacklist.load();
		ContainerAliases.load();
		ContainerSpots.load();
		PlayerNames.load();
		ContainerModels.load();
		HuskItems.load();
		MapStyles.load();
		Tracking.load();
		Checklist.load();
		ContainerWorld.registerEvents();
		LootStore.loadCollective();
		JeiOverlay.register();
		Commands.load();
		CommandPanel.register();
		LootDump.register();
		RaidSession.register();
		RaidTrace.register();
		DoorTracker.register();
		RaidMenu.register();
		Minimap.register();
		HighResMap.register();
		HallRotation.register();
		TextureOverrides.register();
		RecipeButtonSkin.register();
		EffectTiles.register();
		KeyBinding.Category category = KeyBinding.Category.create(Identifier.of("huskui", "main"));
		openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
				"key.huskui.open", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, category));
		settingsKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
				"key.huskui.settings", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, category));
		checklistKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
				"key.huskui.checklist", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_L, category));
		stashKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
				"key.huskui.stash", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, category));
		plannerKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
				"key.huskui.planner", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_O, category));
		markKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
				"key.huskui.mark", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, category));
		Recorder.register();

		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> { LootStore.load(serverId(client)); Uploader.syncCollective(false); Uploader.syncSpots(false); UpdateChecker.onJoin(client); });
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> { HighResMap.flush(); HuskGate.reset(); StashCache.reset(); Checklist.onDisconnect(); SpotLogger.finish(); tracker.flush(); RaidSession.onDisconnect(); ContainerWorld.reset(client); LootStore.unload(); PlayerNames.save(); Uploader.trigger(client); });
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> { HighResMap.flush(); StashCache.reset(); SpotLogger.finish(); Recorder.autosave(); tracker.flush(); RaidSession.onDisconnect(); LootStore.unload(); PlayerNames.save(); Uploader.triggerAndWait(client); });
		ClientLifecycleEvents.CLIENT_STARTED.register(client -> { Uploader.syncCollective(true); Uploader.syncSpots(true); Uploader.trigger(client); });

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			PresetScreen.tick(client);
			HuskGate.tick(client);
			boolean replay = FlashbackLink.inReplay(client);
			if (!replay) RaidSession.tick(client);
			if (!replay) RaidTrace.tick(client);
			FlashbackLink.tick(client);
			tracker.tick(client);
			DebugCapture.tick(client);
			DialogCapture.tick(client);
			MapStyles.tick(client);
			Recorder.tick(client);
			Minimap.tick(client);
			HighResMap.tick(client);
			ScreenshotDefer.tick();
			SpotGhosts.tick(client);
			if (!replay) SpotLogger.tick(client);
			Checklist.tick(client);
			if (!replay) AutoSpawn.tick(client);
			if (!replay) AutoSearch.tick(client);
			PlayerNames.tick(client);
			StashCache.tick(client);
			DoorTracker.tick(client);
			StashViewerScreen.tick(client);
			LootDump.tick(client);
			RaidMenu.tick(client);
			while (plannerKey.wasPressed()) PlannerScreen.openFromKey(client);
			while (markKey.wasPressed()) Recorder.mark(client);
			while (openKey.wasPressed()) {
				if (client.currentScreen == null) client.setScreen(new HistoryScreen());
			}
			while (checklistKey.wasPressed()) {
				if (client.currentScreen == null) client.setScreen(new ChecklistScreen(null));
			}
			while (stashKey.wasPressed()) {
				if (client.currentScreen == null) client.setScreen(new StashViewerScreen(null));
			}
			while (settingsKey.wasPressed()) {
				if (client.currentScreen == null) client.setScreen(new SettingsScreen(null));
			}
		});
	}

	private static String serverId(MinecraftClient client) {
		if (client.getCurrentServerEntry() != null) return client.getCurrentServerEntry().address;
		if (client.isInSingleplayer()) return "singleplayer";
		return "unknown";
	}
}
