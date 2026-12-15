package dev.delenomes.huskui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class Rarity {
	record Info(int rank, String name, int color) {}

	static final Info NONE = new Info(0, "", 0);
	private static final Map<String, Integer> RANK = Map.of("common", 1, "uncommon", 2, "rare", 3, "epic", 4,
			"legendary", 5, "mythic", 6, "exotic", 6);
	private static final int[] DEFAULT = { 0, 0xFFB7B7B7, 0xFF00FF00, 0xFF3DA5FF, 0xFF9900FF, 0xFFFFE599, 0xFFFF0000 };
	private static final Map<String, Info> cache = new HashMap<>();

	private Rarity() {}

	static void clearCache() { cache.clear(); }

	static void forget(String key) { cache.remove(key); }

	static Info of(String key) {
		return cache.computeIfAbsent(key, k -> fromStack(LootStore.snapshot(k)));
	}

	static Info fromStack(JsonElement stack) {
		try {
			if (stack == null || !stack.isJsonObject()) return NONE;
			JsonObject comps = stack.getAsJsonObject().getAsJsonObject("components");
			if (comps == null || !comps.has("minecraft:lore")) return NONE;
			Info[] best = { NONE };
			walk(comps.get("minecraft:lore"), best);
			return best[0];
		} catch (Exception e) {
			return NONE;
		}
	}

	private static void walk(JsonElement e, Info[] best) {
		if (e == null || e.isJsonNull()) return;
		if (e.isJsonArray()) { for (JsonElement x : (JsonArray) e) walk(x, best); return; }
		if (e.isJsonPrimitive()) { check(e.getAsString(), null, best); return; }
		if (!e.isJsonObject()) return;
		JsonObject o = e.getAsJsonObject();
		if (o.has("text") && o.get("text").isJsonPrimitive())
			check(o.get("text").getAsString(), o.has("color") && o.get("color").isJsonPrimitive() ? o.get("color").getAsString() : null, best);
		if (o.has("extra")) walk(o.get("extra"), best);
	}

	private static void check(String text, String color, Info[] best) {
		String w = text.trim().toLowerCase(Locale.ROOT);
		Integer r = RANK.get(w);
		if (r == null || r <= best[0].rank()) return;
		int c = DEFAULT[r];
		if (color != null && color.matches("#[0-9A-Fa-f]{6}")) c = 0xFF000000 | Integer.parseInt(color.substring(1), 16);
		String name = r == 6 ? "Mythic" : Character.toUpperCase(w.charAt(0)) + w.substring(1);
		best[0] = new Info(r, name, c);
	}
}
