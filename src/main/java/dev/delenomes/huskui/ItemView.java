package dev.delenomes.huskui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryOps;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class ItemView {
	private static final Map<String, ItemStack> cache = new HashMap<>();

	private ItemView() {}

	private static final Map<String, String> loreCache = new HashMap<>();

	private static final Map<String, String> nameText = new HashMap<>();

	static void clearCache() { cache.clear(); loreCache.clear(); nameText.clear(); Rarity.clearCache(); }

	static void invalidateLoot(String key) {
		if (key == null) return;
		cache.remove("i:" + key);
		cache.remove("n:" + key);
		cache.remove("p:" + key);
		loreCache.remove(key);
		nameText.remove(key);
		Rarity.forget(key);
	}

	static void invalidateContainer(String name) {
		if (name == null) return;
		cache.remove("c:" + name);
		String kept = ContainerAliases.resolve(name);
		if (kept != null) cache.remove("c:" + kept);
	}

	private static final int FRAME_BUILDS = 8;
	private static final long FRAME_NANOS = 2_000_000L;
	private static int frameBuilds;
	private static long frameNanos;

	static void beginFrame() {
		frameBuilds = 0;
		frameNanos = 0;
	}

	private static boolean canBuild() {
		return frameBuilds < FRAME_BUILDS && frameNanos < FRAME_NANOS;
	}

	private static void spent(long started) {
		frameBuilds++;
		frameNanos += System.nanoTime() - started;
	}

	static ItemStack gridLoot(String key) {
		ItemStack s = cache.get("i:" + key);
		if (s != null) return s;
		if (!canBuild()) return cache.computeIfAbsent("p:" + key, k -> fallback(LootStore.itemId(key), key));
		long t = System.nanoTime();
		s = lootStack(key);
		spent(t);
		return s;
	}

	static ItemStack gridContainer(String name) {
		ItemStack s = cache.get((ContainerSpots.isBoss(name) ? "b:" : "c:") + name);
		if (s != null) return s;
		if (!canBuild()) return CHEST_STANDIN;
		long t = System.nanoTime();
		s = containerStack(name);
		spent(t);
		return s;
	}

	private static final ItemStack CHEST_STANDIN = new ItemStack(Items.CHEST);

	static String searchName(String key) {
		String t = nameText.get(key);
		if (t != null) return t;
		t = jsonName(LootStore.snapshot(key));
		if (t == null) t = key.contains("/") ? displayName(key) : key + localBase(key);
		t = t.replaceAll("\u00a7.", "").trim().toLowerCase(Locale.ROOT);
		nameText.put(key, t);
		return t;
	}

	private static String localBase(String key) {
		try {
			JsonElement snap = LootStore.snapshot(key);
			if (snap == null || !snap.isJsonObject() || !snap.getAsJsonObject().has("id")) return "";
			Identifier id = Identifier.tryParse(snap.getAsJsonObject().get("id").getAsString());
			if (id == null) return "";
			String n = Registries.ITEM.get(id).getName().getString();
			return n.equalsIgnoreCase(key) ? "" : " " + n;
		} catch (Throwable t) {
			return "";
		}
	}

	private static String jsonName(JsonElement stack) {
		JsonObject comps = components(stack);
		if (comps == null) return null;
		JsonElement name = comps.has("minecraft:custom_name") ? comps.get("minecraft:custom_name") : comps.get("minecraft:item_name");
		if (name == null) return null;
		StringBuilder sb = new StringBuilder();
		if (!plainText(name, sb)) return null;
		String s = sb.toString().trim();
		return s.isEmpty() ? null : s;
	}

	private static String jsonLore(JsonElement stack) {
		if (stack == null || stack.isJsonNull()) return "";
		JsonObject comps = components(stack);
		if (comps == null || !comps.has("minecraft:lore")) return "";
		JsonElement lore = comps.get("minecraft:lore");
		if (!lore.isJsonArray()) return null;
		StringBuilder sb = new StringBuilder();
		for (JsonElement line : lore.getAsJsonArray()) {
			if (!plainText(line, sb)) return null;
			sb.append(' ');
		}
		return sb.toString().replaceAll("\u00a7.", "").toLowerCase(Locale.ROOT);
	}

	private static JsonObject components(JsonElement stack) {
		if (stack == null || !stack.isJsonObject()) return null;
		JsonElement c = stack.getAsJsonObject().get("components");
		return c != null && c.isJsonObject() ? c.getAsJsonObject() : null;
	}

	private static boolean plainText(JsonElement e, StringBuilder sb) {
		if (e == null || e.isJsonNull()) return true;
		if (e.isJsonPrimitive()) { sb.append(e.getAsString()); return true; }
		if (e.isJsonArray()) {
			for (JsonElement x : e.getAsJsonArray()) if (!plainText(x, sb)) return false;
			return true;
		}
		if (!e.isJsonObject()) return true;
		JsonObject o = e.getAsJsonObject();
		if (o.has("translate") || o.has("keybind") || o.has("score") || o.has("selector") || o.has("nbt")) return false;
		if (o.has("text")) {
			JsonElement t = o.get("text");
			if (!t.isJsonPrimitive()) return false;
			sb.append(t.getAsString());
		}
		return !o.has("extra") || plainText(o.get("extra"), sb);
	}

	static String loreText(String key) {
		String fast = loreCache.get(key);
		if (fast != null) return fast;
		fast = jsonLore(LootStore.snapshot(key));
		if (fast != null) {
			loreCache.put(key, fast);
			return fast;
		}
		return loreCache.computeIfAbsent(key, k -> {
			try {
				net.minecraft.component.type.LoreComponent lore = lootStack(k).get(DataComponentTypes.LORE);
				if (lore == null) return "";
				StringBuilder sb = new StringBuilder();
				for (Text line : lore.lines()) sb.append(line.getString().replaceAll("\u00a7.", "")).append(' ');
				return sb.toString().toLowerCase(Locale.ROOT);
			} catch (Throwable t) {
				return "";
			}
		});
	}

	static String displayName(String key) {
		if (key == null) return "";
		ItemStack cached = cache.get("n:" + key);
		if (cached != null) return cached.getName().getString();
		if (!key.contains("/")) return localName(key);
		int cut = key.indexOf(" [");
		if (cut < 0) cut = key.indexOf(" (");
		String suffix = cut < 0 ? "" : key.substring(cut);
		String n = lootStack(key).getName().getString().replaceAll("\u00a7.", "").trim();
		ItemStack holder = new ItemStack(Items.PAPER);
		holder.set(DataComponentTypes.CUSTOM_NAME, Text.literal(n.isEmpty() ? key : n + suffix));
		cache.put("n:" + key, holder);
		return holder.getName().getString();
	}

	private static String localName(String key) {
		if (LootStore.snapshot(key) == null) return key;
		ItemStack st = lootStack(key);
		String local = st.getName().getString().replaceAll("\u00a7.", "").trim();
		String base = ContainerTracker.englishName(st).replaceAll("\u00a7.", "").trim();
		String n = local.isEmpty() ? key : local + (key.startsWith(base) ? key.substring(base.length()) : "");
		ItemStack holder = new ItemStack(Items.PAPER);
		holder.set(DataComponentTypes.CUSTOM_NAME, Text.literal(n));
		cache.put("n:" + key, holder);
		return n;
	}

	static ItemStack lootStack(String key) {
		return cache.computeIfAbsent("i:" + key, k -> {
			ItemStack s = decode(LootStore.snapshot(key));
			if (s != null && !s.isOf(Items.ENCHANTED_BOOK)) s.remove(DataComponentTypes.ENCHANTMENTS);
			return s != null ? s : fallback(LootStore.itemId(key), key);
		});
	}

	static ItemStack corpseHead(String name, String textures) {
		return cache.computeIfAbsent("h:" + name + "|" + textures, k -> {
			ItemStack s = decode(CorpseSkin.headJson(name, textures));
			return s != null ? s : new ItemStack(Items.PLAYER_HEAD);
		});
	}

	static ItemStack containerStack(String name) {
		if (ContainerSpots.isBoss(name)) return cache.computeIfAbsent("b:" + name, k -> {
			ItemStack s = new ItemStack(Items.PAPER);
			s.set(DataComponentTypes.ITEM_MODEL, Identifier.of("huskui", "boss"));
			s.set(DataComponentTypes.CUSTOM_NAME, Text.literal(name));
			return s;
		});
		return cache.computeIfAbsent("c:" + name, k -> {
			ItemStack s = decode(ContainerModels.confirmedStack(name));
			if (s == null) s = fromSignature(ContainerModels.confirmedModel(name), name);
			if (s == null) {
				JsonElement ic = LootStore.iconStack(name);
				String owner = ContainerModels.owner(ModelSig.of(ic));
				if (owner == null || owner.equals(name)) s = decode(ic);
			}
			if (s == null) s = fromSignature(ContainerModels.signature(name), name);
			return s != null ? s : fallback("minecraft:chest", name);
		});
	}

	private static ItemStack fromSignature(String sig, String name) {
		try {
			if (sig == null) return null;
			if (sig.startsWith("model:")) {
				Identifier id = Identifier.tryParse(sig.substring(6));
				if (id == null) return null;
				ItemStack s = new ItemStack(Items.PAPER);
				s.set(DataComponentTypes.ITEM_MODEL, id);
				s.set(DataComponentTypes.CUSTOM_NAME, Text.literal(name));
				return s;
			}
			if (sig.startsWith("item:")) {
				Identifier id = Identifier.tryParse(sig.substring(5));
				if (id == null) return null;
				ItemStack s = new ItemStack(Registries.ITEM.get(id));
				if (s.isEmpty()) return null;
				s.set(DataComponentTypes.CUSTOM_NAME, Text.literal(name));
				return s;
			}
		} catch (Exception ignored) {}
		return null;
	}

	private static ItemStack decode(JsonElement json) {
		try {
			MinecraftClient mc = MinecraftClient.getInstance();
			if (json == null || mc.world == null) return null;
			RegistryOps<JsonElement> ops = RegistryOps.of(JsonOps.INSTANCE, mc.world.getRegistryManager());
			ItemStack s = ItemStack.CODEC.parse(ops, json).result().orElse(null);
			return s == null || s.isEmpty() ? null : s;
		} catch (Exception e) {
			return null;
		}
	}

	private static ItemStack fallback(String itemId, String name) {
		Identifier id = itemId == null ? null : Identifier.tryParse(itemId);
		net.minecraft.item.Item named = id == null ? EnglishNames.item(name) : null;
		ItemStack s = new ItemStack(id != null ? Registries.ITEM.get(id) : named != null ? named : Items.PAPER);
		if (s.isEmpty()) s = new ItemStack(Items.PAPER);
		s.set(DataComponentTypes.CUSTOM_NAME, Text.literal(name));
		return s;
	}

	static List<Text> tooltipOf(ItemStack stack) {
		try {
			return new ArrayList<>(Screen.getTooltipFromItem(MinecraftClient.getInstance(), stack));
		} catch (Throwable t) {
			List<Text> l = new ArrayList<>();
			l.add(stack.getName());
			return l;
		}
	}

	static Text gray(String s) { return Text.literal(s).formatted(Formatting.GRAY); }

	static Text newItem() { return Text.literal("New item").formatted(Formatting.GREEN); }

	static Text chanceLine(String container, String itemKey) {
		Double ch = LootStore.chance(container, itemKey);
		if (ch == null) return newItem();
		if (LootStore.isCalculating(container, itemKey)) {
			return Text.literal("Still calculating").formatted(Formatting.AQUA);
		}
		Integer w = LootStore.weight(container, itemKey);
		return switch (Tracking.rateDisplay()) {
			case "percent" -> Text.literal("Chance per loot slot: ").formatted(Formatting.GRAY)
					.append(Text.literal(pct(ch)).formatted(Formatting.YELLOW));
			case "weight" -> Text.literal("Drop weight: ").formatted(Formatting.GRAY)
					.append(Text.literal(String.valueOf(w)).formatted(Formatting.YELLOW));
			default -> Text.literal("Drop weight: ").formatted(Formatting.GRAY)
					.append(Text.literal(String.valueOf(w)).formatted(Formatting.YELLOW))
					.append(Text.literal(" (" + pct(ch) + " per loot slot)").formatted(Formatting.GRAY));
		};
	}

	static String rateChip(String container, String itemKey) {
		Double ch = LootStore.chance(container, itemKey);
		if (ch == null) return "New";
		if (LootStore.isCalculating(container, itemKey)) return "...";
		Integer w = LootStore.weight(container, itemKey);
		return switch (Tracking.rateDisplay()) {
			case "percent" -> pct(ch);
			case "weight" -> String.valueOf(w);
			default -> w + " \u00b7 " + pct(ch);
		};
	}

	static String pct(double fraction) {
		double p = fraction * 100.0;
		if (p >= 10) return String.format(Locale.ROOT, "%.1f%%", p);
		if (p >= 1) return String.format(Locale.ROOT, "%.2f%%", p);
		return String.format(Locale.ROOT, "%.3f%%", p);
	}

	static void drawTooltip(MinecraftClient client, DrawContext ctx, List<Text> lines, int mx, int my) {
		if (lines.isEmpty()) return;
		TextRenderer tr = client.textRenderer;
		int w = 0;
		for (Text t : lines) w = Math.max(w, tr.getWidth(t));
		int h = lines.size() * 10 - 2;
		int sw = client.getWindow().getScaledWidth(), sh = client.getWindow().getScaledHeight();
		int x = mx + 12, y = my - 12;
		if (x + w + 6 > sw) x = Math.max(4, mx - w - 18);
		if (y + h + 6 > sh) y = sh - h - 6;
		if (y < 6) y = 6;
		int body = 0xF0100010, border = 0xF0280A63;
		ctx.fill(x - 3, y - 3, x + w + 3, y + h + 3, body);
		ctx.fill(x - 3, y - 3, x + w + 3, y - 2, border);
		ctx.fill(x - 3, y + h + 2, x + w + 3, y + h + 3, border);
		ctx.fill(x - 3, y - 3, x - 2, y + h + 3, border);
		ctx.fill(x + w + 2, y - 3, x + w + 3, y + h + 3, border);
		for (int i = 0; i < lines.size(); i++) {
			ctx.drawTextWithShadow(tr, lines.get(i), x, y + i * 10, 0xFFFFFFFF);
		}
	}
}
