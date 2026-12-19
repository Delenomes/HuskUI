package dev.delenomes.huskui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.resource.Resource;
import net.minecraft.resource.ResourceManager;
import net.minecraft.text.StringVisitable;
import net.minecraft.text.Text;
import net.minecraft.text.TranslatableTextContent;
import net.minecraft.util.Identifier;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class EnglishNames {
	private static final Pattern ARG = Pattern.compile("%(?:(\\d+)\\$)?([A-Za-z%])");
	private static Map<String, String> table;
	private static boolean failed;
	private static Map<String, Item> byName, byId;

	private EnglishNames() {}

	static String of(Text text) {
		Map<String, String> t = table();
		if (t == null || text == null) return null;
		StringBuilder sb = new StringBuilder();
		append(text, t, sb, 0);
		return sb.toString();
	}

	static Item item(String name) {
		if (name == null) return null;
		if (byName == null) {
			Map<String, Item> en = new HashMap<>(), ids = new HashMap<>();
			for (Item it : Registries.ITEM) {
				Identifier id = Registries.ITEM.getId(it);
				if (!"minecraft".equals(id.getNamespace()) || id.getPath().equals("air")) continue;
				String n = of(new net.minecraft.item.ItemStack(it).getName());
				if (n != null && !n.isBlank()) en.putIfAbsent(n.toLowerCase(Locale.ROOT), it);
				StringBuilder sb = new StringBuilder();
				for (String w : id.getPath().split("_")) {
					if (w.isEmpty()) continue;
					if (!sb.isEmpty()) sb.append(' ');
					sb.append(w);
				}
				ids.putIfAbsent(sb.toString(), it);
			}
			byName = en;
			byId = ids;
		}
		String k = name.trim().toLowerCase(Locale.ROOT);
		Item it = byName.get(k);
		return it != null ? it : byId.get(k);
	}

	private static void append(Text text, Map<String, String> t, StringBuilder sb, int depth) {
		if (depth > 16) return;
		if (text.getContent() instanceof TranslatableTextContent tc) {
			String pattern = t.get(tc.getKey());
			if (pattern == null) pattern = tc.getFallback() != null ? tc.getFallback() : tc.getKey();
			format(pattern, tc.getArgs(), t, sb, depth);
		} else {
			text.getContent().visit((StringVisitable.Visitor<Object>) s -> { sb.append(s); return Optional.empty(); });
		}
		for (Text sib : text.getSiblings()) append(sib, t, sb, depth + 1);
	}

	private static void format(String pattern, Object[] args, Map<String, String> t, StringBuilder sb, int depth) {
		Matcher m = ARG.matcher(pattern);
		int last = 0, next = 0;
		while (m.find()) {
			sb.append(pattern, last, m.start());
			last = m.end();
			if (m.group(2).equals("%")) { sb.append('%'); continue; }
			int i = m.group(1) != null ? Integer.parseInt(m.group(1)) - 1 : next++;
			if (args == null || i < 0 || i >= args.length) continue;
			Object a = args[i];
			if (a instanceof Text at) append(at, t, sb, depth + 1);
			else sb.append(a);
		}
		sb.append(pattern, last, pattern.length());
	}

	private static Map<String, String> table() {
		if (table != null || failed) return table;
		try {
			Map<String, String> t = new HashMap<>();
			ResourceManager rm = MinecraftClient.getInstance().getResourceManager();
			for (String ns : rm.getAllNamespaces()) {
				for (Resource r : rm.getAllResources(Identifier.of(ns, "lang/en_us.json"))) {
					try (InputStream in = r.getInputStream()) {
						JsonObject o = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
						for (Map.Entry<String, JsonElement> e : o.entrySet())
							if (e.getValue().isJsonPrimitive()) t.put(e.getKey(), e.getValue().getAsString());
					} catch (Throwable ignored) {}
				}
			}
			if (t.isEmpty()) { failed = true; return null; }
			table = t;
			System.out.println("[HuskUI] item keys use en_us names (" + t.size() + " translations)");
		} catch (Throwable e) {
			failed = true;
			System.err.println("[HuskUI] en_us names unavailable, item keys follow the game language: " + e);
		}
		return table;
	}
}
