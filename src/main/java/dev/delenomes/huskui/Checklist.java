package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class Checklist {
	private static final class Data { Map<String, Integer> amounts = new LinkedHashMap<>(); List<String> items = new ArrayList<>(); }

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Pattern RAID = Pattern.compile("^husk_[a-z0-9]+_\\d+$");
	static final int MAX = 99999;

	private static final Map<String, Integer> amounts = new LinkedHashMap<>();
	private static Data backup;
	private static boolean died;
	private static int settle, sinceScan, seenVersion = -1;
	private static final Map<String, Integer> peak = new HashMap<>();
	private static boolean baselined;

	private Checklist() {}

	private static Path dir() { return FabricLoader.getInstance().getConfigDir().resolve("huskui"); }

	static void load() {
		amounts.clear();
		backup = null;
		try {
			Path f = dir().resolve("checklist.json");
			if (Files.exists(f)) {
				Data d = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Data.class);
				if (d != null && d.amounts != null) amounts.putAll(d.amounts);
			}
			Path b = dir().resolve("checklist_backup.json");
			if (Files.exists(b)) backup = GSON.fromJson(Files.readString(b, StandardCharsets.UTF_8), Data.class);
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to load checklist: " + e);
		}
	}

	private static void save() {
		try {
			Files.createDirectories(dir());
			Data d = new Data();
			d.amounts = new LinkedHashMap<>(amounts);
			Files.writeString(dir().resolve("checklist.json"), GSON.toJson(d), StandardCharsets.UTF_8);
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to save checklist: " + e);
		}
	}

	private static void writeBackup() {
		try {
			Path b = dir().resolve("checklist_backup.json");
			if (backup == null) { Files.deleteIfExists(b); return; }
			Files.createDirectories(dir());
			Files.writeString(b, GSON.toJson(backup), StandardCharsets.UTF_8);
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to write checklist backup: " + e);
		}
	}

	static int amount(String key) { return amounts.getOrDefault(key, 0); }

	static void set(String key, int v) {
		v = Math.max(0, Math.min(MAX, v));
		if (v == 0) amounts.remove(key); else amounts.put(key, v);
		save();
	}

	static void rename(String from, String to) {
		Integer v = amounts.remove(from);
		if (v != null) { amounts.put(to, v); save(); }
	}

	static void prune() {
		if (amounts.keySet().removeIf(k -> !Tracking.isTracked(k))) save();
	}

	static boolean inRaidNow() { return backup != null; }

	static boolean raidWorld(MinecraftClient c) {
		return c.world != null && RAID.matcher(c.world.getRegistryKey().getValue().getPath()).matches();
	}

	static void tick(MinecraftClient c) {
		if (c.world == null || c.player == null) return;
		boolean raid = raidWorld(c);
		if (raid) {
			if (backup == null) startRaid();
			if (c.player.getHealth() <= 0 || c.player.isDead()) died = true;
			if (!died) scanFinds(c);
		} else if (backup != null) {
			endRaid(c);
		}
	}

	private static void startRaid() {
		backup = new Data();
		backup.items = Tracking.items();
		backup.amounts = new LinkedHashMap<>(amounts);
		writeBackup();
		died = false;
		resetScan();
	}

	private static void resetScan() {
		peak.clear();
		baselined = false;
		settle = 0;
		sinceScan = 0;
		seenVersion = -1;
	}

	private static void endRaid(MinecraftClient c) {
		Data b = backup;
		backup = null;
		writeBackup();
		peak.clear();
		if (died && b != null) {
			amounts.clear();
			if (b.amounts != null) amounts.putAll(b.amounts);
			Tracking.setItems(b.items == null ? new ArrayList<>() : b.items);
			save();
			if (c.player != null) c.player.sendMessage(Text.literal("[Checklist] Checklist progress has been lost").formatted(Formatting.RED), false);
		}
		died = false;
	}

	static void onDisconnect() {
		resetScan();
	}

	private static boolean mayMatch(String name, Set<String> tracked) {
		for (String t : tracked) {
			if (t.equals(name) || t.startsWith(name + " [") || t.startsWith(name + " (")) return true;
		}
		return false;
	}

	private static Map<String, Integer> scan(MinecraftClient c, Set<String> tracked) {
		Map<String, Integer> m = new HashMap<>();
		PlayerInventory inv = c.player.getInventory();
		for (int i = 0; i < inv.size(); i++) {
			ItemStack s = inv.getStack(i);
			if (s.isEmpty()) continue;
			String id = ContainerTracker.huskId(s);
			String group = ItemGroups.keyOf(s, null);
			String name = group != null ? group : id != null ? id : ContainerTracker.strip(s.getName().getString());
			if (!mayMatch(name, tracked)) continue;
			ItemStack clean = ContainerTracker.sanitize(s);
			String key = ContainerTracker.keyOf(clean, ContainerTracker.encode(c, clean));
			if (tracked.contains(key)) m.merge(key, s.getCount(), Integer::sum);
		}
		return m;
	}

	private static void scanFinds(MinecraftClient c) {
		settle++;
		if (settle < 40) return;
		boolean changed = seenVersion != Tracking.version();
		if (!changed && ++sinceScan < 10) return;
		sinceScan = 0;
		seenVersion = Tracking.version();
		Set<String> tracked = new HashSet<>(Tracking.items());
		if (tracked.isEmpty()) return;
		Map<String, Integer> now = scan(c, tracked);
		boolean first = !baselined;
		baselined = true;
		for (String key : tracked) {
			int cur = now.getOrDefault(key, 0);
			Integer p = peak.get(key);
			if (p == null) { peak.put(key, cur); continue; }
			if (cur <= p) continue;
			peak.put(key, cur);
			found(c, key, cur - p);
		}
	}

	private static void found(MinecraftClient c, String key, int n) {
		int need = amount(key);
		if (need <= 0) return;
		int left = need - n;
		if (left > 0) { set(key, left); return; }
		amounts.remove(key);
		save();
		if (Tracking.isTracked(key)) Tracking.toggle(key);
		c.player.sendMessage(Text.literal("[Checklist] All " + ItemView.displayName(key) + " found").formatted(Formatting.GREEN), false);
	}
}
