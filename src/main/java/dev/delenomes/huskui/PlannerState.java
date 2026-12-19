package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

final class PlannerState {
	enum Mode { SHOW, PICK, HIDE }

	static final int[] PALETTE = {
			0xE6194B, 0x3CB44B, 0xFFE119, 0x4363D8, 0xF58231, 0x911EB4, 0x46F0F0, 0xF032E6, 0xBCF60C, 0xFABEBE,
			0x008080, 0xE6BEFF, 0x9A6324, 0xFFFAC8, 0xAAFFC3, 0x808000, 0xFFD8B1, 0x7B7BFF, 0xFF6F61, 0x00C49A,
			0xFF9F1C, 0x1E90FF, 0xC71585, 0x5D3FD3, 0xB0B0B0, 0xD2691E, 0xDA70D6, 0x6B8E23, 0x87CEEB, 0xCD5C5C };
	private static final int COLOUR_VERSION = 2;

	static final class Custom {
		long id;
		double x, z;
		String name = "";
		int colour;
		boolean shown = true;
	}

	private static final class Data {
		Map<String, String> modes = new LinkedHashMap<>();
		Map<String, Integer> colours = new LinkedHashMap<>();
		Map<String, Integer> keyColours = new LinkedHashMap<>();
		Map<String, List<Long>> picks = new LinkedHashMap<>();
		Map<String, List<Custom>> customs = new LinkedHashMap<>();
		long nextCustom;
		int nextColour;
		int colourVersion;
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static Data data;

	private static int derivedVersion = -1;
	private static String derivedMap;
	private static final Set<String> derivedShow = new HashSet<>();

	private PlannerState() {}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("planner.json");
	}

	private static Data d() {
		if (data != null) return data;
		try {
			if (Files.exists(file())) data = GSON.fromJson(Files.readString(file(), StandardCharsets.UTF_8), Data.class);
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not read planner.json: " + t);
		}
		if (data == null) data = new Data();
		if (data.modes == null) data.modes = new LinkedHashMap<>();
		if (data.colours == null) data.colours = new LinkedHashMap<>();
		if (data.keyColours == null) data.keyColours = new LinkedHashMap<>();
		if (data.picks == null) data.picks = new LinkedHashMap<>();
		if (data.customs == null) data.customs = new LinkedHashMap<>();
		if (data.colourVersion < COLOUR_VERSION) {
			data.colours.clear();
			data.keyColours.clear();
			data.nextColour = 0;
			data.colourVersion = COLOUR_VERSION;
			save();
		}
		return data;
	}

	private static void save() {
		try {
			Files.createDirectories(file().getParent());
			Files.writeString(file(), GSON.toJson(data), StandardCharsets.UTF_8);
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not save planner.json: " + t);
		}
	}

	private static void changed() {
		save();
		Tracking.touch();
	}

	private static Set<String> derived() {
		String map = LootStore.map();
		if (derivedVersion != Tracking.version() || !java.util.Objects.equals(derivedMap, map)) {
			derivedVersion = Tracking.version();
			derivedMap = map;
			derivedShow.clear();
			for (String item : Tracking.items()) derivedShow.addAll(LootStore.containersOf(item));
		}
		return derivedShow;
	}

	static Mode mode(String name) {
		String m = d().modes.get(name);
		if (m != null) {
			try { return Mode.valueOf(m); } catch (IllegalArgumentException ignored) {}
		}
		return derived().contains(name) ? Mode.SHOW : Mode.PICK;
	}

	static void setMode(String name, Mode m) {
		d().modes.put(name, m.name());
		changed();
	}

	static void toggleShow(String name) {
		setMode(name, mode(name) == Mode.SHOW ? Mode.PICK : Mode.SHOW);
	}

	static boolean directShow(String name) {
		return Mode.SHOW.name().equals(d().modes.get(name)) && !derived().contains(name);
	}

	static List<String> directShows() {
		List<String> out = new ArrayList<>();
		for (String n : d().modes.keySet()) if (directShow(n)) out.add(n);
		return out;
	}

	static Set<String> showNames() {
		Set<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		for (String n : knownNames()) if (mode(n) == Mode.SHOW) out.add(n);
		return out;
	}

	private static Set<String> knownNames() {
		Set<String> all = new LinkedHashSet<>(LootStore.containerNames());
		all.addAll(d().modes.keySet());
		all.addAll(derived());
		return all;
	}

	static void itemsChanged(Collection<String> before, Collection<String> after) {
		Set<String> added = new HashSet<>(after);
		added.removeAll(before);
		Set<String> removed = new HashSet<>(before);
		removed.removeAll(after);
		if (added.isEmpty() && removed.isEmpty()) return;
		boolean touched = false;
		for (String item : added) {
			for (String c : LootStore.containersOf(item)) touched |= d().modes.remove(c) != null;
		}
		if (!removed.isEmpty()) {
			Set<String> stillDropping = new HashSet<>();
			for (String item : after) stillDropping.addAll(LootStore.containersOf(item));
			for (String item : removed) {
				for (String c : LootStore.containersOf(item)) {
					if (stillDropping.contains(c)) continue;
					touched |= d().modes.remove(c) != null;
				}
			}
		}
		if (touched) save();
	}

