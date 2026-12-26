package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ItemTypes {
	record Group(String name, ItemStack icon) {}

	private static final List<Group> groups = new ArrayList<>();
	private static final Map<String, Integer> index = new HashMap<>();
	private static boolean loaded;

	private ItemTypes() {}

	private static void ensureLoaded() {
		if (loaded) return;
		loaded = true;
		try (InputStream in = ItemTypes.class.getResourceAsStream("/assets/huskui/data/item_types.json")) {
			if (in == null) return;
			JsonObject root = new Gson().fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
			for (JsonElement e : root.getAsJsonArray("groups")) {
				if (!e.isJsonObject()) continue;
				JsonObject g = e.getAsJsonObject();
				int i = groups.size();
				groups.add(new Group(g.get("name").getAsString(), icon(g.has("icon") ? g.get("icon").getAsString() : null)));
				for (JsonElement k : g.getAsJsonArray("items")) index.putIfAbsent(k.getAsString(), i);
			}
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to load item_types.json: " + e);
		}
	}

	private static ItemStack icon(String id) {
		Item it = Items.PAPER;
		try {
			Item found = id == null ? Items.AIR : Registries.ITEM.get(Identifier.of(id));
			if (found != Items.AIR) it = found;
		} catch (Throwable ignored) {}
		return new ItemStack(it);
	}

	static List<Group> groups() {
		ensureLoaded();
		return groups;
	}

	static int typeOf(ItemStack st) {
		ensureLoaded();
		String g = ItemGroups.keyOf(st, null);
		String id = g != null ? g : ContainerTracker.huskId(st);
		String key = id != null ? id : ContainerTracker.strip(ContainerTracker.englishName(st));
		Integer i = index.get(key.replaceFirst(" \\[[^\\]]*\\]$", "").replaceFirst(" \\([^)]*\\)$", "").replaceFirst(" II$", ""));
		return i == null ? -1 : i;
	}
}
