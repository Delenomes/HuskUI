package dev.delenomes.huskui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

final class ContainerModels {
	private static final class Entry {
		String model;
		JsonElement stack;
		boolean verified = true;
	}

	private static final Map<String, Entry> entries = new HashMap<>();
	private static final java.util.Set<String> models = new java.util.HashSet<>();

	private ContainerModels() {}

	static void load() {
		loads++;
		entries.clear();
		try {
			String json = null;
			Path override = FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("container_models.json");
			if (Files.exists(override)) {
				json = new String(Files.readAllBytes(override), StandardCharsets.UTF_8);
			} else {
				try (InputStream in = ContainerModels.class.getResourceAsStream("/assets/huskui/container_models.json")) {
					if (in != null) json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
				}
			}
			if (json != null) {
				JsonObject root = JsonParser.parseString(json).getAsJsonObject();
				if (root.has("containers") && root.get("containers").isJsonObject()) {
					for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("containers").entrySet()) {
						if (!e.getValue().isJsonObject()) continue;
						JsonObject o = e.getValue().getAsJsonObject();
						Entry en = new Entry();
						if (o.has("model") && o.get("model").isJsonPrimitive()) en.model = o.get("model").getAsString();
						if (o.has("stack") && !o.get("stack").isJsonNull()) en.stack = o.get("stack");
						if (o.has("verified") && o.get("verified").isJsonPrimitive()) en.verified = o.get("verified").getAsBoolean();
						entries.put(e.getKey(), en);
					}
				}
			}
			models.clear();
			for (Entry en : entries.values()) {
				String m = en.model != null && !en.model.isBlank() ? en.model : ModelSig.of(en.stack);
				if (m != null) models.add(m);
			}
			long confirmed = entries.values().stream().filter(x -> x.verified).count();
			System.out.println("[HuskUI] container models: " + entries.size() + " entr(ies), " + confirmed + " confirmed");
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to load container models: " + e);
			entries.clear();
		}
	}

	private static Entry confirmed(String container) {
		Entry e = entries.get(container);
		return e != null && e.verified ? e : null;
	}

	static boolean isConfirmed(String container) { return confirmed(container) != null; }

	static JsonElement confirmedStack(String container) {
		Entry e = confirmed(container);
		return e == null ? null : e.stack;
	}

	static String confirmedModel(String container) {
		Entry e = confirmed(container);
		if (e == null) return null;
		if (e.model != null && !e.model.isBlank()) return e.model;
		return ModelSig.of(e.stack);
	}

	static boolean isContainerModel(String sig) {
		return sig != null && (models.contains(sig) || (sig.startsWith("model:") && owner(sig) != null));
	}

	private static String draftModel(String container) {
		Entry e = entries.get(container);
		if (e == null) return null;
		return e.model != null && !e.model.isBlank() ? e.model : ModelSig.of(e.stack);
	}

	private static Map<String, String> owners = new HashMap<>();
	private static Map<String, List<String>> sigsByName = new HashMap<>();
	private static long ownersStamp = Long.MIN_VALUE;
	private static int loads;

	private static void resolve() {
		long stamp = ((long) LootStore.dataVersion() << 32) ^ ((long) ContainerSpots.version() << 16) ^ loads;
		if (stamp == ownersStamp) return;
		ownersStamp = stamp;
		Map<String, String> own = new HashMap<>();
		Map<String, List<String>> by = new HashMap<>();
		Map<String, Integer> searches = new HashMap<>();
		String prev = LootStore.usedMap();
		LootStore.useMap(LootStore.ALL);
		try {
			for (String n : LootStore.containerNames()) searches.put(n, LootStore.totalSearches(n));
		} finally {
			LootStore.useMap(prev);
		}
		for (String n : entries.keySet()) searches.putIfAbsent(n, 0);
		List<String> names = new ArrayList<>(searches.keySet());
		names.sort((a, b) -> {
			int c = Integer.compare(searches.get(b), searches.get(a));
			return c != 0 ? c : a.compareTo(b);
		});
		for (String n : names) {
			String m = confirmedModel(n);
			if (m != null && !own.containsKey(m)) claim(own, by, m, n);
		}
		List<Map.Entry<String, Map<String, Integer>>> ev = new ArrayList<>(ContainerSpots.searchedModels().entrySet());
		Map<String, String> topOf = new HashMap<>();
		Map<String, Integer> topCount = new HashMap<>();
		for (Map.Entry<String, Map<String, Integer>> e : ev) {
			Map<String, Integer> merged = new HashMap<>();
			int total = 0;
			for (Map.Entry<String, Integer> ne : e.getValue().entrySet()) {
				merged.merge(ContainerAliases.resolve(ne.getKey()), ne.getValue(), Integer::sum);
				total += ne.getValue();
			}
			String top = null;
			int tn = 0;
			for (Map.Entry<String, Integer> me : merged.entrySet()) if (me.getValue() > tn) { top = me.getKey(); tn = me.getValue(); }
			if (top == null || tn < 3 || tn * 2 <= total) continue;
			topOf.put(e.getKey(), top);
			topCount.put(e.getKey(), tn);
		}
		List<String> evSigs = new ArrayList<>(topOf.keySet());
		evSigs.sort((a, b) -> Integer.compare(topCount.get(b), topCount.get(a)));
		for (String sig : evSigs) {
			String n = topOf.get(sig);
			if (own.containsKey(sig) || isConfirmed(n)) continue;
			claim(own, by, sig, n);
		}
		java.util.Set<String> onMaps = ContainerSpots.allSignatures();
		for (String n : names) {
			if (by.containsKey(n)) continue;
			String d = draftModel(n);
			if (d != null && onMaps.contains(d) && !own.containsKey(d)) claim(own, by, d, n);
		}
		for (String n : names) {
			if (by.containsKey(n)) continue;
			String i = ModelSig.of(LootStore.iconStack(n));
			if (i != null && !own.containsKey(i)) claim(own, by, i, n);
		}
		for (String n : names) {
			if (by.containsKey(n)) continue;
			String d = draftModel(n);
			if (d != null && !own.containsKey(d)) claim(own, by, d, n);
		}
		owners = own;
		sigsByName = by;
	}

	private static void claim(Map<String, String> own, Map<String, List<String>> by, String sig, String name) {
		own.put(sig, name);
		by.computeIfAbsent(name, k -> new ArrayList<>()).add(sig);
	}

	static String owner(String sig) {
		if (sig == null) return null;
		resolve();
		return owners.get(sig);
	}

	static List<String> signatures(String container) {
		if (container == null) return List.of();
		resolve();
		List<String> l = sigsByName.get(container);
		return l == null ? List.of() : l;
	}

	static String signature(String container) {
		List<String> l = signatures(container);
		return l.isEmpty() ? null : l.get(0);
	}
}
