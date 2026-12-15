package dev.delenomes.huskui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.RegistryOps;

import java.util.Map;
import java.util.TreeMap;

final class ModelSig {
	private ModelSig() {}

	static String of(JsonElement stack) {
		try {
			if (stack == null || !stack.isJsonObject()) return null;
			JsonObject o = stack.getAsJsonObject();
			String id = o.has("id") ? o.get("id").getAsString() : "";
			if (o.has("components") && o.get("components").isJsonObject()) {
				JsonObject comps = o.getAsJsonObject("components");
				JsonElement im = comps.get("minecraft:item_model");
				if (im != null && im.isJsonPrimitive()) return "model:" + im.getAsString();
				JsonElement cmd = comps.get("minecraft:custom_model_data");
				if (cmd != null) return "cmd:" + id + ":" + canon(cmd);
			}
			return id.isEmpty() ? null : "item:" + id;
		} catch (Exception e) {
			return null;
		}
	}

	static String of(MinecraftClient client, ItemStack stack) {
		try {
			if (client.world == null || stack == null || stack.isEmpty()) return null;
			RegistryOps<JsonElement> ops = RegistryOps.of(JsonOps.INSTANCE, client.world.getRegistryManager());
			ItemStack one = stack.copy();
			one.setCount(1);
			return of(ItemStack.CODEC.encodeStart(ops, one).result().orElse(null));
		} catch (Exception e) {
			return null;
		}
	}

	static String canon(JsonElement e) {
		if (e == null || e.isJsonNull()) return "null";
		if (e.isJsonPrimitive()) return e.toString();
		StringBuilder sb = new StringBuilder();
		if (e.isJsonArray()) {
			JsonArray a = e.getAsJsonArray();
			sb.append('[');
			for (int i = 0; i < a.size(); i++) {
				if (i > 0) sb.append(',');
				sb.append(canon(a.get(i)));
			}
			return sb.append(']').toString();
		}
		TreeMap<String, JsonElement> sorted = new TreeMap<>();
		for (Map.Entry<String, JsonElement> en : e.getAsJsonObject().entrySet()) sorted.put(en.getKey(), en.getValue());
		sb.append('{');
		boolean first = true;
		for (Map.Entry<String, JsonElement> en : sorted.entrySet()) {
			if (!first) sb.append(',');
			first = false;
			sb.append(new com.google.gson.JsonPrimitive(en.getKey()).toString()).append(':').append(canon(en.getValue()));
		}
		return sb.append('}').toString();
	}
}
