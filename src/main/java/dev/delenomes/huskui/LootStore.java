package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;

public final class LootStore {
	public static final class Drop {
		public final String key;
		public final int amount;
		public final long value;
		public Drop(String key, int amount) { this(key, amount, ItemGroups.NONE); }
		public Drop(String key, int amount, long value) { this.key = key; this.amount = amount; this.value = value; }
	}

	public static final class Search {
		public long time;
		public String session = "";
		public int seq;
		public String raid = "", map = "";
		public String container = "";
		public boolean corpse;
		public String corpseName, corpseSkin;
		public List<Drop> drops = new ArrayList<>();
	}

	public static final class CMap {
		public Map<String, CContainer> containers = new LinkedHashMap<>();
	}

	public static final class CContainer {
		public int searches = 0;
		public int nodes = 0;
		public int minNodes = 0, maxNodes = 0;
		public Map<String, Integer> items = new LinkedHashMap<>();
	}

	public static final class CValue {
		public long min = Long.MAX_VALUE, max = Long.MIN_VALUE, n, sum;
	}

	public static final class CIcon {
		public String source = "";
		public JsonElement stack;
	}

	public static final int FORMAT = 5;

	public static final class Collective {
		public int formatVersion = FORMAT;
		public String generated;
		public Map<String, CMap> maps = new LinkedHashMap<>();
		public Map<String, JsonElement> catalog = new LinkedHashMap<>();
		public Map<String, CIcon> icons = new LinkedHashMap<>();
		public Map<String, CValue> values = new LinkedHashMap<>();
	}

	private static final class PIcon {
		String source = "";
		int votes = 0;
		JsonElement stack;
	}

	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

	private static Collective collective;
	private static final Set<String> collectiveItems = new HashSet<>();

	private static boolean loaded;
	private static Path personalFile, sessionFile;
	private static BufferedWriter out;
	private static String sessionId = "";
	private static int seq;
	private static int sessionStart;

	private static final List<Search> history = new ArrayList<>();
	private static final Map<String, RaidSession.Raid> raids = new LinkedHashMap<>();
	private static final Set<String> sessionRaids = new HashSet<>();
	private static final Map<String, Integer> counts = new HashMap<>();
	private static final Map<String, Set<String>> pDrops = new HashMap<>();
	private static String viewMap;
	private static final Map<String, JsonElement> pCatalog = new HashMap<>();
	private static final Map<String, String> pItemIds = new HashMap<>();
	private static final Map<String, List<PIcon>> pIcons = new HashMap<>();

	private LootStore() {}

	public static boolean isLoaded() { return loaded; }

	static Path dataDir() { return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("v5"); }

	private static String mk(String map, String container) { return map + "|" + container; }

	public static String cleanTitle(String s) {
		java.util.regex.Matcher m = TITLE_NAME.matcher(s);
		String name = m.find() ? m.group(1) : s;
		return name.replaceAll("[\u2066-\u2069]", "").replaceAll("\u00A7.", "").trim();
	}

	private static final java.util.regex.Pattern TITLE_NAME = java.util.regex.Pattern.compile("\u2068(.*?)\u2069");

	public static boolean isBlacklisted(String title) { return Blacklist.contains(title); }

	public static void addBlacklist(String title) {
		if (title != null && !title.isBlank()) { Blacklist.add(title); dataVersion++; }
	}

	public static void removeBlacklist(String title) { Blacklist.remove(title); dataVersion++; }

	public static void load(String serverId) {
		unload();
		System.out.println("[HuskUI] loot history: loading for " + serverId);
		try {
			Path dir = dataDir();
			Files.createDirectories(dir);
			String base = serverId.replaceAll("[^a-zA-Z0-9._-]", "_");
			personalFile = dir.resolve(base + ".personal.jsonl");
			sessionFile = dir.resolve(base + ".session.jsonl");
		} catch (IOException e) {
			System.err.println("[HuskUI] Cannot create data folder: " + e);
			return;
		}

		resetMemory();
		Map<String, Integer> maxSeq = new HashMap<>();
		try {
			if (Files.exists(personalFile)) {
				try (BufferedReader r = reader(personalFile)) {
					String line;
					while ((line = r.readLine()) != null) {
						JsonObject o = parse(line);
						if (o != null) apply(o, maxSeq);
					}
				}
			}
			if (Files.exists(sessionFile)) recoverSession(maxSeq);
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to load data: " + e);
		}

		sessionId = Long.toString(System.currentTimeMillis(), 36) + Integer.toString(new Random().nextInt(1296), 36);
		seq = 0;
		sessionStart = history.size();
		loaded = true;
		Tracking.foldGroupKeys();
	}

