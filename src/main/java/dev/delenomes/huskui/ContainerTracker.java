package dev.delenomes.huskui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryOps;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.text.Text;
import net.minecraft.util.hit.HitResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public final class ContainerTracker {
	private static final Logger LOG = LoggerFactory.getLogger("HuskUI");

	private static final byte EMPTY = 0, PANE = 1, ITEM = 2;
	private static final int RESUME_TICKS = 600;

	private static final class Session {
		final String title;
		final IconCapture.Target target;
		byte[] kinds;
		boolean searched;
		int drops;
		final List<LootStore.Drop> list = new ArrayList<>();
		final RaidSession.Raid raid = RaidSession.current();
		boolean corpse;
		CorpseSkin.Skin skin;
		ItemStack[] shown;
		int[] dropOf;
		List<LootStore.Drop> taken = new ArrayList<>();
		Session(String title, IconCapture.Target target) { this.title = title; this.target = target; }
	}

	private GenericContainerScreenHandler handler;
	private String title;
	private byte[] kinds;
	private boolean opened;
	private boolean ignored;
	private boolean corpseGui;
	private Session cur, pending;
	private int pendingTick, tickCount;
	private HitResult lastHit;

	public void tick(MinecraftClient client) {
		tickCount++;
		if (client.currentScreen == null) lastHit = client.crosshairTarget;
		if (pending != null && tickCount - pendingTick > RESUME_TICKS) {
			finish(pending);
			pending = null;
		}

		if (!LootStore.isLoaded() || !(client.currentScreen instanceof GenericContainerScreen screen)) {
			detach();
			return;
		}
		GenericContainerScreenHandler h = screen.getScreenHandler();
		if (h != handler) {
			detach();
			handler = h;
			String raw = screen.getTitle().getString();
			title = LootStore.cleanTitle(raw);
			PlayerNames.refresh(client);
			corpseGui = HEAD.matcher(raw).find() || PlayerNames.isPlayer(title);
			ignored = !corpseGui && LootStore.isBlacklisted(title);
			LOG.info("[HuskUI] GUI '{}' ({} rows) opened{}", title, h.getRows(), corpseGui ? " - player corpse (history only)" : ignored ? " - blacklisted, ignoring" : "");
		}
		if (!ignored && !corpseGui && LootStore.isBlacklisted(title)) {
			ignored = true;
			cur = null;
			pending = null;
			opened = false;
		}
		if (ignored) return;

		int slots = h.getRows() * 9;
		byte[] now = new byte[slots];
		int panes = 0;
		for (int i = 0; i < slots; i++) {
			ItemStack st = h.getSlot(i).getStack();
			if (st.isEmpty()) now[i] = EMPTY;
			else if (isPane(st)) { now[i] = PANE; panes++; }
			else now[i] = ITEM;
		}

		if (!opened) {
			if (panes == 0) return;
			opened = true;
			IconCapture.Target target = IconCapture.findTarget(client, lastHit);
			if (pending != null && sameTitle(pending.title, title) && sameTarget(pending.target, target)) {
				cur = pending;
				pending = null;
				kinds = cur.kinds != null && cur.kinds.length == slots ? cur.kinds : now;
				LOG.info("[HuskUI] '{}' re-opened by the server: continuing the same session", title);
			} else {
				kinds = now;
				if (pending != null) { finish(pending); pending = null; }
				cur = new Session(title, target);
				cur.shown = new ItemStack[slots];
				cur.dropOf = new int[slots];
				if (corpseGui) { cur.corpse = true; cur.skin = CorpseSkin.find(client, lastHit); }
				else captureIcon(client);
				ContainerWorld.noteOpened(client, lastHit);
				LOG.info("[HuskUI] container '{}' recorded as opened ({} panes)", title, panes);
				return;
			}
		}

		for (int i = 0; i < slots; i++) {
			if (kinds[i] == PANE && now[i] != PANE) {
				if (!cur.searched) {
					cur.searched = true;
					LOG.info("[HuskUI] search started in '{}'", title);
					ContainerWorld.markSearched(title);
				}
				if (now[i] == ITEM) onLoot(client, h.getSlot(i).getStack(), i);
			}
			kinds[i] = now[i];
		}
	}

	private static boolean sameTitle(String a, String b) {
		if (a.equals(b)) return true;
		if (b.endsWith("...") && b.length() > 3 && a.startsWith(b.substring(0, b.length() - 3))) return true;
		return a.endsWith("...") && a.length() > 3 && b.startsWith(a.substring(0, a.length() - 3));
	}

	private static boolean sameTarget(IconCapture.Target a, IconCapture.Target b) {
		return a == null || b == null || a.equals(b);
	}

	public void flush() {
		detach();
		if (pending != null) {
			finish(pending);
			pending = null;
		}
	}

	private void detach() {
		if (cur != null) {
			cur.kinds = kinds;
			if (handler != null) cur.taken = taken(cur, handler);
			if (pending != null) finish(pending);
			pending = cur;
			pendingTick = tickCount;
			cur = null;
		}
		handler = null;
		kinds = null;
		opened = false;
		ignored = false;
	}

	private void finish(Session s) {
		if (!s.searched) return;
		LootStore.recordSearch(s.title, s.list, s.raid, s.corpse, s.skin);
		RaidTrace.looted(s.raid, s.title, s.taken, s.corpse);
		LOG.info("[HuskUI] search in '{}' finished with {} drop(s)", s.title, s.drops);
	}

	private static List<LootStore.Drop> taken(Session s, GenericContainerScreenHandler h) {
		List<LootStore.Drop> out = new ArrayList<>();
		if (s.shown == null) return out;
		int slots = Math.min(s.shown.length, h.getRows() * 9);
		for (int i = 0; i < slots; i++) {
			ItemStack was = s.shown[i];
			if (was == null) continue;
			ItemStack now = h.getSlot(i).getStack();
			int left = !now.isEmpty() && ItemStack.areItemsAndComponentsEqual(now, was) ? Math.min(now.getCount(), was.getCount()) : 0;
			int took = was.getCount() - left;
			if (took <= 0) continue;
			LootStore.Drop d = s.list.get(s.dropOf[i]);
			long value = d.value == ItemGroups.NONE ? ItemGroups.NONE : d.value * took / Math.max(1, was.getCount());
			out.add(new LootStore.Drop(d.key, took, value));
		}
		return out;
	}

	private void onLoot(MinecraftClient client, ItemStack raw, int slot) {
		if (notLoot(raw)) { LOG.info("[HuskUI]   not loot, skipped: {}", raw.getName().getString()); return; }
		String key;
		JsonElement json = null;
		long value = ItemGroups.NONE;
		try {
			ItemStack clean = sanitize(raw);
			json = encode(client, clean);
			key = keyOf(clean, json);
			value = ItemGroups.valueOf(clean, json);
		} catch (Throwable t) {
			LOG.error("[HuskUI] snapshot failed, using plain name", t);
			key = strip(englishName(raw));
		}
		if (json != null) {
			JsonElement snap = ItemGroups.isGroupKey(key) ? ItemGroups.base(json, key) : json;
			if (snap != null) LootStore.addItemSnapshot(key, Registries.ITEM.getId(raw.getItem()).toString(), snap);
		}
		cur.list.add(new LootStore.Drop(key, raw.getCount(), value));
		if (cur.shown != null && slot >= 0 && slot < cur.shown.length) {
			cur.shown[slot] = raw.copy();
			cur.dropOf[slot] = cur.list.size() - 1;
		}
		cur.drops++;
		LOG.info("[HuskUI]   loot: {} x{}{}", key, raw.getCount(), value != ItemGroups.NONE ? " ($" + value + ")" : "");
	}

	static boolean notLoot(ItemStack st) {
		String id = huskId(st);
		if (id != null && (id.startsWith("head/") || id.equals("backpack/filler"))) return true;
		var model = st.get(DataComponentTypes.ITEM_MODEL);
		return model != null && model.getPath().endsWith("stained_glass_pane");
	}

	private void captureIcon(MinecraftClient client) {
		IconCapture.Found f = IconCapture.find(client, lastHit);
		if (f == null) return;
		ItemStack one = f.stack().copy();
		one.setCount(1);
		JsonElement json = encode(client, one);
		if (json != null) LootStore.recordIcon(title, f.source(), json);
	}

	static ItemStack sanitize(ItemStack st) {
		ItemStack c = st.copy();
		c.setCount(1);
		if (!c.isOf(Items.ENCHANTED_BOOK)) c.remove(DataComponentTypes.ENCHANTMENTS);
		LoreComponent lore = c.get(DataComponentTypes.LORE);
		if (lore != null) {
			List<Text> kept = new ArrayList<>();
			for (Text line : lore.lines()) {
				if (!line.getString().toLowerCase(Locale.ROOT).contains("found in raid")) kept.add(line);
			}
			while (!kept.isEmpty() && kept.get(kept.size() - 1).getString().trim().isEmpty()) {
				kept.remove(kept.size() - 1);
			}
			if (kept.isEmpty()) c.remove(DataComponentTypes.LORE);
			else c.set(DataComponentTypes.LORE, new LoreComponent(kept));
		}
		return c;
	}

	static JsonElement encode(MinecraftClient client, ItemStack clean) {
		try {
			if (client.world == null) return null;
			RegistryOps<JsonElement> ops = RegistryOps.of(JsonOps.INSTANCE, client.world.getRegistryManager());
			return ItemStack.CODEC.encodeStart(ops, clean).result().orElse(null);
		} catch (Exception e) {
			return null;
		}
	}

	static String keyOf(ItemStack clean, JsonElement json) {
		String group = ItemGroups.keyOf(clean, json);
		if (group != null) return group;
		String id = huskId(clean);
		String name = id != null ? id : strip(englishName(clean));
		try {
			boolean book = Registries.ITEM.getId(clean.getItem()).getPath().equals("enchanted_book");
			JsonObject comps = json != null && json.isJsonObject() && json.getAsJsonObject().has("components")
					? json.getAsJsonObject().getAsJsonObject("components") : null;
			if (id == null && comps != null && comps.has("minecraft:potion_contents")) {
				JsonElement pc = comps.get("minecraft:potion_contents");
				String potion = pc.isJsonPrimitive() ? pc.getAsString()
						: pc.isJsonObject() && pc.getAsJsonObject().has("potion") ? pc.getAsJsonObject().get("potion").getAsString() : "";
				String path = potion.contains(":") ? potion.substring(potion.indexOf(':') + 1) : potion;
				if (path.startsWith("strong_")) return name + " II";
				if (path.startsWith("long_")) return name + " (Long)";
			}
			if (comps != null && comps.has("minecraft:stored_enchantments")) {
				JsonObject se = comps.getAsJsonObject("minecraft:stored_enchantments");
				if (se.has("levels") && se.get("levels").isJsonObject()) se = se.getAsJsonObject("levels");
				List<String> parts = new ArrayList<>();
				for (Map.Entry<String, JsonElement> e : se.entrySet()) {
					if (!e.getValue().isJsonPrimitive()) continue;
					parts.add(pretty(e.getKey()) + " " + e.getValue().getAsInt());
				}
				Collections.sort(parts);
				if (!parts.isEmpty()) return name + " [" + String.join(", ", parts) + "]";
			}
			if (book) {
				LoreComponent lore = clean.get(DataComponentTypes.LORE);
				if (lore != null && !lore.lines().isEmpty()) {
					List<String> l = new ArrayList<>();
					for (Text t : lore.lines()) { String s = strip(t.getString()); if (!s.isEmpty()) l.add(s); }
					if (!l.isEmpty()) return name + " (" + String.join(" / ", l) + ")";
				}
			}
		} catch (Exception ignored) {}
		return name;
	}

	static String englishName(ItemStack st) {
		Text n = st.getName();
		String en = EnglishNames.of(n);
		return en != null ? en : n.getString();
	}

	private static final java.util.regex.Pattern HUSK_ID = java.util.regex.Pattern.compile("husk:id\"?\\s*:\\s*\"([^\"]+)\"");

	static String huskId(ItemStack st) {
		try {
			net.minecraft.component.type.NbtComponent data = st.get(DataComponentTypes.CUSTOM_DATA);
			if (data == null) return null;
			java.util.regex.Matcher m = HUSK_ID.matcher(data.copyNbt().toString());
			return m.find() ? m.group(1) : null;
		} catch (Throwable t) {
			return null;
		}
	}

	private static String pretty(String id) {
		String p = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
		StringBuilder sb = new StringBuilder();
		for (String w : p.split("_")) {
			if (w.isEmpty()) continue;
			if (sb.length() > 0) sb.append(' ');
			sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
		}
		return sb.toString();
	}

	private static final java.util.regex.Pattern HEAD =
			java.util.regex.Pattern.compile("\\[[^\\]]*player head[^\\]]*\\]", java.util.regex.Pattern.CASE_INSENSITIVE);

	private static boolean isPane(ItemStack st) {
		if (Registries.ITEM.getId(st.getItem()).getPath().endsWith("glass_pane")) return true;
		try {
			net.minecraft.component.type.NbtComponent data = st.get(DataComponentTypes.CUSTOM_DATA);
			if (data == null) return false;
			String text = data.copyNbt().toString();
			return text.contains("husk:loot_placeholder") || text.contains("husk:button");
		} catch (Throwable t) {
			return false;
		}
	}

	static String strip(String s) {
		return s.replaceAll("\u00A7.", "").trim();
	}
}
