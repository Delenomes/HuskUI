package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.RegistryKey;
import net.minecraft.world.World;

final class HuskGate {
	private static RegistryKey<World> lastDim;
	private static boolean inHusk = true;

	private HuskGate() {}

	static void tick(MinecraftClient c) {
		if (c.world == null) return;
		RegistryKey<World> dim = c.world.getRegistryKey();
		if (dim.equals(lastDim)) return;
		lastDim = dim;
		inHusk = dim.getValue().getPath().startsWith("husk");
	}

	static void reset() {
		lastDim = null;
		inHusk = true;
	}

	static boolean inHusk() {
		return inHusk;
	}

	static boolean display() {
		return !Tracking.huskOnly() || inHusk;
	}
}