	public static void unload() {
		if (!loaded) return;
		System.out.println("[HuskUI] loot history: saving and closing");
		try {
			if (out != null) out.close();
		} catch (IOException ignored) {}
		out = null;
		try {
			if (Files.exists(sessionFile)) {
				String text = new String(Files.readAllBytes(sessionFile), StandardCharsets.UTF_8);
				if (!text.isBlank()) appendText(personalFile, text);
				Files.deleteIfExists(sessionFile);
			}
		} catch (IOException e) {
			System.err.println("[HuskUI] Could not merge session into personal file: " + e);
		}
		resetMemory();
		loaded = false;
	}

	private static void resetMemory() {
		dataVersion++;
		ItemView.clearCache();
		history.clear();
		raids.clear();
		sessionRaids.clear();
		counts.clear();
		pDrops.clear();
		pCatalog.clear();
		pItemIds.clear();
		pIcons.clear();
		ItemGroups.resetPersonal();
		sessionStart = 0;
	}

	private static void recoverSession(Map<String, Integer> maxSeq) throws IOException {
		StringBuilder sb = new StringBuilder();
		try (BufferedReader r = reader(sessionFile)) {
			String line;
			while ((line = r.readLine()) != null) {
				JsonObject o = parse(line);
				if (o == null) continue;
				if ("search".equals(str(o, "k"))) {
					int n = o.get("n").getAsInt();
					if (n <= maxSeq.getOrDefault(str(o, "s"), -1)) continue;
				}
				apply(o, maxSeq);
				sb.append(line).append('\n');
			}
		}
		if (sb.length() > 0) appendText(personalFile, sb.toString());
		Files.deleteIfExists(sessionFile);
		System.out.println("[HuskUI] merged a leftover session file into the personal data");
	}

	private static BufferedReader reader(Path p) throws IOException {
		return new BufferedReader(new InputStreamReader(Files.newInputStream(p), StandardCharsets.UTF_8));
	}

	private static JsonObject parse(String line) {
		if (line == null || line.isBlank()) return null;
		try {
			JsonElement e = JsonParser.parseString(line);
			return e.isJsonObject() ? e.getAsJsonObject() : null;
		} catch (Exception e) {
			return null;
		}
	}

	private static String str(JsonObject o, String k) {
		return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
	}

	private static void appendText(Path p, String text) throws IOException {
		Files.createDirectories(p.getParent());
		if (!Files.exists(p) || Files.size(p) == 0) text = "{\"k\":\"meta\",\"v\":" + FORMAT + "}\n" + text;
		boolean needNewline = false;
		if (Files.exists(p) && Files.size(p) > 0) {
			try (RandomAccessFile f = new RandomAccessFile(p.toFile(), "r")) {
				f.seek(f.length() - 1);
				needNewline = f.read() != '\n';
			}
		}
		Files.writeString(p, (needNewline ? "\n" : "") + text, StandardCharsets.UTF_8,
				StandardOpenOption.CREATE, StandardOpenOption.APPEND);
	}

