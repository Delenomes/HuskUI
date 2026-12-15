package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

final class DebugCapture {
	private static final int KEEP = 5;
	private static final int MAX_EVENTS = 4000;
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	private static final class Sess {
		final JsonObject head = new JsonObject();
		final JsonArray events = new JsonArray();
		final JsonObject stacks = new JsonObject();
		final Map<String, String> ids = new HashMap<>();
		long startMs, lastMs;
		String name = "";
		int dropped;
	}

	private static final Deque<Sess> done = new ArrayDeque<>();
	private static final Deque<String> screens = new ArrayDeque<>();
	private static Sess cur;
	private static ScreenHandler handler;
	private static ItemStack[] last;
	private static int tracked;
	private static HitResult lastHit;
	private static String lastScreenKey = "";

	private DebugCapture() {}

	static void tick(MinecraftClient client) {
		try {
			run(client);
		} catch (Throwable t) {
			System.err.println("[HuskUI] debug capture error: " + t);
		}
	}

	private static void run(MinecraftClient client) {
		Screen sc = client.currentScreen;
		if (sc == null) lastHit = client.crosshairTarget;

		String key = sc == null ? "" : sc.getClass().getName() + " | " + sc.getTitle().getString();
		if (!key.equals(lastScreenKey)) {
			lastScreenKey = key;
			if (!key.isEmpty()) {
				screens.addLast(LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "  " + key);
				while (screens.size() > 20) screens.removeFirst();
			}
		}

		long nowAbs = System.currentTimeMillis();
		if (!(sc instanceof HandledScreen<?> hs) || sc instanceof InventoryScreen || sc instanceof CreativeInventoryScreen) {
			if (cur != null && nowAbs - cur.lastMs > 5000) finish();
			return;
		}
		ScreenHandler h = hs.getScreenHandler();
		if (h != handler) {
			String name = LootStore.cleanTitle(hs.getTitle().getString());
			int total = h.slots.size();
			int t = total > 36 ? total - 36 : total;
			if (cur != null && name.equals(cur.name) && t == tracked && nowAbs - cur.lastMs <= 5000) {
				JsonObject e = new JsonObject();
				e.addProperty("ms", nowAbs - cur.startMs);
				e.addProperty("reopen", hs.getTitle().getString());
				e.addProperty("syncId", h.syncId);
				if (cur.events.size() < MAX_EVENTS) cur.events.add(e);
				handler = h;
			} else {
				finish();
				begin(client, hs, h);
			}
		}
		cur.lastMs = nowAbs;
		long now = nowAbs - cur.startMs;
		for (int i = 0; i < tracked; i++) {
			ItemStack s = h.slots.get(i).getStack();
			if (ItemStack.areEqual(last[i], s)) continue;
			event(client, now, i, last[i], s);
			last[i] = s.copy();
		}
	}

	private static void begin(MinecraftClient client, HandledScreen<?> hs, ScreenHandler h) {
		handler = h;
		cur = new Sess();
		cur.startMs = System.currentTimeMillis();
		cur.lastMs = cur.startMs;
		cur.name = LootStore.cleanTitle(hs.getTitle().getString());
		int total = h.slots.size();
		tracked = total > 36 ? total - 36 : total;
		last = new ItemStack[tracked];
		for (int i = 0; i < tracked; i++) last[i] = ItemStack.EMPTY;

		JsonObject head = cur.head;
		head.addProperty("openedAt", LocalDateTime.now().toString());
		head.addProperty("screenClass", hs.getClass().getName());
		head.addProperty("handlerClass", h.getClass().getName());
		head.addProperty("syncId", h.syncId);
		head.addProperty("title", hs.getTitle().getString());
		head.addProperty("containerName", cur.name);
		head.addProperty("totalSlots", total);
		head.addProperty("trackedSlots", tracked);
		head.add("lookedAt", describeHit(client, lastHit));
	}

	private static void finish() {
		if (cur == null) return;
		cur.head.addProperty("durationMs", cur.lastMs - cur.startMs);
		done.addLast(cur);
		while (done.size() > KEEP) done.removeFirst();
		cur = null;
		handler = null;
		last = null;
		tracked = 0;
	}

