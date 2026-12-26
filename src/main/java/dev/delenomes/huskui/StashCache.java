package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.RegistryOps;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.text.Text;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class StashCache {
	enum Kind {
		DOUBLE_CHEST("Double chest", 6, Items.CHEST), BARREL("Barrel", 3, Items.BARREL), LOCKER("Locker", 5, Items.ARMOR_STAND);

		final String label; final int rows; final Item icon;
		Kind(String label, int rows, Item icon) { this.label = label; this.rows = rows; this.icon = icon; }

		static Kind of(Item item) {
			for (Kind k : values()) if (k.icon == item) return k;
			return null;
		}
	}

	static final class Storage {
		String id;
		Kind kind;
		int ordinal;
		int hubSlot = -1;
		String name;
		List<String> info = new ArrayList<>();
		int rows;
		TreeSet<Integer> blocked = new TreeSet<>();
		Map<Integer, JsonElement> items = new LinkedHashMap<>();
		boolean seen;
		long updated;
		transient ItemStack[] decoded;

		ItemStack[] stacks() {
			if (decoded == null) {
				decoded = new ItemStack[rows * 9];
				for (Map.Entry<Integer, JsonElement> e : items.entrySet()) {
					if (e.getKey() < 0 || e.getKey() >= decoded.length) continue;
					decoded[e.getKey()] = decode(e.getValue());
				}
			}
			return decoded;
		}

		int used() { return items.size(); }
		int capacity() { return rows * 9 - blocked.size(); }
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final Pattern SEGMENT = Pattern.compile("\u2068([^\u2066-\u2069]*)\u2069");
	private static final Pattern PLACEHOLDER = Pattern.compile("husk:stash_placeholder\"?\\s*:\\s*\"?([A-Z_]+)");

	private static final Map<String, Storage> storages = new LinkedHashMap<>();
	private static UUID owner;
	private static boolean dirty;
	private static int saveTimer;

	private static int hubSyncId = -1;
	private static String expected;
	private static long expectedAt;
	private static int activeSync = -1;
	private static String activeId, activeName;
	private static final Map<String, Integer> lastHash = new HashMap<>();
	private static int version;

	private StashCache() {}

	static List<String> segments(Text title) {
		List<String> out = new ArrayList<>();
		String s = title.getString();
		Matcher m = SEGMENT.matcher(s);
		while (m.find()) if (!m.group(1).isBlank()) out.add(m.group(1).trim());
		if (out.isEmpty()) out.add(s.replaceAll("[\u2066-\u2069]", "").trim());
		return out;
	}

	static boolean isHub(GenericContainerScreen s) {
		ScreenHandler h = s.getScreenHandler();
		int n = h.slots.size() - 36;
		if (n != 18) return false;
		if ("Stash".equals(segments(s.getTitle()).get(0))) return true;
		return "SEARCH".equals(placeholder(h.getSlot(13).getStack())) && Kind.of(h.getSlot(0).getStack().getItem()) != null;
	}

	static String placeholder(ItemStack st) {
		try {
			NbtComponent d = st.get(DataComponentTypes.CUSTOM_DATA);
			if (d == null) return null;
			Matcher m = PLACEHOLDER.matcher(d.copyNbt().toString());
			return m.find() ? m.group(1) : null;
		} catch (Throwable t) {
			return null;
		}
	}

	static List<Storage> readHub(ScreenHandler h) {
		ensureLoaded();
		List<Storage> list = new ArrayList<>();
		int n = Math.max(0, h.slots.size() - 36);
		Map<Kind, Integer> count = new HashMap<>();
		for (int i = 0; i < n; i++) {
			ItemStack st = h.getSlot(i).getStack();
			Kind k = Kind.of(st.getItem());
			if (k == null) continue;
			int ord = count.merge(k, 1, Integer::sum);
			String id = k.name().toLowerCase() + "_" + ord;
			Storage s = storages.computeIfAbsent(id, x -> blank(id, k, ord));
			if (s.hubSlot != i) { s.hubSlot = i; dirty = true; }
			String name = st.getName().getString();
			if (!name.equals(s.name)) { s.name = name; dirty = true; }
			List<String> info = new ArrayList<>();
			boolean reading = false;
			LoreComponent lore = st.get(DataComponentTypes.LORE);
			if (lore != null) for (Text t : lore.lines()) {
				String line = t.getString().trim();
				if (line.isEmpty() || line.equalsIgnoreCase("Click to open")) continue;
				if (line.startsWith("Reading")) { reading = true; continue; }
				info.add(line);
			}
			if (!reading && !info.equals(s.info)) { s.info = info; dirty = true; }
			list.add(s);
		}
		for (Storage s : storages.values()) if (!list.contains(s) && s.hubSlot != -1) { s.hubSlot = -1; dirty = true; }
		if (!list.isEmpty()) {
			Map<String, Storage> ordered = new LinkedHashMap<>();
			for (Storage s : list) ordered.put(s.id, s);
			for (Storage s : storages.values()) ordered.putIfAbsent(s.id, s);
			storages.clear();
			storages.putAll(ordered);
		}
		return list;
	}

	private static Storage blank(String id, Kind k, int ord) {
		Storage s = new Storage();
		s.id = id;
		s.kind = k;
		s.ordinal = ord;
		s.rows = k.rows;
		s.name = k.label + " " + ord;
		dirty = true;
		return s;
	}

	static List<Storage> all() {
		ensureLoaded();
		return new ArrayList<>(storages.values());
	}

	public static void onClickSlot(int syncId, int slot) {
		try {
			if (syncId != hubSyncId) return;
			MinecraftClient c = MinecraftClient.getInstance();
			if (c.player == null) return;
			ScreenHandler h = c.player.currentScreenHandler;
			if (h == null || h.syncId != syncId || slot < 0 || slot >= h.slots.size() - 36) return;
			for (Storage s : readHub(h)) {
				if (s.hubSlot != slot) continue;
				expected = s.id;
				expectedAt = System.currentTimeMillis();
				return;
			}
		} catch (Throwable ignored) {}
	}

	static void noteHub(int syncId) { hubSyncId = syncId; }

	static int version() { return version; }

	static Storage active(ScreenHandler h) {
		return h != null && h.syncId == activeSync && activeId != null ? storages.get(activeId) : null;
	}

	static boolean isStashScreen(GenericContainerScreen gs) {
		return isHub(gs) || active(gs.getScreenHandler()) != null;
	}

	static void tick(MinecraftClient c) {
		try {
			if (c.player == null) return;
			if (!(c.currentScreen instanceof GenericContainerScreen)) { activeSync = -1; activeId = null; }
			if (c.currentScreen instanceof GenericContainerScreen gs) {
				ScreenHandler h = gs.getScreenHandler();
				if (isHub(gs)) {
					activeSync = -1;
					activeId = null;
					hubSyncId = h.syncId;
					readHub(h);
				} else {
					track(gs, h);
				}
			}
			if (dirty && ++saveTimer >= 100) save();
			if (!(c.currentScreen instanceof GenericContainerScreen) && dirty) save();
		} catch (Throwable t) {
			System.err.println("[HuskUI] stash cache error: " + t);
		}
	}

	private static void track(GenericContainerScreen gs, ScreenHandler h) {
		String title = segments(gs.getTitle()).get(0);
		String id = h.syncId == activeSync && title.equals(activeName) ? activeId : null;
		if (id == null) {
			activeSync = -1;
			activeId = null;
			activeName = null;
			String named = byName(title);
			boolean recent = expected != null && System.currentTimeMillis() - expectedAt < 6000;
			id = recent && (named == null || named.equals(expected)) ? expected : named;
			if (id == null) return;
			Storage cand = storages.get(id);
			if (cand == null || !looksLikeStorage(gs, h, cand.kind)) return;
			expected = null;
			activeSync = h.syncId;
			activeId = id;
			activeName = title;
		}
		Storage s = storages.get(id);
		int n = h.slots.size() - 36;
		if (s == null || n <= 0 || n % 9 != 0 || !looksLikeStorage(gs, h, s.kind)) {
			activeSync = -1;
			activeId = null;
			activeName = null;
			return;
		}
		for (int i = 0; i < n; i++) if ("PENDING".equals(placeholder(h.getSlot(i).getStack()))) return;
		snapshot(s, h, n);
		pickUp(s, h, n);
	}

	private static String pickupId;
	private static int pickupSlot = -1;
	private static ItemStack pickupItem = ItemStack.EMPTY;
	private static long pickupAt;
	private static boolean pickupShift;

	static void requestPickup(String storageId, int slot, ItemStack item, boolean shift) {
		pickupShift = shift;
		pickupId = storageId;
		pickupSlot = slot;
		pickupItem = item.copy();
		pickupAt = System.currentTimeMillis();
	}

	private static void pickUp(Storage s, ScreenHandler h, int n) {
		if (pickupId == null) return;
		if (System.currentTimeMillis() - pickupAt > 8000) { pickupId = null; return; }
		if (!pickupId.equals(s.id)) return;
		String id = pickupId;
		pickupId = null;
		MinecraftClient c = MinecraftClient.getInstance();
		if (c.interactionManager == null || c.player == null || pickupSlot < 0 || pickupSlot >= n) return;
		ItemStack now = h.getSlot(pickupSlot).getStack();
		if (now.isEmpty()) return;
		boolean same = ItemStack.areItemsAndComponentsEqual(now, pickupItem)
				|| now.getItem() == pickupItem.getItem() && now.getName().getString().equals(pickupItem.getName().getString());
		if (!same) return;
		if (pickupShift) {
			c.interactionManager.clickSlot(h.syncId, pickupSlot, 0, net.minecraft.screen.slot.SlotActionType.QUICK_MOVE, c.player);
			return;
		}
		if (!h.getCursorStack().isEmpty()) return;
		c.interactionManager.clickSlot(h.syncId, pickupSlot, 0, net.minecraft.screen.slot.SlotActionType.PICKUP, c.player);
	}

	private static boolean looksLikeStorage(GenericContainerScreen gs, ScreenHandler h, Kind kind) {
		int n = h.slots.size() - 36;
		if (n != kind.rows * 9) return false;
		boolean back = false;
		for (String seg : segments(gs.getTitle())) if (seg.toLowerCase(java.util.Locale.ROOT).startsWith("esc")) back = true;
		if (!back) return false;
		for (int i = 0; i < n; i++) if (lootPlaceholder(h.getSlot(i).getStack())) return false;
		return true;
	}

	private static boolean lootPlaceholder(ItemStack st) {
		try {
			NbtComponent d = st.get(DataComponentTypes.CUSTOM_DATA);
			return d != null && d.copyNbt().toString().contains("loot_placeholder");
		} catch (Throwable t) {
			return false;
		}
	}

	private static String byName(String name) {
		for (Storage s : storages.values()) if (s.name != null && s.name.equals(name)) return s.id;
		return null;
	}

	private static void snapshot(Storage s, ScreenHandler h, int n) {
		MinecraftClient c = MinecraftClient.getInstance();
		if (c.world == null) return;
		int hash = n;
		for (int i = 0; i < n; i++) {
			ItemStack st = h.getSlot(i).getStack();
			hash = hash * 31 + (st.isEmpty() ? 0 : ItemStack.hashCode(st) * 7 + st.getCount());
		}
		Integer old = lastHash.put(s.id, hash);
		if (old != null && old == hash && s.seen) return;

		RegistryOps<JsonElement> ops = RegistryOps.of(JsonOps.INSTANCE, c.world.getRegistryManager());
		Map<Integer, JsonElement> items = new LinkedHashMap<>();
		TreeSet<Integer> blocked = new TreeSet<>();
		for (int i = 0; i < n; i++) {
			ItemStack st = h.getSlot(i).getStack();
			if (st.isEmpty()) continue;
			String ph = placeholder(st);
			if (ph != null) { blocked.add(i); continue; }
			JsonElement j = ItemStack.CODEC.encodeStart(ops, st).result().orElse(null);
			if (j != null) items.put(i, j);
		}
		s.rows = n / 9;
		s.items = items;
		s.blocked = blocked;
		s.seen = true;
		s.updated = System.currentTimeMillis();
		s.decoded = null;
		dirty = true;
		version++;
	}

	private static ItemStack decode(JsonElement j) {
		try {
			MinecraftClient c = MinecraftClient.getInstance();
			if (c.world == null || j == null) return null;
			RegistryOps<JsonElement> ops = RegistryOps.of(JsonOps.INSTANCE, c.world.getRegistryManager());
			ItemStack s = ItemStack.CODEC.parse(ops, j).result().orElse(null);
			return s == null || s.isEmpty() ? null : s;
		} catch (Throwable t) {
			return null;
		}
	}

	static void reset() {
		if (dirty) save();
		activeSync = -1;
		activeId = null;
		lastHash.clear();
		expected = null;
		hubSyncId = -1;
		for (Storage s : storages.values()) s.decoded = null;
	}

	private static void ensureLoaded() {
		MinecraftClient c = MinecraftClient.getInstance();
		UUID who = c.player != null ? c.player.getUuid() : c.getSession() != null ? c.getSession().getUuidOrNull() : null;
		if (who == null || who.equals(owner)) return;
		if (dirty && owner != null) save();
		owner = who;
		storages.clear();
		activeSync = -1;
		activeId = null;
		lastHash.clear();
		dirty = false;
		version++;
		try {
			Path f = file(who);
			if (!Files.exists(f)) return;
			JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
			for (JsonElement e : root.getAsJsonArray("storages")) {
				JsonObject o = e.getAsJsonObject();
				Kind k = Kind.valueOf(o.get("kind").getAsString());
				Storage s = blank(o.get("id").getAsString(), k, o.get("ordinal").getAsInt());
				s.hubSlot = o.has("hubSlot") ? o.get("hubSlot").getAsInt() : -1;
				if (o.has("name")) s.name = o.get("name").getAsString();
				if (o.has("info")) for (JsonElement l : o.getAsJsonArray("info")) s.info.add(l.getAsString());
				if (o.has("rows")) s.rows = o.get("rows").getAsInt();
				if (o.has("blocked")) for (JsonElement b : o.getAsJsonArray("blocked")) s.blocked.add(b.getAsInt());
				s.seen = o.has("seen") && o.get("seen").getAsBoolean();
				s.updated = o.has("updated") ? o.get("updated").getAsLong() : 0;
				if (o.has("items")) for (Map.Entry<String, JsonElement> it : o.getAsJsonObject("items").entrySet())
					s.items.put(Integer.parseInt(it.getKey()), it.getValue());
				if (s.rows != k.rows || o.has("items") && o.get("items").toString().contains("loot_placeholder")) {
					s.items.clear();
					s.blocked.clear();
					s.rows = k.rows;
					s.seen = false;
					dirty = true;
				}
				storages.put(s.id, s);
			}
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not read the stash cache: " + t);
		}
	}

	static void save() {
		saveTimer = 0;
		if (owner == null) { dirty = false; return; }
		try {
			JsonObject root = new JsonObject();
			root.addProperty("version", 1);
			JsonArray arr = new JsonArray();
			for (Storage s : storages.values()) {
				JsonObject o = new JsonObject();
				o.addProperty("id", s.id);
				o.addProperty("kind", s.kind.name());
				o.addProperty("ordinal", s.ordinal);
				o.addProperty("hubSlot", s.hubSlot);
				o.addProperty("name", s.name);
				JsonArray info = new JsonArray();
				for (String l : s.info) info.add(l);
				o.add("info", info);
				o.addProperty("rows", s.rows);
				JsonArray bl = new JsonArray();
				for (int b : s.blocked) bl.add(b);
				o.add("blocked", bl);
				o.addProperty("seen", s.seen);
				o.addProperty("updated", s.updated);
				JsonObject items = new JsonObject();
				for (Map.Entry<Integer, JsonElement> e : s.items.entrySet()) items.add(String.valueOf(e.getKey()), e.getValue());
				o.add("items", items);
				arr.add(o);
			}
			root.add("storages", arr);
			Path f = file(owner);
			Files.createDirectories(f.getParent());
			Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
			Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			dirty = false;
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not save the stash cache: " + t);
		}
	}

	private static Path file(UUID who) {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("stash").resolve(who + ".json");
	}
}