	private static void apply(JsonObject o, Map<String, Integer> maxSeq) {
		try {
			switch (str(o, "k")) {
				case "search" -> {
					Search s = new Search();
					s.time = o.get("t").getAsLong();
					s.session = str(o, "s");
					s.seq = o.get("n").getAsInt();
					s.raid = str(o, "r");
					s.map = str(o, "m");
					s.container = ContainerAliases.resolve(str(o, "c"));
					s.corpse = o.has("corpse");
					if (o.has("pn")) s.corpseName = str(o, "pn");
					if (o.has("skin")) s.corpseSkin = str(o, "skin");
					Map<Integer, Long> vals = new HashMap<>();
					if (o.has("val") && o.get("val").isJsonArray()) {
						for (JsonElement e : o.getAsJsonArray("val")) {
							JsonArray a = e.getAsJsonArray();
							vals.put(a.get(0).getAsInt(), a.get(1).getAsLong());
						}
					}
					int idx = 0;
					for (JsonElement e : o.getAsJsonArray("i")) {
						JsonArray a = e.getAsJsonArray();
						s.drops.add(new Drop(ItemGroups.fold(a.get(0).getAsString()), a.get(1).getAsInt(),
								vals.getOrDefault(idx++, ItemGroups.NONE)));
					}
					addSearch(s);
					if (maxSeq != null) maxSeq.merge(s.session, s.seq, Math::max);
				}
				case "item" -> {
					String key = str(o, "key");
					if (!key.isEmpty()) {
						if (o.has("stack") && !o.get("stack").isJsonNull()) {
							pCatalog.putIfAbsent(key, o.get("stack"));
							ItemGroups.seedPersonal(key, o.get("stack"));
						}
						String id = str(o, "id");
						if (!id.isEmpty()) pItemIds.putIfAbsent(key, id);
					}
				}
				case "icon" -> addIconVote(str(o, "c"), str(o, "source"), o.get("stack"));
				case "raid" -> {
					RaidSession.Raid r = new RaidSession.Raid();
					r.id = str(o, "id");
					r.map = str(o, "m");
					r.instance = o.has("n") ? o.get("n").getAsInt() : 0;
					r.start = o.has("start") ? o.get("start").getAsLong() : 0;
					r.end = o.has("end") ? o.get("end").getAsLong() : 0;
					r.outcome = o.has("o") ? str(o, "o") : RaidSession.OPEN;
					if (!r.id.isEmpty()) raids.put(r.id, r);
				}
				default -> {}
			}
		} catch (Exception ignored) {}
	}

	private static void addSearch(Search s) {
		history.add(s);
		if (s.corpse || s.map.isEmpty()) return;
		counts.merge(mk(s.map, s.container), 1, Integer::sum);
		Set<String> set = pDrops.computeIfAbsent(mk(s.map, s.container), k -> new HashSet<>());
		for (Drop d : s.drops) {
			set.add(d.key);
			if (d.value != ItemGroups.NONE) ItemGroups.notePersonal(d.key, d.value);
		}
	}

	private static void addIconVote(String container, String source, JsonElement stack) {
		if (container.isEmpty() || stack == null || stack.isJsonNull()) return;
		List<PIcon> list = pIcons.computeIfAbsent(container, k -> new ArrayList<>());
		for (PIcon c : list) if (stack.equals(c.stack)) { c.votes++; return; }
		PIcon c = new PIcon();
		c.source = source;
		c.votes = 1;
		c.stack = stack;
		list.add(c);
	}

