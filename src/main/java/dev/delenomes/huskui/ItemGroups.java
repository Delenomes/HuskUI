package dev.delenomes.huskui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.item.ItemStack;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ItemGroups {
	static final String PREFIX = "money/note_";
	static final long NONE = Long.MIN_VALUE;

	private static final Pattern GROUP_KEY = Pattern.compile("money/note_[a-z]+");
	private static final Pattern NBT_AMOUNT = Pattern.compile("husk:note_amount\"?\\s*:\\s*\"?(\\d+)");
	private static final Pattern NBT_RARITY = Pattern.compile("husk:rarity\"?\\s*:\\s*\"([A-Za-z_]+)\"");
	private static final String[] KEEP = { "minecraft:custom_model_data", "minecraft:item_model", "minecraft:max_stack_size",
			"minecraft:enchantment_glint_override" };
	private static final String GREY = "#7A7160", LABEL = "#A39B85", VALUE = "#DED6C2", NAME = "#D9C084";

	static final class Stats {
		long min = Long.MAX_VALUE, max = Long.MIN_VALUE, n, sum;

		void see(long v) { min = Math.min(min, v); max = Math.max(max, v); }
		void add(long v) { see(v); n++; sum += v; }
		boolean any() { return min <= max; }
	}

	private static final Map<String, String> folds = new HashMap<>();
	private static final Map<String, Stats> collectiveStats = new HashMap<>();
	private static final Map<String, Stats> personalStats = new HashMap<>();
	private static final Map<String, JsonObject> personalBase = new HashMap<>();
	private static final Map<String, JsonElement[]> shown = new HashMap<>();

	private ItemGroups() {}

	static boolean isGroupKey(String key) { return key != null && GROUP_KEY.matcher(key).matches(); }

	static String keyOf(ItemStack st, JsonElement json) {
		JsonObject pbv = bukkit(json);
		if (pbv != null) return pbv.has("husk:note_amount") ? group(str(pbv, "husk:rarity"), str(pbv, "husk:id")) : null;
		String nbt = nbt(st);
		if (nbt == null || !NBT_AMOUNT.matcher(nbt).find()) return null;
		Matcher m = NBT_RARITY.matcher(nbt);
		return group(m.find() ? m.group(1) : null, ContainerTracker.huskId(st));
	}

	static long valueOf(ItemStack st, JsonElement json) {
		JsonObject pbv = bukkit(json);
		if (pbv != null) return pbv.has("husk:note_amount") ? number(pbv.get("husk:note_amount")) : NONE;
		String nbt = nbt(st);
		Matcher m = nbt == null ? null : NBT_AMOUNT.matcher(nbt);
		return m != null && m.find() ? number(new JsonPrimitive(m.group(1))) : NONE;
	}

	private static String group(String rarity, String huskId) {
		String r = rarity != null ? rarity : HuskItems.str(huskId, "rarity");
		return r == null || r.isBlank() ? null : PREFIX + r.trim().toLowerCase(Locale.ROOT);
	}

	static String fold(String key) {
		if (key == null || !key.startsWith("money/") || isGroupKey(key)) return key;
		String g = folds.get(key);
		if (g != null) return g;
		if ("MONEY".equals(HuskItems.str(key, "type")) || "CURRENCY".equals(HuskItems.str(key, "category")))
			g = group(HuskItems.str(key, "rarity"), null);
		if (g == null) g = groupOfSnapshot(LootStore.rawSnapshot(key));
		if (g == null) return key;
		folds.put(key, g);
		return g;
	}

	private static String groupOfSnapshot(JsonElement snap) {
		JsonObject pbv = bukkit(snap);
		return pbv != null && pbv.has("husk:note_amount") ? group(str(pbv, "husk:rarity"), str(pbv, "husk:id")) : null;
	}

	static void seedPersonal(String key, JsonElement snap) {
		if (key == null || !key.startsWith("money/") || isGroupKey(key)) return;
		String g = groupOfSnapshot(snap);
		if (g == null) return;
		folds.put(key, g);
		long v = valueOf(null, snap);
		if (v != NONE) personalStats.computeIfAbsent(g, k -> new Stats()).see(v);
		JsonObject b = base(snap, g);
		if (b != null) personalBase.putIfAbsent(g, b);
		changed(g);
	}

	static void notePersonal(String key, long value) {
		if (value == NONE || !isGroupKey(key)) return;
		personalStats.computeIfAbsent(key, k -> new Stats()).add(value);
		changed(key);
	}

	static void resetPersonal() {
		personalStats.clear();
		personalBase.clear();
		shown.clear();
	}

	static void foldCollective(LootStore.Collective c) {
		collectiveStats.clear();
		shown.clear();
		for (Map.Entry<String, LootStore.CValue> e : c.values.entrySet()) {
			LootStore.CValue v = e.getValue();
			if (v == null || v.min > v.max) continue;
			Stats s = new Stats();
			s.min = v.min;
			s.max = v.max;
			s.n = v.n;
			s.sum = v.sum;
			collectiveStats.put(e.getKey(), s);
		}
		Map<String, String> f = new HashMap<>();
		for (Map.Entry<String, JsonElement> e : c.catalog.entrySet()) {
			String k = e.getKey();
			if (!k.startsWith("money/") || isGroupKey(k)) continue;
			String g = groupOfSnapshot(e.getValue());
			if (g == null && "MONEY".equals(HuskItems.str(k, "type"))) g = group(HuskItems.str(k, "rarity"), null);
			if (g != null) f.put(k, g);
		}
		Map<String, Integer> weight = new HashMap<>();
		for (LootStore.CMap m : c.maps.values()) {
			for (LootStore.CContainer cc : m.containers.values()) {
				boolean any = false;
				for (String k : cc.items.keySet()) {
					if (!k.startsWith("money/") || isGroupKey(k)) continue;
					String g = f.containsKey(k) ? f.get(k) : fold(k);
					if (g != null && !g.equals(k)) { f.put(k, g); any = true; }
				}
				if (!any) continue;
				Map<String, Integer> items = new LinkedHashMap<>();
				for (Map.Entry<String, Integer> it : cc.items.entrySet()) {
					String k = f.getOrDefault(it.getKey(), it.getKey());
					items.merge(k, it.getValue(), Integer::sum);
					if (!k.equals(it.getKey())) weight.merge(it.getKey(), it.getValue(), Integer::sum);
				}
				cc.items = items;
			}
		}
		if (f.isEmpty()) return;
		folds.putAll(f);
		Map<String, String> bestMember = new HashMap<>();
		for (Map.Entry<String, String> e : f.entrySet()) {
			JsonElement snap = c.catalog.get(e.getKey());
			if (snap == null) continue;
			long v = valueOf(null, snap);
			if (v != NONE) collectiveStats.computeIfAbsent(e.getValue(), k -> new Stats()).see(v);
			String cur = bestMember.get(e.getValue());
			if (cur == null || weight.getOrDefault(e.getKey(), 0) > weight.getOrDefault(cur, 0)) bestMember.put(e.getValue(), e.getKey());
		}
		for (Map.Entry<String, String> e : bestMember.entrySet()) {
			if (c.catalog.containsKey(e.getKey())) continue;
			JsonObject b = base(c.catalog.get(e.getValue()), e.getKey());
			if (b != null) c.catalog.put(e.getKey(), b);
		}
		for (String k : f.keySet()) c.catalog.remove(k);
		System.out.println("[HuskUI] money notes: folded " + f.size() + " older key(s) into " + bestMember.size() + " rarity group(s)");
	}

	private static void changed(String key) {
		shown.remove(key);
		ItemView.invalidateLoot(key);
	}

	static Stats stats(String key) {
		Stats a = collectiveStats.get(key), b = personalStats.get(key);
		if (a == null && b == null) return null;
		Stats s = new Stats();
		for (Stats x : new Stats[] { a, b }) {
			if (x == null || !x.any()) continue;
			s.see(x.min);
			s.see(x.max);
		}
		Stats avg = a != null && a.n > 0 ? a : b;
		if (avg != null) { s.n = avg.n; s.sum = avg.sum; }
		return s;
	}

	static JsonElement display(String key, JsonElement base) {
		JsonElement[] c = shown.get(key);
		if (c != null && c[0] == base) return c[1];
		JsonObject b = base != null && base.isJsonObject() ? base.getAsJsonObject() : fallbackBase(key);
		if (b == null) return base;
		JsonObject o = b.deepCopy();
		JsonObject comps = o.has("components") && o.get("components").isJsonObject() ? o.getAsJsonObject("components") : new JsonObject();
		o.add("components", comps);
		JsonArray lore = comps.has("minecraft:lore") && comps.get("minecraft:lore").isJsonArray() ? comps.getAsJsonArray("minecraft:lore") : new JsonArray();
		JsonArray nl = new JsonArray();
		if (lore.size() > 0) nl.add(lore.get(0));
		Stats s = stats(key);
		if (s != null && s.any()) {
			nl.add("");
			JsonObject worth = text("Worth ", LABEL);
			JsonArray ex = new JsonArray();
			ex.add(text(s.min == s.max ? money(s.min) : money(s.min) + " \u2013 " + money(s.max), VALUE));
			worth.add("extra", ex);
			nl.add(worth);
			if (s.n > 1) nl.add(text("Average " + money(Math.round((double) s.sum / s.n)) + " over " + s.n + " notes", GREY));
		}
		comps.add("minecraft:lore", nl);
		shown.put(key, new JsonElement[] { base, o });
		return o;
	}

	private static JsonObject fallbackBase(String key) {
		JsonObject b = personalBase.get(key);
		if (b != null) return b;
		String rarity = key.substring(PREFIX.length()).toUpperCase(Locale.ROOT);
		for (String k : HuskItems.keys()) {
			if ("MONEY".equals(HuskItems.str(k, "type")) && rarity.equalsIgnoreCase(HuskItems.str(k, "rarity"))) {
				b = base(HuskItems.snapshot(k), key);
				if (b != null) return b;
			}
		}
		return null;
	}

	static JsonObject base(JsonElement snap, String key) {
		if (snap == null || !snap.isJsonObject() || !isGroupKey(key)) return null;
		JsonObject src = snap.getAsJsonObject();
		JsonObject sc = src.has("components") && src.get("components").isJsonObject() ? src.getAsJsonObject("components") : new JsonObject();
		String rarity = key.substring(PREFIX.length()).toUpperCase(Locale.ROOT);
		JsonObject comps = new JsonObject();
		for (String k : KEEP) if (sc.has(k)) comps.add(k, sc.get(k).deepCopy());

		JsonObject nameNode = firstText(sc.get("minecraft:item_name"), null);
		if (nameNode == null) nameNode = text("Money Note", NAME);
		JsonElement first = sc.has("minecraft:lore") && sc.get("minecraft:lore").isJsonArray() && sc.getAsJsonArray("minecraft:lore").size() > 0
				? sc.getAsJsonArray("minecraft:lore").get(0) : null;
		JsonObject rar = firstText(first, rarity);
		if (rar == null) rar = firstColoured(first);
		if (rar == null) rar = text(rarity.charAt(0) + rarity.substring(1).toLowerCase(Locale.ROOT), HuskItems.color(rarity));

		JsonObject paren = text("(", GREY);
		JsonArray pe = new JsonArray();
		pe.add(rar);
		pe.add(text(")", GREY));
		paren.add("extra", pe);
		JsonObject name = text("", null);
		JsonArray ne = new JsonArray();
		ne.add(nameNode);
		ne.add(" ");
		ne.add(paren);
		name.add("extra", ne);
		name.addProperty("italic", false);
		comps.add("minecraft:item_name", name);

		JsonArray lore = new JsonArray();
		if (first != null) {
			lore.add(first.deepCopy());
		} else {
			JsonObject line = text("", null);
			JsonObject br = text("[", GREY);
			JsonArray be = new JsonArray();
			be.add(rar.deepCopy());
			br.add("extra", be);
			JsonArray le = new JsonArray();
			le.add(br);
			le.add(text("]", GREY));
			line.add("extra", le);
			line.addProperty("italic", false);
			lore.add(line);
		}
		comps.add("minecraft:lore", lore);

		JsonObject pbv = new JsonObject();
		pbv.addProperty("husk:id", key);
		pbv.addProperty("husk:rarity", rarity);
		pbv.addProperty("husk:category", "CURRENCY");
		JsonObject cd = new JsonObject();
		cd.add("PublicBukkitValues", pbv);
		comps.add("minecraft:custom_data", cd);

		JsonObject o = new JsonObject();
		o.addProperty("id", src.has("id") && src.get("id").isJsonPrimitive() ? src.get("id").getAsString() : "minecraft:paper");
		o.addProperty("count", 1);
		o.add("components", comps);
		return o;
	}

	static String money(long v) { return "$" + String.format(Locale.ROOT, "%,d", v); }

	private static JsonObject text(String s, String color) {
		JsonObject o = new JsonObject();
		o.addProperty("text", s);
		if (color != null) o.addProperty("color", color);
		if (!s.isEmpty() || color != null) o.addProperty("italic", false);
		return o;
	}

	private static JsonObject firstText(JsonElement e, String want) {
		if (e == null || !e.isJsonObject()) return null;
		JsonObject o = e.getAsJsonObject();
		String t = o.has("text") && o.get("text").isJsonPrimitive() ? o.get("text").getAsString() : "";
		if (!t.isBlank() && (want == null || t.trim().equalsIgnoreCase(want))) return node(t, o);
		if (o.has("extra") && o.get("extra").isJsonArray()) {
			for (JsonElement x : o.getAsJsonArray("extra")) {
				JsonObject r = firstText(x, want);
				if (r != null) return r;
			}
		}
		return null;
	}

	private static JsonObject firstColoured(JsonElement e) {
		if (e == null || !e.isJsonObject()) return null;
		JsonObject o = e.getAsJsonObject();
		String t = o.has("text") && o.get("text").isJsonPrimitive() ? o.get("text").getAsString().trim() : "";
		if (!t.isEmpty() && !t.equals("[") && !t.equals("]") && o.has("color")) return node(t, o);
		if (o.has("extra") && o.get("extra").isJsonArray()) {
			for (JsonElement x : o.getAsJsonArray("extra")) {
				JsonObject r = firstColoured(x);
				if (r != null) return r;
			}
		}
		return null;
	}

	private static JsonObject node(String t, JsonObject from) {
		return text(t.trim(), from.has("color") && from.get("color").isJsonPrimitive() ? from.get("color").getAsString() : null);
	}

	private static JsonObject bukkit(JsonElement json) {
		try {
			if (json == null || !json.isJsonObject()) return null;
			JsonObject comps = json.getAsJsonObject().getAsJsonObject("components");
			if (comps == null || !comps.has("minecraft:custom_data") || !comps.get("minecraft:custom_data").isJsonObject()) return null;
			JsonObject cd = comps.getAsJsonObject("minecraft:custom_data");
			return cd.has("PublicBukkitValues") && cd.get("PublicBukkitValues").isJsonObject() ? cd.getAsJsonObject("PublicBukkitValues") : null;
		} catch (Exception e) {
			return null;
		}
	}

	private static String nbt(ItemStack st) {
		try {
			if (st == null) return null;
			NbtComponent data = st.get(DataComponentTypes.CUSTOM_DATA);
			return data == null ? null : data.copyNbt().toString();
		} catch (Throwable t) {
			return null;
		}
	}

	private static String str(JsonObject o, String k) {
		return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
	}

	private static long number(JsonElement e) {
		try {
			String s = e.getAsString().replaceAll("[^0-9-]", "");
			return s.isEmpty() ? NONE : Long.parseLong(s);
		} catch (Exception ex) {
			return NONE;
		}
	}
}