	private static void event(MinecraftClient client, long ms, int slot, ItemStack from, ItemStack to) {
		if (cur.events.size() >= MAX_EVENTS) { cur.dropped++; return; }
		JsonObject e = new JsonObject();
		e.addProperty("ms", ms);
		e.addProperty("slot", slot);
		e.add("from", summary(client, from));
		e.add("to", summary(client, to));
		cur.events.add(e);
	}

	private static JsonElement summary(MinecraftClient client, ItemStack s) {
		if (s == null || s.isEmpty()) return com.google.gson.JsonNull.INSTANCE;
		JsonObject o = new JsonObject();
		o.addProperty("item", Registries.ITEM.getId(s.getItem()).toString());
		o.addProperty("count", s.getCount());
		o.addProperty("name", s.getName().getString());
		String sig = ModelSig.of(client, s);
		if (sig != null) o.addProperty("sig", sig);
		JsonElement full = ContainerTracker.encode(client, s);
		if (full != null) {
			String text = full.toString();
			String id = cur.ids.get(text);
			if (id == null) {
				id = "s" + cur.ids.size();
				cur.ids.put(text, id);
				cur.stacks.add(id, full);
			}
			o.addProperty("stack", id);
		}
		return o;
	}

	private static JsonObject describeHit(MinecraftClient client, HitResult h) {
		JsonObject o = new JsonObject();
		try {
			if (h == null) { o.addProperty("type", "none"); return o; }
			o.addProperty("type", h.getType().name());
			if (h instanceof BlockHitResult b && client.world != null) {
				o.addProperty("pos", b.getBlockPos().toShortString());
				o.addProperty("block", Registries.BLOCK.getId(client.world.getBlockState(b.getBlockPos()).getBlock()).toString());
			} else if (h instanceof EntityHitResult eh) {
				Entity e = eh.getEntity();
				o.addProperty("entityType", Registries.ENTITY_TYPE.getId(e.getType()).toString());
				o.addProperty("uuid", e.getUuidAsString());
				o.addProperty("pos", String.format("%.2f %.2f %.2f", e.getX(), e.getY(), e.getZ()));
				if (e instanceof DisplayEntity.ItemDisplayEntity d) {
					ItemStack st = IconCapture.stackOf(d);
					if (st != null) {
						o.addProperty("displayedItem", Registries.ITEM.getId(st.getItem()).toString());
						String sig = ModelSig.of(client, st);
						if (sig != null) o.addProperty("sig", sig);
						JsonElement full = ContainerTracker.encode(client, st);
						if (full != null) o.add("displayedStack", full);
					}
				}
			}
			IconCapture.Target t = IconCapture.findTarget(client, h);
			if (t != null) {
				JsonObject tj = new JsonObject();
				if (t.entity() != null) tj.addProperty("entity", t.entity().toString());
				if (t.block() != null) tj.addProperty("block", t.block().toShortString());
				o.add("target", tj);
			}
		} catch (Throwable t) {
			o.addProperty("error", String.valueOf(t));
		}
		return o;
	}

	static Path save(MinecraftClient client) {
		try {
			JsonObject root = new JsonObject();
			root.addProperty("modVersion", FabricLoader.getInstance().getModContainer("huskui")
					.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?"));
			root.addProperty("minecraft", FabricLoader.getInstance().getModContainer("minecraft")
					.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?"));
			root.addProperty("savedAt", LocalDateTime.now().toString());
			JsonArray recent = new JsonArray();
			for (String s : screens) recent.add(s);
			root.add("recentScreens", recent);
			JsonArray list = new JsonArray();
			for (Sess s : done) list.add(export(s));
			if (cur != null) {
				JsonObject o = export(cur);
				o.addProperty("stillRecording", true);
				list.add(o);
			}
			root.add("containerScreens", list);

			Path dir = FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("debug");
			Files.createDirectories(dir);
			Path f = dir.resolve("capture-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".json");
			Files.writeString(f, GSON.toJson(root), StandardCharsets.UTF_8);
			return f;
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not save debug capture: " + t);
			return null;
		}
	}

	private static JsonObject export(Sess s) {
		JsonObject o = new JsonObject();
		o.add("info", s.head.deepCopy());
		if (s.dropped > 0) o.addProperty("eventsDropped", s.dropped);
		o.add("events", s.events);
		o.add("stacks", s.stacks);
		return o;
	}
}