	private static void writeLine(JsonObject o) {
		if (!loaded || sessionFile == null) return;
		try {
			if (out == null) {
				Files.createDirectories(sessionFile.getParent());
				out = Files.newBufferedWriter(sessionFile, StandardCharsets.UTF_8,
						StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			}
			out.write(GSON.toJson(o));
			out.write('\n');
			out.flush();
		} catch (IOException e) {
			System.err.println("[HuskUI] Failed to write session data: " + e);
		}
	}

	public static void recordSearch(String container, List<Drop> drops, RaidSession.Raid raid, boolean corpse, CorpseSkin.Skin skin) {
		dataVersion++;
		if (!loaded) { System.out.println("[HuskUI] search in '" + container + "' NOT saved: loot history not loaded"); return; }
		if (raid == null) { System.out.println("[HuskUI] search in '" + container + "' NOT saved: not in a raid"); return; }
		if (!corpse && Blacklist.contains(container)) { System.out.println("[HuskUI] search in '" + container + "' NOT saved: blacklisted"); return; }
		Search s = new Search();
		s.time = System.currentTimeMillis();
		s.session = sessionId;
		s.seq = seq++;
		s.raid = raid.id;
		s.map = raid.map;
		s.container = ContainerAliases.resolve(container);
		s.corpse = corpse;
		if (skin != null) { s.corpseName = skin.name(); s.corpseSkin = skin.textures(); }
		s.drops = new ArrayList<>(drops);
		addSearch(s);

		JsonObject o = new JsonObject();
		o.addProperty("k", "search");
		o.addProperty("t", s.time);
		o.addProperty("s", s.session);
		o.addProperty("n", s.seq);
		o.addProperty("r", s.raid);
		o.addProperty("m", s.map);
		o.addProperty("c", container);
		if (corpse) {
			o.addProperty("corpse", 1);
			if (s.corpseName != null) o.addProperty("pn", s.corpseName);
			if (s.corpseSkin != null) o.addProperty("skin", s.corpseSkin);
		}
		JsonArray arr = new JsonArray();
		for (Drop d : s.drops) {
			JsonArray a = new JsonArray();
			a.add(d.key);
			a.add(d.amount);
			arr.add(a);
		}
		o.add("i", arr);
		JsonArray vals = new JsonArray();
		for (int i = 0; i < s.drops.size(); i++) {
			if (s.drops.get(i).value == ItemGroups.NONE) continue;
			JsonArray a = new JsonArray();
			a.add(i);
			a.add(s.drops.get(i).value);
			vals.add(a);
		}
		if (!vals.isEmpty()) o.add("val", vals);
		writeLine(o);
		System.out.println("[HuskUI] search in '" + container + "' saved to raid " + raid.id + " (" + raid.map + ")" + (corpse ? " as a player corpse" : ""));
	}

	static void recordRaid(RaidSession.Raid r) {
		if (r == null) return;
		System.out.println("[HuskUI] raid " + r.id + " on " + r.map + " #" + r.instance + ": " + r.outcome + (loaded ? "" : " (NOT saved: loot history not loaded)"));
		if (!loaded) return;
		raids.put(r.id, r);
		sessionRaids.add(r.id);
		viewMap = r.map;
		JsonObject o = new JsonObject();
		o.addProperty("k", "raid");
		o.addProperty("id", r.id);
		o.addProperty("m", r.map);
		o.addProperty("n", r.instance);
		o.addProperty("start", r.start);
		o.addProperty("end", r.end);
		o.addProperty("o", r.outcome);
		writeLine(o);
	}

	public static void addItemSnapshot(String key, String itemId, JsonElement stack) {
		if (!loaded || key == null) return;
		if (pCatalog.containsKey(key) || stack == null) return;
		pCatalog.put(key, stack);
		pItemIds.putIfAbsent(key, itemId);
		ItemView.invalidateLoot(key);
		Tracking.adoptKey(key);
		JsonObject o = new JsonObject();
		o.addProperty("k", "item");
		o.addProperty("key", key);
		o.addProperty("id", itemId);
		o.add("stack", stack);
		writeLine(o);
	}

	public static void recordIcon(String container, String source, JsonElement stack) {
		if (!loaded || stack == null || Blacklist.contains(container)) return;
		dataVersion++;
		addIconVote(container, source, stack);
		ItemView.invalidateContainer(container);
		JsonObject o = new JsonObject();
		o.addProperty("k", "icon");
		o.addProperty("c", container);
		o.addProperty("source", source);
		o.add("stack", stack);
		writeLine(o);
	}

	public static void loadCollective() {
		dataVersion++;
		ItemView.clearCache();
		collective = null;
		collectiveItems.clear();
		try {
			Collective c = null;
			String source = "none";
			Path dir = FabricLoader.getInstance().getConfigDir().resolve("huskui");
			Path override = dir.resolve("collective.json");
			if (Files.exists(override)) {
				c = parseCollective(new String(Files.readAllBytes(override), StandardCharsets.UTF_8));
				source = "config override";
			}
			if (c == null) {
				Collective jar = null, remote = null;
				try (InputStream in = LootStore.class.getResourceAsStream("/assets/huskui/collective.json")) {
					if (in != null) jar = parseCollective(new String(in.readAllBytes(), StandardCharsets.UTF_8));
				}
				Path rp = dir.resolve(REMOTE_COLLECTIVE);
				if (Files.exists(rp)) remote = parseCollective(new String(Files.readAllBytes(rp), StandardCharsets.UTF_8));
				if (remote != null && (jar == null || stamp(remote).compareTo(stamp(jar)) >= 0)) { c = remote; source = "downloaded"; }
				else if (jar != null) { c = jar; source = "mod jar"; }
			}
			if (c != null) {
				applyAliases(c);
				ItemGroups.foldCollective(c);
				for (CMap m : c.maps.values()) for (CContainer cc : m.containers.values()) collectiveItems.addAll(cc.items.keySet());
				collectiveItems.addAll(c.catalog.keySet());
				collective = c;
			}
			System.out.println("[HuskUI] collective data: "
					+ (collective == null ? "none" : collective.maps.size() + " map(s), " + collectiveItems.size() + " item(s), source: "
					+ source + ", generated " + collective.generated));
			Tracking.foldGroupKeys();
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to load collective data: " + e);
			collective = null;
		}
	}

	public static final String REMOTE_COLLECTIVE = "collective_remote.json";

	private static Collective parseCollective(String json) {
		Collective c = GSON.fromJson(json, Collective.class);
		if (c == null || c.formatVersion != FORMAT) return null;
		if (c.maps == null) c.maps = new LinkedHashMap<>();
		if (c.catalog == null) c.catalog = new LinkedHashMap<>();
		if (c.icons == null) c.icons = new LinkedHashMap<>();
		if (c.values == null) c.values = new LinkedHashMap<>();
		for (CMap m : c.maps.values()) {
			if (m.containers == null) m.containers = new LinkedHashMap<>();
			for (CContainer cc : m.containers.values()) if (cc.items == null) cc.items = new LinkedHashMap<>();
		}
		return c;
	}

	private static void applyAliases(Collective c) {
		if (ContainerAliases.isEmpty()) return;
		for (CMap m : c.maps.values()) m.containers = merged(m.containers);
		Map<String, CIcon> icons = new LinkedHashMap<>();
		for (Map.Entry<String, CIcon> e : c.icons.entrySet()) {
			String name = ContainerAliases.resolve(e.getKey());
			if (!icons.containsKey(name) || e.getKey().equals(name)) icons.put(name, e.getValue());
		}
		c.icons = icons;
	}

	private static Map<String, CContainer> merged(Map<String, CContainer> in) {
		Map<String, CContainer> out = new LinkedHashMap<>();
		for (Map.Entry<String, CContainer> e : in.entrySet()) {
			String name = ContainerAliases.resolve(e.getKey());
			CContainer t = out.computeIfAbsent(name, k -> new CContainer());
			CContainer a = e.getValue();
			t.searches += a.searches;
			t.nodes += a.nodes;
			t.minNodes = t.minNodes == 0 ? a.minNodes : (a.minNodes == 0 ? t.minNodes : Math.min(t.minNodes, a.minNodes));
			t.maxNodes = Math.max(t.maxNodes, a.maxNodes);
			for (Map.Entry<String, Integer> it : a.items.entrySet()) t.items.merge(it.getKey(), it.getValue(), Integer::sum);
		}
		return out;
	}

	private static String stamp(Collective c) { return c.generated == null ? "" : c.generated; }

	private static boolean visible(String container) { return !Blacklist.contains(container); }

	public static String map() {
		if (mapOverride != null) return mapOverride;
		String m = RaidSession.map();
		if (m != null) return m;
		if (viewMap == null) {
			for (RaidSession.Raid r : raids.values()) if (!r.map.isEmpty()) viewMap = r.map;
			if (viewMap == null) { List<String> all = maps(); viewMap = all.isEmpty() ? "" : all.get(0); }
		}
		return viewMap;
	}

	public static void setViewMap(String m) { viewMap = m; }

	private static String mapOverride;

	public static void useMap(String m) { mapOverride = m; }

	public static String usedMap() { return mapOverride; }

	public static final String ALL = "*";

	public static List<String> maps() {
		LinkedHashSet<String> set = new LinkedHashSet<>(Minimap.mapKeys());
		if (collective != null) set.addAll(collective.maps.keySet());
		for (RaidSession.Raid r : raids.values()) if (!r.map.isEmpty()) set.add(r.map);
		return new ArrayList<>(set);
	}

	private static Collective allFor;
	private static Map<String, CContainer> allMerged = Collections.emptyMap();

	private static Map<String, CContainer> cc() {
		if (collective == null) return Collections.emptyMap();
		if (ALL.equals(map())) {
			if (allFor != collective) {
				Map<String, CContainer> merged = new LinkedHashMap<>();
				for (CMap m : collective.maps.values()) {
					for (Map.Entry<String, CContainer> e : m.containers.entrySet()) {
						CContainer t = merged.computeIfAbsent(e.getKey(), k -> new CContainer());
						CContainer a = e.getValue();
						t.searches += a.searches;
						t.nodes += a.nodes;
						t.minNodes = t.minNodes == 0 ? a.minNodes : (a.minNodes == 0 ? t.minNodes : Math.min(t.minNodes, a.minNodes));
						t.maxNodes = Math.max(t.maxNodes, a.maxNodes);
						for (Map.Entry<String, Integer> it : a.items.entrySet()) t.items.merge(it.getKey(), it.getValue(), Integer::sum);
					}
				}
				allMerged = merged;
				allFor = collective;
			}
			return allMerged;
		}
		CMap m = collective.maps.get(map());
		return m == null ? Collections.emptyMap() : m.containers;
	}

	private static String containerOf(String key) {
		int i = key.indexOf('|');
		if (i < 0) return null;
		String m = map();
		return ALL.equals(m) || key.substring(0, i).equals(m) ? key.substring(i + 1) : null;
	}

	public static boolean collectiveKnowsContainer(String c) {
		return cc().containsKey(ContainerAliases.resolve(c));
	}

	public static boolean collectiveKnowsItem(String key) { return collectiveItems.contains(key); }

	private static volatile int dataVersion;

	public static int dataVersion() { return dataVersion; }

	public static int totalSearches(String container) {
		CContainer c = cc().get(container);
		return (c == null ? 0 : c.searches) + mySearches(container);
	}

	public static int mySearches(String container) {
		int n = 0;
		for (Map.Entry<String, Integer> e : counts.entrySet()) if (container.equals(containerOf(e.getKey()))) n += e.getValue();
		return n;
	}

	public static Double share(String container, String itemKey) {
		CContainer c = cc().get(container);
		if (c == null || (c.searches <= 0 && c.nodes <= 0)) return null;
		Integer hits = c.items.get(itemKey);
		if (hits == null) return null;
		int base = c.nodes > 0 ? c.nodes : c.searches;
		return Math.min(1.0, (double) hits / base);
	}

	public static Double chance(String container, String itemKey) {
		Double sh = share(container, itemKey);
		if (sh == null) return null;
		double avg = avgNodes(container);
		return avg > 0 ? Math.min(1.0, sh * avg) : sh;
	}

	public static final int MIN_HITS = 10;

	public static Integer hits(String container, String itemKey) {
		CContainer c = cc().get(container);
		return c == null ? null : c.items.get(itemKey);
	}

	public static boolean isCalculating(String container, String itemKey) {
		Integer h = hits(container, itemKey);
		return h != null && h < MIN_HITS;
	}

	public static final int WEIGHT_SCALE = 1000;

	public static Integer weight(String container, String itemKey) {
		Double ch = share(container, itemKey);
		if (ch == null) return null;
		return Math.max(1, (int) Math.round(ch * WEIGHT_SCALE));
	}

	public static double avgNodes(String container) {
		CContainer c = cc().get(container);
		return c == null || c.nodes <= 0 || c.searches <= 0 ? 0 : (double) c.nodes / c.searches;
	}

	private static double chanceOrZero(String container, String itemKey) {
		Double d = chance(container, itemKey);
		return d == null ? 0.0 : d;
	}

	public static List<String> containerNames() {
		Set<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER.thenComparing(String::compareTo));
		for (String c : cc().keySet()) if (visible(c)) set.add(c);
		for (String k : counts.keySet()) { String c = containerOf(k); if (c != null && visible(c)) set.add(c); }
		return new ArrayList<>(set);
	}

