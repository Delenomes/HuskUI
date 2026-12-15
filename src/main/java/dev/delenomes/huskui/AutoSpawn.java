package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.world.GameMode;

final class AutoSpawn {
	private static boolean wasSpectator;
	private static int delay = -1;

	private AutoSpawn() {}

	static void tick(MinecraftClient c) {
		if (c.player == null || c.world == null || c.interactionManager == null || c.getNetworkHandler() == null) { wasSpectator = false; delay = -1; return; }
		boolean spec = c.interactionManager.getCurrentGameMode() == GameMode.SPECTATOR;
		if (spec && !wasSpectator && Tracking.autoSpawn() && Checklist.raidWorld(c)) delay = 20;
		if (!spec) delay = -1;
		wasSpectator = spec;
		if (delay >= 0 && --delay < 0 && spec) c.getNetworkHandler().sendChatCommand("spawn");
	}
}
