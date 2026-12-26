package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

final class Commands {
	static final class Entry {
		String label = "";
		String command = "";
		String item = "minecraft:stone";
		transient ItemStack stack;

		Entry(String label, String command, String item) { this.label = label; this.command = command; this.item = item; }

		ItemStack stack() {
			if (stack == null) {
				Item it = Items.STONE;
				try {
					Item found = Registries.ITEM.get(Identifier.of(item));
					if (found != Items.AIR) it = found;
				} catch (Throwable ignored) {}
				stack = new ItemStack(it);
			}
			return stack;
		}
	}

	static final class Group {
		String name = "";
		List<Entry> buttons = new ArrayList<>();
		Group(String name, Entry... e) { this.name = name; for (Entry x : e) buttons.add(x); }
	}

	private static final class File { int version; List<Group> groups = new ArrayList<>(); List<Group> modules = new ArrayList<>(); }

	private static final int VERSION = 1;

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static List<Group> groups = defaults();
	private static List<Group> modules = defaultModules();

	private static List<Group> defaultModules() {
		List<Group> g = new ArrayList<>();
		g.add(new Group("Make",
				new Entry("Craft", "craft", "minecraft:crafting_table"),
				new Entry("Brewery", "brewery", "minecraft:brewing_stand")));
		g.add(new Group("Stations",
				new Entry("Meds", "medstation", "minecraft:golden_apple"),
				new Entry("Workbench", "workbench", "minecraft:smithing_table")));
		g.add(new Group("Gear",
				new Entry("Enchant", "enchanting", "minecraft:enchanting_table"),
				new Entry("Anvil", "anvil", "minecraft:anvil")));
		return g;
	}

	private Commands() {}

	private static List<Group> defaults() {
		List<Group> g = new ArrayList<>();
		g.add(new Group("Play",
				new Entry("Raid", "raid", "minecraft:recovery_compass"),
				new Entry("Stash", "stash", "minecraft:chest")));
		g.add(new Group("Base",
				new Entry("Hideout", "hideout", "minecraft:soul_campfire"),
				new Entry("Quests", "quests", "minecraft:writable_book")));
		g.add(new Group("Trade",
				new Entry("Traders", "hall lobby villager 1", "minecraft:emerald"),
				new Entry("Market", "hall lobby trading 1", "minecraft:gold_ingot")));
		return g;
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("commands.json");
	}

	private static List<Group> clean(List<Group> in) {
		List<Group> ok = new ArrayList<>();
		if (in == null) return ok;
		for (Group g : in) {
			if (g == null || g.buttons == null) continue;
			g.buttons.removeIf(e -> e == null || e.command == null || e.command.isBlank());
			for (Entry e : g.buttons) {
				if (e.label == null || e.label.isBlank()) e.label = e.command;
				if (e.item == null) e.item = "minecraft:stone";
			}
			if (!g.buttons.isEmpty()) ok.add(g);
		}
		return ok;
	}

	static void load() {
		groups = defaults();
		modules = defaultModules();
		try {
			Path f = file();
			if (Files.exists(f)) {
				File data = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), File.class);
				if (data != null) {
					boolean changed = replaceUnqueue(data.groups);
					if (data.version < VERSION) {
						if (!has(data.groups, "stash")) swap(data.groups, "lobbies", new Entry("Stash", "stash", "minecraft:chest"));
						if (has(data.groups, "stash") && !has(data.modules, "brewery"))
							swap(data.modules, "stash", new Entry("Brewery", "brewery", "minecraft:brewing_stand"));
						data.version = VERSION;
						changed = true;
					}
					List<Group> ok = clean(data.groups);
					if (!ok.isEmpty()) groups = ok;
					List<Group> mods = clean(data.modules);
					if (!mods.isEmpty()) {
						modules = mods;
						if (changed) Files.writeString(f, GSON.toJson(data), StandardCharsets.UTF_8);
					} else {
						data.groups = groups;
						data.modules = modules;
						Files.writeString(f, GSON.toJson(data), StandardCharsets.UTF_8);
					}
				}
			} else {
				Files.createDirectories(f.getParent());
				File data = new File();
				data.version = VERSION;
				data.groups = groups;
				data.modules = modules;
				Files.writeString(f, GSON.toJson(data), StandardCharsets.UTF_8);
			}
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to load commands.json: " + e);
		}
	}

	private static final java.util.Map<String, String> RENAMED = java.util.Map.of(
			"hall villager", "hall lobby villager 1",
			"hall trading", "hall lobby trading 1");

	private static boolean replaceUnqueue(List<Group> in) {
		boolean changed = false;
		if (in == null) return false;
		for (Group g : in) {
			if (g == null || g.buttons == null) continue;
			for (int i = 0; i < g.buttons.size(); i++) {
				Entry e = g.buttons.get(i);
				if (e == null || e.command == null) continue;
				String cmd = norm(e.command);
				if (cmd.equals("queue leave")) {
					g.buttons.set(i, new Entry("Lobbies", "lobbies", "minecraft:book"));
					changed = true;
				} else if (RENAMED.containsKey(cmd)) {
					e.command = RENAMED.get(cmd);
					changed = true;
				}
			}
		}
		return changed;
	}

	private static String norm(String command) {
		return command.trim().replaceFirst("^/", "").toLowerCase(java.util.Locale.ROOT);
	}

	private static boolean has(List<Group> in, String cmd) {
		if (in == null) return false;
		for (Group g : in) {
			if (g == null || g.buttons == null) continue;
			for (Entry e : g.buttons) if (e != null && e.command != null && norm(e.command).equals(cmd)) return true;
		}
		return false;
	}

	private static void swap(List<Group> in, String cmd, Entry to) {
		if (in == null) return;
		for (Group g : in) {
			if (g == null || g.buttons == null) continue;
			for (int i = 0; i < g.buttons.size(); i++) {
				Entry e = g.buttons.get(i);
				if (e != null && e.command != null && norm(e.command).equals(cmd)) g.buttons.set(i, to);
			}
		}
	}

	static List<Group> groups() { return groups; }
	static List<Group> modules() { return modules; }
}