	public static List<String> allItemKeys() {
		Set<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER.thenComparing(String::compareTo));
		for (Map.Entry<String, CContainer> e : cc().entrySet())
			if (visible(e.getKey())) set.addAll(e.getValue().items.keySet());
		for (Map.Entry<String, Set<String>> e : pDrops.entrySet()) {
			String c = containerOf(e.getKey());
			if (c != null && visible(c)) set.addAll(e.getValue());
		}
		for (String k : HuskItems.keys()) set.add(ItemGroups.fold(k));
		return new ArrayList<>(set);
	}

	public static List<String> lootOf(String container) {
		List<String> out = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		if (cc().containsKey(container)) {
			List<Map.Entry<String, Integer>> l = new ArrayList<>(cc().get(container).items.entrySet());
			l.sort((a, b) -> {
				int c = Integer.compare(b.getValue(), a.getValue());
				return c != 0 ? c : a.getKey().compareToIgnoreCase(b.getKey());
			});
			for (Map.Entry<String, Integer> e : l) { out.add(e.getKey()); seen.add(e.getKey()); }
		}
		List<String> extra = new ArrayList<>();
		Set<String> mine = new HashSet<>();
		for (Map.Entry<String, Set<String>> e : pDrops.entrySet()) if (container.equals(containerOf(e.getKey()))) mine.addAll(e.getValue());
		for (String k : mine) if (!seen.contains(k)) extra.add(k);
		extra.sort(String.CASE_INSENSITIVE_ORDER);
		out.addAll(extra);
		return out;
	}

	public static List<String> containersOf(String itemKey) {
		List<String> known = new ArrayList<>();
		for (Map.Entry<String, CContainer> e : cc().entrySet())
			if (visible(e.getKey()) && e.getValue().items.containsKey(itemKey)) known.add(e.getKey());
		known.sort((a, b) -> {
			int c = Double.compare(chanceOrZero(b, itemKey), chanceOrZero(a, itemKey));
			return c != 0 ? c : a.compareToIgnoreCase(b);
		});
		Set<String> seen = new HashSet<>(known);
		List<String> extra = new ArrayList<>();
		for (Map.Entry<String, Set<String>> e : pDrops.entrySet()) {
			String c = containerOf(e.getKey());
			if (c != null && visible(c) && e.getValue().contains(itemKey) && !seen.contains(c)) extra.add(c);
		}
		extra.sort(String.CASE_INSENSITIVE_ORDER);
		known.addAll(extra);
		return known;
	}

	public static JsonElement snapshot(String itemKey) {
		JsonElement s = rawSnapshot(itemKey);
		return ItemGroups.isGroupKey(itemKey) ? ItemGroups.display(itemKey, s) : s;
	}

	static JsonElement rawSnapshot(String itemKey) {
		if (collective != null && collective.catalog.containsKey(itemKey)) return collective.catalog.get(itemKey);
		JsonElement own = pCatalog.get(itemKey);
		return own != null ? own : HuskItems.snapshot(itemKey);
	}

	public static String itemId(String itemKey) {
		JsonElement s = snapshot(itemKey);
		if (s != null && s.isJsonObject() && s.getAsJsonObject().has("id")) return s.getAsJsonObject().get("id").getAsString();
		return pItemIds.get(itemKey);
	}

	public static JsonElement iconStack(String container) {
		if (collective != null) {
			CIcon ic = collective.icons.get(container);
			if (ic != null && ic.stack != null) return ic.stack;
		}
		List<PIcon> list = new ArrayList<>();
		for (Map.Entry<String, List<PIcon>> e : pIcons.entrySet())
			if (e.getKey().equals(container) || ContainerAliases.resolve(e.getKey()).equals(container)) list.addAll(e.getValue());
		if (list.isEmpty()) return null;
		PIcon best = null;
		for (PIcon c : list) {
			boolean cd = "item_display".equals(c.source);
			boolean bd = best != null && "item_display".equals(best.source);
			if (best == null || c.votes > best.votes || (c.votes == best.votes && cd && !bd)) best = c;
		}
		return best == null ? null : best.stack;
	}

	public static List<Search> history(boolean sessionOnly) {
		List<Search> out = new ArrayList<>();
		int from = sessionOnly ? sessionStart : 0;
		for (int i = history.size() - 1; i >= from; i--) out.add(history.get(i));
		return out;
	}

	public static List<RaidSession.Raid> raids(boolean sessionOnly) {
		List<RaidSession.Raid> out = new ArrayList<>();
		for (RaidSession.Raid r : raids.values()) if (!sessionOnly || sessionRaids.contains(r.id)) out.add(r);
		out.sort((a, b) -> Long.compare(b.start, a.start));
		return out;
	}

	public static List<Search> searchesOf(String raidId) {
		List<Search> out = new ArrayList<>();
		for (Search s : history) if (s.raid.equals(raidId)) out.add(s);
		return out;
	}
}
