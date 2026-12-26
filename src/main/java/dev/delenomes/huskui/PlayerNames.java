package dev.delenomes.huskui;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

final class PlayerNames {
	private static final int MAX = 3000;
	private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
	private static final Pattern BRACKETS = Pattern.compile("\\[[^\\]]*\\]");
	private static final Set<String> seen = new LinkedHashSet<>();
	private static boolean dirty;
	private static int ticks;

	private PlayerNames() {}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("players.txt");
	}

	static void load() {
		seen.clear();
		try {
			Path f = file();
			if (Files.exists(f)) for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
				String n = line.trim().toLowerCase();
				if (NAME.matcher(n).matches()) seen.add(n);
			}
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to load player names: " + e);
		}
	}

	static void save() {
		if (!dirty) return;
		try {
			Path f = file();
			Files.createDirectories(f.getParent());
			Files.write(f, seen, StandardCharsets.UTF_8);
			dirty = false;
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to save player names: " + e);
		}
	}

	static void tick(MinecraftClient client) {
		if (++ticks % 40 == 0) refresh(client);
	}

	static void refresh(MinecraftClient client) {
		try {
			if (client.getNetworkHandler() == null) return;
			var hud = client.inGameHud.getPlayerListHud();
			for (PlayerListEntry e : client.getNetworkHandler().getPlayerList()) {
				addShown(hud.getPlayerName(e).getString());
			}
			String own = client.getSession().getUsername();
			if (own != null) add(own);
		} catch (Throwable ignored) {
		}
	}

	private static void addShown(String shown) {
		if (shown == null) return;
		String s = BRACKETS.matcher(shown.replaceAll("\u00A7.", "")).replaceAll(" ").trim();
		if (s.isEmpty()) return;
		String[] words = s.split("\\s+");
		add(words[words.length - 1]);
	}

	private static void add(String name) {
		if (!NAME.matcher(name).matches()) return;
		String n = name.toLowerCase();
		if (seen.remove(n)) { seen.add(n); return; }
		seen.add(n);
		dirty = true;
		if (seen.size() > MAX) {
			Iterator<String> it = seen.iterator();
			it.next();
			it.remove();
		}
	}

	static boolean isPlayer(String title) {
		if (title == null || !NAME.matcher(title).matches()) return false;
		return seen.contains(title.toLowerCase()) && !LootStore.collectiveKnowsContainer(title);
	}
}
