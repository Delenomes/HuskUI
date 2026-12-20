package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.registry.RegistryOps;
import net.minecraft.text.Text;
import net.minecraft.text.TextCodecs;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class MapStyles {
	record Style(String font, String icon, int from, int to) {}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final Map<String, Style> styles = new HashMap<>();
	private static final Map<String, String> names = new HashMap<>();
	private static final Map<String, Text> iconCache = new HashMap<>();
	private static final int ICON_DY = -5;
	private static Screen lastScanned;
	private static int scanTicks;

	private MapStyles() {}

	private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("map_styles.json"); }

	static void load() {
		styles.clear();
		styles.put("woods", new Style("cc:i5", new String(Character.toChars(0xF02C5)), 0xFF5C7A4A, 0xFF8CC152));
		styles.put("nether", new Style("cc:i5", new String(Character.toChars(0xF05D9)), 0xFF8A3A2A, 0xFFFF9440));
		styles.put("stronghold", new Style("cc:i5", new String(Character.toChars(0xF069A)), 0xFF7A6A55, 0xFFD9C084));
		names.clear();
		try {
			if (Files.exists(file())) {
				JsonObject root = GSON.fromJson(Files.readString(file(), StandardCharsets.UTF_8), JsonObject.class);
				if (root.has("_names")) for (Map.Entry<String, JsonElement> e : root.remove("_names").getAsJsonObject().entrySet())
					names.put(e.getKey(), e.getValue().getAsString());
				for (Map.Entry<String, JsonElement> e : root.entrySet()) {
					JsonObject o = e.getValue().getAsJsonObject();
					styles.put(e.getKey(), new Style(o.get("font").getAsString(), o.get("icon").getAsString(),
							(int) Long.parseLong(o.get("from").getAsString(), 16), (int) Long.parseLong(o.get("to").getAsString(), 16)));
				}
			}
		} catch (Exception ex) {
			System.err.println("[HuskUI] Failed to read map_styles.json: " + ex);
		}
		iconCache.clear();
	}

	private static void save() {
		try {
			JsonObject root = new JsonObject();
			for (Map.Entry<String, Style> e : styles.entrySet()) {
				JsonObject o = new JsonObject();
				o.addProperty("font", e.getValue().font());
				o.addProperty("icon", e.getValue().icon());
				o.addProperty("from", Integer.toHexString(e.getValue().from()));
				o.addProperty("to", Integer.toHexString(e.getValue().to()));
				root.add(e.getKey(), o);
			}
			JsonObject n = new JsonObject();
			names.forEach(n::addProperty);
			root.add("_names", n);
			Files.createDirectories(file().getParent());
			Files.writeString(file(), GSON.toJson(root), StandardCharsets.UTF_8);
		} catch (Exception ex) {
			System.err.println("[HuskUI] Failed to save map_styles.json: " + ex);
		}
	}

	private static Style styleOf(String map) {
		Style s = styles.get(map);
		if (s != null) return s;
		String n = names.get(map);
		if (n == null && Minimap.knows(map)) n = Minimap.mapName(map);
		return styles.get("name:" + (n == null ? map : norm(n)));
	}

	static String displayName(String map) { return map == null ? null : names.get(map); }

	static String keyFor(String displayName) {
		if (displayName == null) return null;
		String n = displayName.trim();
		for (Map.Entry<String, String> e : names.entrySet()) if (e.getValue().equalsIgnoreCase(n)) return e.getKey();
		return null;
	}

	static void linkName(String map, String displayName) {
		if (map == null || displayName == null || displayName.isBlank()) return;
		String n = displayName.trim();
		boolean dropped = names.entrySet().removeIf(e -> !e.getKey().equals(map) && e.getValue().equalsIgnoreCase(n));
		if (!dropped && n.equals(names.get(map))) return;
		names.put(map, n);
		iconCache.remove(map);
		save();
		System.out.println("[HuskUI] map '" + map + "' is shown as '" + n + "'");
	}

	static void suggestName(String map, String displayName) {
		if (map == null || displayName == null || displayName.isBlank() || names.containsKey(map) || keyFor(displayName) != null) return;
		linkName(map, displayName);
	}

	private static boolean packLoaded() {
		MinecraftClient c = MinecraftClient.getInstance();
		return c.getNetworkHandler() != null && c.getCurrentServerEntry() != null;
	}

	static boolean drawIcon(DrawContext ctx, TextRenderer tr, String map, int x, int y) {
		Style s = styleOf(map);
		if (s == null || !packLoaded()) return false;
		Text t = iconCache.computeIfAbsent(map, k -> {
			JsonObject j = new JsonObject();
			j.addProperty("text", s.icon());
			j.addProperty("font", s.font());
			j.addProperty("color", "white");
			return TextCodecs.CODEC.parse(JsonOps.INSTANCE, j).result().orElse(null);
		});
		if (t == null) return false;
		int w = tr.getWidth(t);
		ctx.drawText(tr, t, x + (16 - w) / 2, y + ICON_DY, 0xFFFFFFFF, false);
		return true;
	}

	static int drawName(DrawContext ctx, TextRenderer tr, String map, String name, int x, int y, int fallback) {
		Style s = styleOf(map);
		if (s == null) { ctx.drawTextWithShadow(tr, name, x, y, fallback); return tr.getWidth(name); }
		int letters = 0;
		for (char ch : name.toCharArray()) if (ch != ' ') letters++;
		int i = 0, cx = x;
		for (char ch : name.toCharArray()) {
			String c = String.valueOf(ch);
			float f = letters <= 1 ? 0 : Math.min(1f, (float) i / (letters - 1));
			ctx.drawTextWithShadow(tr, c, cx, y, lerp(s.from(), s.to(), f));
			cx += tr.getWidth(c);
			if (ch != ' ') i++;
		}
		return cx - x;
	}

	private static int lerp(int a, int b, float f) {
		int r = (int) (((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * f);
		int g = (int) (((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * f);
		int bl = (int) ((a & 255) + ((b & 255) - (a & 255)) * f);
		return 0xFF000000 | (r << 16) | (g << 8) | bl;
	}

	static void tick(MinecraftClient c) {
		Screen s = c.currentScreen;
		if (s == null || s instanceof HandledScreen<?> || c.world == null || !"Raid".equals(s.getTitle().getString())) { lastScanned = null; return; }
		if (s != lastScanned) { lastScanned = s; scanTicks = 0; }
		if (++scanTicks != 3) return;
		try {
			RegistryOps<JsonElement> ops = RegistryOps.of(JsonOps.INSTANCE, c.world.getRegistryManager());
			List<Text> texts = new ArrayList<>();
			collectTexts(s, 0, new IdentityHashMap<>(), texts);
			boolean changed = false;
			for (Text t : texts) {
				JsonElement j = TextCodecs.CODEC.encodeStart(ops, t).result().orElse(null);
				if (j != null) changed |= learn(j);
			}
			if (changed) { save(); iconCache.clear(); System.out.println("[HuskUI] map styles updated from the Raid menu: " + styles.keySet()); }
		} catch (Throwable t) {
			System.err.println("[HuskUI] map style scan failed: " + t);
		}
	}

	private static void collectTexts(Object o, int depth, Map<Object, Boolean> seen, List<Text> out) {
		if (o == null || depth > 8 || seen.put(o, true) != null) return;
		if (o instanceof Text t) { out.add(t); return; }
		if (o instanceof MinecraftClient || o instanceof String || o instanceof Number || o.getClass().isPrimitive()) return;
		String n = o.getClass().getName();
		if (n.startsWith("java.lang") || n.contains("Renderer") || n.contains("Texture")) return;
		if (o instanceof java.util.Optional<?> opt) { opt.ifPresent(v -> collectTexts(v, depth + 1, seen, out)); return; }
		if (o instanceof Iterable<?> it) { int i = 0; for (Object x : it) { if (i++ > 256) break; collectTexts(x, depth + 1, seen, out); } return; }
		if (depth > 0 && o instanceof Screen) return;
		for (Class<?> k = o.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
			if (k == Screen.class) continue;
			for (Field f : k.getDeclaredFields()) {
				if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
				try { f.setAccessible(true); collectTexts(f.get(o), depth + 1, seen, out); } catch (Throwable ignored) {}
			}
		}
	}

	private static boolean learn(JsonElement json) {
		List<String[]> nodes = new ArrayList<>();
		flatten(json, null, null, nodes);
		Map<String, String> byName = new HashMap<>();
		for (String key : Minimap.mapKeys()) byName.put(norm(Minimap.mapName(key)), key);
		for (Map.Entry<String, String> e : names.entrySet()) byName.put(norm(e.getValue()), e.getKey());
		boolean changed = false;
		java.util.Set<String> learned = new java.util.HashSet<>();
		for (int i = 0; i < nodes.size(); i++) {
			String[] n = nodes.get(i);
			if (n[1] == null || !n[1].matches("cc:i\\d+") || n[0].codePoints().noneMatch(cp -> cp > 0xFFFF)) continue;
			StringBuilder name = new StringBuilder();
			Integer first = null, last = null;
			String nameFont = null;
			for (int j = i + 1; j < nodes.size() && j < i + 64; j++) {
				String[] m = nodes.get(j);
				String vis = m[0].replaceAll("[\\uE000-\\uF8FF\\u2066-\\u2069]", "");
				if (vis.codePoints().anyMatch(cp -> cp > 0xFFFF)) break;
				if (vis.isBlank()) continue;
				if (m[2] == null || !m[2].startsWith("#")) { if (name.length() > 0) break; else continue; }
				if (nameFont != null && !java.util.Objects.equals(nameFont, m[1])) break;
				if (name.length() > 0 && vis.length() > 1) break;
				nameFont = m[1];
				int col = 0xFF000000 | Integer.parseInt(m[2].substring(1), 16);
				if (first == null) first = col;
				last = col;
				name.append(vis);
				if (vis.length() > 1) break;
			}
			if (first == null || name.length() == 0) continue;
			String key = byName.get(norm(name.toString()));
			Style st = new Style(n[1], n[0].codePoints().filter(cp -> cp > 0xFFFF)
					.collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString(), first, last);
			String nameKey = "name:" + norm(name.toString());
			if (!learned.add(nameKey)) continue;
			if (!st.equals(styles.get(nameKey))) { styles.put(nameKey, st); changed = true; }
			if (key != null && !st.equals(styles.get(key))) { styles.put(key, st); changed = true; }
		}
		return changed;
	}

	private static String norm(String s) { return s.replaceAll("\\s+", "").toLowerCase(Locale.ROOT); }

	private static void flatten(JsonElement e, String font, String color, List<String[]> out) {
		if (e == null || e.isJsonNull()) return;
		if (e.isJsonPrimitive()) { out.add(new String[] { e.getAsString(), font, color }); return; }
		if (e.isJsonArray()) { for (JsonElement x : (JsonArray) e) flatten(x, font, color, out); return; }
		JsonObject o = e.getAsJsonObject();
		if (o.has("contents")) { flatten(o.get("contents"), font, color, out); return; }
		String f = o.has("font") ? o.get("font").getAsString() : font;
		String c = o.has("color") ? o.get("color").getAsString() : color;
		if (o.has("text") && o.get("text").isJsonPrimitive()) out.add(new String[] { o.get("text").getAsString(), f, c });
		if (o.has("extra")) flatten(o.get("extra"), f, c, out);
	}
}
