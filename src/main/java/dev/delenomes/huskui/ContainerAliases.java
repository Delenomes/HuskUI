package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

final class ContainerAliases {
	private static final Map<String, String> map = new HashMap<>();

	private ContainerAliases() {}

	static void load() {
		map.clear();
		try (InputStream in = ContainerAliases.class.getResourceAsStream("/assets/huskui/container_aliases.json")) {
			if (in != null) {
				JsonObject root = new Gson().fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
				if (root != null && root.has("aliases") && root.get("aliases").isJsonObject()) {
					for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("aliases").entrySet()) {
						if (e.getValue().isJsonPrimitive() && !e.getKey().equals(e.getValue().getAsString())) map.put(e.getKey(), e.getValue().getAsString());
					}
				}
			}
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to read the container aliases: " + e);
		}
		System.out.println("[HuskUI] container aliases: " + map.size());
	}

	static boolean isEmpty() { return map.isEmpty(); }

	static String resolve(String name) {
		if (name == null || map.isEmpty()) return name;
		String cur = name;
		for (int i = 0; i < 10; i++) {
			String next = map.get(cur);
			if (next == null || next.equals(cur)) return cur;
			cur = next;
		}
		return cur;
	}
}