	static boolean picked(String map, long spot) {
		if (map == null) return false;
		List<Long> l = d().picks.get(map);
		return l != null && l.contains(spot);
	}

	static void togglePick(String map, long spot) {
		List<Long> l = d().picks.computeIfAbsent(map, m -> new ArrayList<>());
		if (!l.remove(Long.valueOf(spot))) l.add(spot);
		changed();
	}

	static void pickAll(Map<String, List<Long>> byMap) {
		for (Map.Entry<String, List<Long>> e : byMap.entrySet()) {
			List<Long> l = d().picks.computeIfAbsent(e.getKey(), m -> new ArrayList<>());
			Set<Long> have = new HashSet<>(l);
			for (Long k : e.getValue()) if (have.add(k)) l.add(k);
		}
		changed();
	}

	static boolean hasPicks(String map) {
		List<Long> l = map == null ? null : d().picks.get(map);
		return l != null && !l.isEmpty();
	}

	static boolean anything(String map) {
		return !showNames().isEmpty() || hasPicks(map);
	}

	static int colour(String name) {
		Data dd = d();
		Integer c = dd.colours.get(name);
		if (c != null) return c;
		if (dd.colours.isEmpty()) {
			Set<String> all = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			String before = LootStore.usedMap();
			LootStore.useMap(LootStore.ALL);
			try { all.addAll(LootStore.containerNames()); } finally { LootStore.useMap(before); }
			all.addAll(knownNames());
			for (String n : all) dd.colours.put(n, PALETTE[dd.nextColour++ % PALETTE.length]);
			c = dd.colours.get(name);
		}
		if (c == null) { c = freeColour(dd.colours.values()); dd.colours.put(name, c); }
		save();
		return c;
	}

	private static int freeColour(Collection<Integer> used) {
		int best = PALETTE[0], bestN = Integer.MAX_VALUE;
		for (int p : PALETTE) {
			int n = 0;
			for (int u : used) if (u == p) n++;
			if (n == 0) return p;
			if (n < bestN) { bestN = n; best = p; }
		}
		return best;
	}

	static void setColour(String name, int rgb) {
		d().colours.put(name, rgb & 0xFFFFFF);
		changed();
	}

	static List<Custom> customs(String map) {
		List<Custom> l = map == null ? null : d().customs.get(map);
		return l == null ? List.of() : l;
	}

	static Custom custom(String map, long id) {
		for (Custom c : customs(map)) if (c.id == id) return c;
		return null;
	}

	static Custom addCustom(String map, double x, double z) {
		List<Custom> l = d().customs.computeIfAbsent(map, m -> new ArrayList<>());
		Set<String> names = new HashSet<>();
		List<Integer> used = new ArrayList<>();
		for (Custom c : l) { names.add(c.name); used.add(c.colour); }
		Custom c = new Custom();
		c.id = ++d().nextCustom;
		c.x = x;
		c.z = z;
		int n = 1;
		while (names.contains("Marker " + n)) n++;
		c.name = "Marker " + n;
		int start = java.util.concurrent.ThreadLocalRandom.current().nextInt(PALETTE.length);
		int best = PALETTE[start], bestN = Integer.MAX_VALUE;
		for (int i = 0; i < PALETTE.length; i++) {
			int p = PALETTE[(start + i) % PALETTE.length], k = 0;
			for (int u : used) if (u == p) k++;
			if (k < bestN) { bestN = k; best = p; }
		}
		c.colour = best;
		l.add(c);
		changed();
		return c;
	}

	static void renameCustom(String map, long id, String name) {
		Custom c = custom(map, id);
		if (c == null || name == null || name.isBlank() || name.equals(c.name)) return;
		c.name = name.trim();
		changed();
	}

	static void setCustomColour(String map, long id, int rgb) {
		Custom c = custom(map, id);
		if (c == null) return;
		c.colour = rgb & 0xFFFFFF;
		changed();
	}

	static void setCustomShown(String map, long id, boolean shown) {
		Custom c = custom(map, id);
		if (c == null || c.shown == shown) return;
		c.shown = shown;
		changed();
	}

	static void removeCustom(String map, long id) {
		List<Custom> l = map == null ? null : d().customs.get(map);
		if (l == null || !l.removeIf(c -> c.id == id)) return;
		if (l.isEmpty()) d().customs.remove(map);
		changed();
	}

	static int keyColour(String key) {
		Data dd = d();
		Integer c = dd.keyColours.get(key);
		if (c != null) return c;
		c = freeColour(dd.keyColours.values());
		dd.keyColours.put(key, c);
		save();
		return c;
	}

	static void setKeyColour(String key, int rgb) {
		d().keyColours.put(key, rgb & 0xFFFFFF);
		changed();
	}
}
