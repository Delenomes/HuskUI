package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class HuskItems {
	private static final Map<String, JsonObject> items = new LinkedHashMap<>();
	private static final Map<String, JsonObject> built = new LinkedHashMap<>();
	private static final Map<String, String> COLOR = Map.of("COMMON", "#B7B7B7", "UNCOMMON", "#00FF00", "RARE", "#3DA5FF",
			"EPIC", "#9900FF", "LEGENDARY", "#FFE599", "MYTHIC", "#FF0000", "EXOTIC", "#FF0000");

	private HuskItems() {}

	static void load() {
		items.clear();
		built.clear();
		try (InputStream in = HuskItems.class.getResourceAsStream("/assets/huskui/data/items.json")) {
			if (in == null) return;
			JsonObject root = new Gson().fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
			for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("items").entrySet())
				if (e.getValue().isJsonObject()) items.put(e.getKey(), e.getValue().getAsJsonObject());
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to load items.json: " + e);
		}
		System.out.println("[HuskUI] server items: " + items.size());
	}

	static String color(String rarity) {
		return rarity == null ? "#FFFFFF" : COLOR.getOrDefault(rarity.toUpperCase(Locale.ROOT), "#FFFFFF");
	}
	static Set<String> keys() { return Collections.unmodifiableSet(items.keySet()); }

	static String str(String key, String field) {
		JsonObject o = items.get(key);
		return o != null && o.has(field) && o.get(field).isJsonPrimitive() ? o.get(field).getAsString() : null;
	}

	static JsonObject snapshot(String key) {
		if (!items.containsKey(key)) return null;
		return built.computeIfAbsent(key, k -> {
			JsonObject o = items.get(k);
			JsonObject comps = new JsonObject();
			if (o.has("model")) comps.addProperty("minecraft:item_model", o.get("model").getAsString());
			JsonObject name = new JsonObject();
			name.addProperty("text", str(k, "name") == null ? k : str(k, "name"));
			name.addProperty("italic", false);
			comps.add("minecraft:item_name", name);
			String rarity = str(k, "rarity");
			if (rarity != null && COLOR.containsKey(rarity.toUpperCase(Locale.ROOT))) {
				String r = rarity.toUpperCase(Locale.ROOT);
				JsonObject word = new JsonObject();
				word.addProperty("text", r.charAt(0) + r.substring(1).toLowerCase(Locale.ROOT));
				word.addProperty("color", COLOR.get(r));
				JsonObject open = new JsonObject();
				open.addProperty("text", "[");
				open.addProperty("color", "#7A7160");
				JsonArray inner = new JsonArray();
				inner.add(word);
				open.add("extra", inner);
				JsonObject close = new JsonObject();
				close.addProperty("text", "]");
				close.addProperty("color", "#7A7160");
				JsonObject line = new JsonObject();
				line.addProperty("text", "");
				JsonArray extra = new JsonArray();
				extra.add(open);
				extra.add(close);
				line.add("extra", extra);
				line.addProperty("italic", false);
				JsonArray lore = new JsonArray();
				lore.add(line);
				comps.add("minecraft:lore", lore);
			}
			JsonObject stack = new JsonObject();
			stack.addProperty("id", str(k, "material") == null ? "minecraft:paper" : str(k, "material"));
			stack.addProperty("count", 1);
			stack.add("components", comps);
			return stack;
		});
	}
}
