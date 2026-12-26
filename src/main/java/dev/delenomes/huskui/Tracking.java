package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class Tracking {
	private static class File { boolean debug = true; boolean recordMovement = false;
		boolean theme = true; String rateDisplay = "both";
		boolean autoSpawn = false; boolean autoSearch = false; boolean stashViewer = true; boolean updateNotice = true; boolean flashbackRaids = false; boolean miniDoors = true; boolean minimap = true; int minimapSize = 100; String minimapPos = "right"; boolean miniContainers = true; boolean miniExtracts = true;
		boolean catalogueHideInRaid = false; boolean plannerOnQueueMenu = false; boolean huskOnly = false; boolean emptySpotWarning = true; boolean spotIndicators = true; boolean raidOverview = true; Boolean presetPicked;
		List<Integer> dumpIgnore;
		List<String> items = new ArrayList<>(); }

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Set<String> items = new LinkedHashSet<>();
	private static boolean debug = true;
	private static boolean stashViewer = true;
	private static boolean updateNotice = true;
	private static boolean flashbackRaids = false;
	private static boolean miniDoors = true;
	private static boolean recordMovement = false;
	private static boolean theme = true;
	private static String rateDisplay = "both";
	private static final int RANGE = 24;
	private static boolean minimap = true;
	private static String minimapPos = "right";
	private static boolean autoSearch = false;
	private static boolean autoSpawn = false;
	private static int minimapSize = 100;
	private static boolean miniContainers = true, miniExtracts = true;
	private static boolean catalogueHideInRaid = false;
	private static boolean plannerOnQueueMenu = false;
	private static boolean huskOnly = false;
	private static boolean emptySpotWarning = true;
	private static boolean spotIndicators = true;
	private static boolean raidOverview = true;
	private static boolean presetPending;
	private static int version;
	private static final Set<Integer> DUMP_IGNORE_DEFAULT = Set.of(0, 1, 2, 3, 36, 37, 38, 39, 40, 41, 42, 43, 44);
	private static final Set<Integer> dumpIgnore = new java.util.TreeSet<>(DUMP_IGNORE_DEFAULT);

	private Tracking() {}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("tracking.json");
	}

	static void load() {
		items.clear();
		try {
			Path f = file();
			if (Files.exists(f)) {
				File data = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), File.class);
				if (data != null) {
					debug = data.debug;
					recordMovement = data.recordMovement;
					stashViewer = data.stashViewer;
					updateNotice = data.updateNotice;
					flashbackRaids = data.flashbackRaids;
					miniDoors = data.miniDoors;
					theme = data.theme;
					if ("percent".equals(data.rateDisplay) || "weight".equals(data.rateDisplay) || "both".equals(data.rateDisplay)) rateDisplay = data.rateDisplay;
					autoSpawn = data.autoSpawn;
					autoSearch = data.autoSearch;
					minimap = data.minimap;
					minimapSize = clamp(data.minimapSize, 50, 150, 100);
					minimapPos = "left".equals(data.minimapPos) ? "left" : "right";
					miniContainers = data.miniContainers;
					miniExtracts = data.miniExtracts;
					catalogueHideInRaid = data.catalogueHideInRaid;
					huskOnly = data.huskOnly;
					plannerOnQueueMenu = data.plannerOnQueueMenu;
					emptySpotWarning = data.emptySpotWarning;
					spotIndicators = data.spotIndicators;
					raidOverview = data.raidOverview;
					if (data.items != null) items.addAll(data.items);
					if (data.dumpIgnore != null) { dumpIgnore.clear(); dumpIgnore.addAll(data.dumpIgnore); }
					presetPending = Boolean.FALSE.equals(data.presetPicked);
				}
			} else presetPending = !Files.isDirectory(LootStore.dataDir());
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to load tracking: " + e);
		}
		version++;
	}

	private static void save() {
		try {
			Path f = file();
			Files.createDirectories(f.getParent());
			File data = new File();
			data.debug = debug;
			data.recordMovement = recordMovement;
			data.stashViewer = stashViewer;
			data.updateNotice = updateNotice;
			data.flashbackRaids = flashbackRaids;
			data.miniDoors = miniDoors;
			data.theme = theme;
			data.rateDisplay = rateDisplay;
			data.autoSpawn = autoSpawn;
			data.autoSearch = autoSearch;
			data.minimap = minimap;
			data.minimapSize = minimapSize;
			data.minimapPos = minimapPos;
			data.miniContainers = miniContainers;
			data.miniExtracts = miniExtracts;
			data.catalogueHideInRaid = catalogueHideInRaid;
			data.huskOnly = huskOnly;
			data.plannerOnQueueMenu = plannerOnQueueMenu;
			data.emptySpotWarning = emptySpotWarning;
			data.spotIndicators = spotIndicators;
			data.raidOverview = raidOverview;
			data.presetPicked = !presetPending;
			data.items = new ArrayList<>(items);
			data.dumpIgnore = new ArrayList<>(dumpIgnore);
			Files.writeString(f, GSON.toJson(data), StandardCharsets.UTF_8);
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to save tracking: " + e);
		}
	}

	static boolean isTracked(String key) { return items.contains(key); }
	static List<String> items() { return new ArrayList<>(items); }

	static boolean isTrackedContainer(String name) { return PlannerState.directShow(name); }
	static List<String> containers() { return PlannerState.directShows(); }
	static void toggleContainer(String name) { PlannerState.toggleShow(name); }

	static void touch() { version++; }

	static boolean nothingTracked() { return !PlannerState.anything(RaidSession.map()); }

	static java.util.Set<String> shownContainers() { return PlannerState.showNames(); }
	static boolean debug() { return debug; }
	private static int clamp(int v, int lo, int hi, int fallback) {
		if (v == 0) return fallback;
		return Math.max(lo, Math.min(hi, v));
	}

	static boolean theme() { return theme; }
	static String rateDisplay() { return rateDisplay; }
	static void cycleRateDisplay() {
		rateDisplay = switch (rateDisplay) { case "percent" -> "weight"; case "weight" -> "both"; default -> "percent"; };
		save();
	}
	static int range() { return RANGE; }
	static boolean minimap() { return minimap; }
	static int minimapSize() { return minimapSize; }
	static void setMinimapSize(int v) { minimapSize = clamp(v, 50, 150, 100); save(); }
	static boolean minimapContainers() { return miniContainers; }
	static boolean minimapExtracts() { return miniExtracts; }
	static boolean minimapDoors() { return miniDoors; }
	static void setMinimapDoors(boolean on) { miniDoors = on; save(); }
	static boolean autoSearch() { return autoSearch; }
	static void setAutoSearch(boolean on) { autoSearch = on; save(); }
	static boolean autoSpawn() { return autoSpawn; }
	static void setAutoSpawn(boolean on) { autoSpawn = on; save(); }
	static boolean minimapLeft() { return "left".equals(minimapPos); }
	static void setMinimapLeft(boolean left) { minimapPos = left ? "left" : "right"; save(); }
	static void setMinimap(boolean on) { minimap = on; save(); }
	static void setMinimapContainers(boolean on) { miniContainers = on; save(); }
	static void setMinimapExtracts(boolean on) { miniExtracts = on; save(); }
	static void setDebug(boolean on) { debug = on; save(); }
	static boolean updateNotice() { return updateNotice; }
	static void setUpdateNotice(boolean on) { updateNotice = on; save(); }
	static boolean flashbackRaids() { return flashbackRaids; }
	static void setFlashbackRaids(boolean on) { flashbackRaids = on; save(); }
	static boolean stashViewer() { return stashViewer; }
	static boolean dumpIgnored(int slot) { return dumpIgnore.contains(slot); }
	static void toggleDumpIgnored(int slot) { if (!dumpIgnore.remove(slot)) dumpIgnore.add(slot); save(); }
	static void setStashViewer(boolean on) { stashViewer = on; save(); }
	static boolean recordMovement() { return recordMovement; }
	static boolean catalogueHideInRaid() { return catalogueHideInRaid; }
	static void setCatalogueHideInRaid(boolean on) { catalogueHideInRaid = on; save(); }
	static boolean huskOnly() { return huskOnly; }
	static boolean plannerOnQueueMenu() { return plannerOnQueueMenu; }
	static void setPlannerOnQueueMenu(boolean on) { plannerOnQueueMenu = on; save(); }
	static boolean emptySpotWarning() { return emptySpotWarning; }
	static void setEmptySpotWarning(boolean on) { emptySpotWarning = on; save(); }
	static boolean spotIndicators() { return spotIndicators; }
	static void setSpotIndicators(boolean on) { spotIndicators = on; save(); }
	static boolean raidOverview() { return raidOverview; }
	static void setRaidOverview(boolean on) { raidOverview = on; save(); }
	static boolean presetPending() { return presetPending; }

	static void applyPreset(boolean newcomer) {
		if (newcomer) {
			rateDisplay = "percent";
			plannerOnQueueMenu = true;
			autoSearch = true;
		} else {
			catalogueHideInRaid = true;
			plannerOnQueueMenu = true;
			spotIndicators = false;
			emptySpotWarning = false;
			autoSearch = false;
		}
		presetPending = false;
		save();
		version++;
	}
	static void setHuskOnly(boolean on) { huskOnly = on; save(); }
	static void setRecordMovement(boolean on) { recordMovement = on; save(); }

	static int version() { return version; }

	static void foldGroupKeys() {
		boolean changed = false;
		List<String> l = new ArrayList<>();
		for (String k : items) {
			String g = ItemGroups.fold(k);
			if (g == null) g = k;
			if (!g.equals(k)) {
				changed = true;
				Checklist.rename(k, g);
			}
			if (!l.contains(g)) l.add(g);
		}
		if (!changed) return;
		items.clear();
		items.addAll(l);
		version++;
		save();
	}

	static void adoptKey(String key) {
		if (key == null || items.contains(key)) return;
		String name = ItemView.displayName(key);
		if (name == null || name.equals(key) || !items.contains(name)) return;
		List<String> l = new ArrayList<>(items);
		l.set(l.indexOf(name), key);
		items.clear();
		items.addAll(l);
		version++;
		save();
		Checklist.rename(name, key);
	}

	static void toggle(String key) {
		List<String> before = new ArrayList<>(items);
		if (!items.remove(key)) items.add(key);
		PlannerState.itemsChanged(before, items);
		version++;
		save();
	}

	static void setItems(java.util.Collection<String> keys) {
		List<String> before = new ArrayList<>(items);
		items.clear();
		items.addAll(keys);
		PlannerState.itemsChanged(before, items);
		version++;
		save();
	}
}
