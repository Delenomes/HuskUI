package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.packet.BundlePacket;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.OverlayMessageS2CPacket;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.decoration.InteractionEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DoorTracker {
	record Door(double x, double y, double z) {}

	private static final Pattern LOCKED = Pattern.compile("^Locked\\. Needs (.+?)\\.?$");
	private static final Pattern UNLOCKED = Pattern.compile("^Unlocked with (.+?)\\.?$");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final double OPEN_CHECK = 10;

	private static final Map<String, Map<String, Door>> learned = new HashMap<>();
	private static final Map<String, Map<String, Door>> shared = new HashMap<>();
	private static boolean loaded;

	private static Object lastWorld;
	private static final Set<String> opened = new HashSet<>();
	private static Set<String> keysHeld = new HashSet<>();
	private static InteractionEntity lookedDoor;
	private static long lookedAt;
	private static int tick;

	private static final Map<String, String> keyNames = new HashMap<>();
	private record Pending(Door door, boolean unlocked) {}
	private static final Map<String, Map<String, Pending>> pending = new HashMap<>();

	private DoorTracker() {}

	static void register() {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			try {
				onMessage(message.getString().trim());
			} catch (Throwable t) {
				System.err.println("[HuskUI] door tracker error: " + t);
			}
		});
	}

	public static void incoming(Packet<?> packet) {
		if (packet == null) return;
		try {
			if (packet instanceof BundlePacket<?> b) {
				for (Packet<?> p : b.getPackets()) incoming(p);
				return;
			}
			if (!(packet instanceof OverlayMessageS2CPacket m) || m.text() == null) return;
			String s = m.text().getString().trim();
			if (!s.startsWith("Locked") && !s.startsWith("Unlocked")) return;
			MinecraftClient.getInstance().execute(() -> {
				try {
					onMessage(s);
				} catch (Throwable t) {
					System.err.println("[HuskUI] door tracker error: " + t);
				}
			});
		} catch (Throwable ignored) {
		}
	}

	static void tick(MinecraftClient c) {
		if (c.world != lastWorld) {
			lastWorld = c.world;
			opened.clear();
			lookedDoor = null;
		}
		if (c.world == null || c.player == null || RaidSession.map() == null) return;
		HitResult hr = c.crosshairTarget;
		if (hr instanceof EntityHitResult eh && eh.getEntity() instanceof InteractionEntity ie && isDoorHitbox(ie)) {
			lookedDoor = ie;
			lookedAt = System.currentTimeMillis();
		}
		if (++tick % 20 == 0) {
			keysHeld = scanKeys(c);
			checkOpened(c);
			resolvePending();
		}
	}

	private static boolean isDoorHitbox(InteractionEntity ie) {
		return ie.getBoundingBox().getLengthY() >= 2.5;
	}

	private static Set<String> scanKeys(MinecraftClient c) {
		Set<String> out = new HashSet<>();
		var inv = c.player.getInventory();
		for (int i = 0; i < inv.size(); i++) {
			ItemStack st = inv.getStack(i);
			if (st.isEmpty()) continue;
			String id = ContainerTracker.huskId(st);
			if (id != null && id.startsWith("key/")) {
				out.add(id);
				keyNames.put(norm(st.getName().getString()), id);
			}
		}
		return out;
	}

	private static void onMessage(String text) {
		Matcher lm = LOCKED.matcher(text), um = UNLOCKED.matcher(text);
		boolean unlocked = um.matches();
		if (!unlocked && !lm.matches()) return;
		String keyName = unlocked ? um.group(1) : lm.group(1);
		MinecraftClient c = MinecraftClient.getInstance();
		String map = RaidSession.map();
		if (map == null || c.world == null) return;
		InteractionEntity hit = lookedDoor;
		if (hit == null || System.currentTimeMillis() - lookedAt > 1500) return;
		Door d = anchor(c.world, hit);
		String key = keyId(keyName);
		if (unlocked) RaidTrace.door(key, keyName, d.x(), d.z());
		if (key == null) {
			pending.computeIfAbsent(map, k -> new HashMap<>()).put(norm(keyName), new Pending(d, unlocked));
			System.out.println("[HuskUI] door: key '" + keyName + "' not known yet, kept aside at " + fmt(d));
			return;
		}
		if (unlocked) opened.add(key);
		record(map, key, d, unlocked);
	}

	private static void record(String map, String key, Door d, boolean unlocked) {
		Map<String, Door> m = learned.computeIfAbsent(map, k -> new LinkedHashMap<>());
		Door before = m.get(key);
		if (before == null || dist2(before, d) > 0.25) {
			load();
			m.put(key, d);
			save();
			System.out.println("[HuskUI] door for " + key + " on " + map + " at " + fmt(d) + (unlocked ? " (unlocked)" : " (locked)"));
		}
		SpotLogger.noteDoor(key, d.x(), d.y(), d.z(), unlocked);
	}

	private static void resolvePending() {
		if (pending.isEmpty()) return;
		for (var me : pending.entrySet()) {
			var it = me.getValue().entrySet().iterator();
			while (it.hasNext()) {
				var e = it.next();
				String key = keyId(e.getKey());
				if (key == null) continue;
				it.remove();
				record(me.getKey(), key, e.getValue().door(), e.getValue().unlocked());
			}
		}
		pending.values().removeIf(Map::isEmpty);
	}

	private static String norm(String name) {
		return name.replaceAll("\u00a7.", "").trim().toLowerCase(Locale.ROOT);
	}

	private static String keyId(String name) {
		String n = norm(name);
		String known = keyNames.get(n);
		if (known != null) return known;
		for (String k : LootStore.allItemKeys()) {
			if (k.startsWith("key/") && n.equals(ItemView.searchName(k))) {
				keyNames.put(n, k);
				return k;
			}
		}
		for (String k : HuskItems.keys()) {
			if (!k.startsWith("key/")) continue;
			String itemName = HuskItems.str(k, "name");
			if (itemName != null && norm(itemName).equals(n)) return k;
		}
		return null;
	}

	private static Door anchor(ClientWorld w, InteractionEntity hit) {
		ArmorStandEntity best = null;
		double bd = 9.0;
		double sx = 0, sy = 0, sz = 0;
		int n = 0;
		for (Entity e : w.getEntities()) {
			double d2 = e.squaredDistanceTo(hit);
			if (e instanceof ArmorStandEntity as && as.isInvisible() && d2 < bd) { bd = d2; best = as; }
			if (e instanceof InteractionEntity ie && isDoorHitbox(ie) && d2 <= 2.5 * 2.5) {
				sx += ie.getX(); sy += ie.getY(); sz += ie.getZ(); n++;
			}
		}
		if (best != null) return new Door(r2(best.getX()), r2(best.getY()), r2(best.getZ()));
		return new Door(r2(sx / n), r2(sy / n), r2(sz / n));
	}

	private static void checkOpened(MinecraftClient c) {
		String map = RaidSession.map();
		Map<String, Door> doors = doorsOn(map);
		if (doors.isEmpty()) return;
		for (Map.Entry<String, Door> e : doors.entrySet()) {
			if (opened.contains(e.getKey())) continue;
			Door d = e.getValue();
			if (c.player.squaredDistanceTo(d.x(), d.y(), d.z()) > OPEN_CHECK * OPEN_CHECK) continue;
			boolean root = false, hitbox = false;
			for (Entity en : c.world.getEntities()) {
				double d2 = en.squaredDistanceTo(d.x(), d.y(), d.z());
				if (d2 > 9) continue;
				if (en instanceof ArmorStandEntity as && as.isInvisible() && d2 < 1) root = true;
				if (en instanceof InteractionEntity ie && isDoorHitbox(ie)) hitbox = true;
			}
			if (root && !hitbox) opened.add(e.getKey());
		}
	}

	static Map<String, Door> markers(String map) {
		Map<String, Door> out = new LinkedHashMap<>();
		if (map == null || !Tracking.minimapDoors()) return out;
		Map<String, Door> doors = doorsOn(map);
		for (String k : keysHeld) {
			Door d = doors.get(k);
			if (d != null && !opened.contains(k)) out.put(k, d);
		}
		return out;
	}

	static Map<String, Door> doorsOn(String map) {
		load();
		Map<String, Door> out = new LinkedHashMap<>();
		if (map == null) return out;
		out.putAll(shared.getOrDefault(map, Map.of()));
		for (var e : learned.getOrDefault(map, Map.of()).entrySet()) out.putIfAbsent(e.getKey(), e.getValue());
		return out;
	}

	static void setShared(Map<String, Map<String, Door>> doors) {
		shared.clear();
		shared.putAll(doors);
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("doors.json");
	}

	private static void load() {
		if (loaded) return;
		loaded = true;
		try {
			if (!Files.exists(file())) return;
			JsonObject root = JsonParser.parseString(Files.readString(file(), StandardCharsets.UTF_8)).getAsJsonObject();
			for (Map.Entry<String, JsonElement> me : root.entrySet()) {
				Map<String, Door> m = learned.computeIfAbsent(me.getKey(), k -> new LinkedHashMap<>());
				for (Map.Entry<String, JsonElement> ke : me.getValue().getAsJsonObject().entrySet()) {
					JsonObject o = ke.getValue().getAsJsonObject();
					m.put(ke.getKey(), new Door(o.get("x").getAsDouble(), o.get("y").getAsDouble(), o.get("z").getAsDouble()));
				}
			}
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not read doors.json: " + t);
		}
	}

	private static void save() {
		try {
			JsonObject root = new JsonObject();
			for (var me : learned.entrySet()) {
				JsonObject m = new JsonObject();
				for (var ke : me.getValue().entrySet()) {
					JsonObject o = new JsonObject();
					o.addProperty("x", ke.getValue().x());
					o.addProperty("y", ke.getValue().y());
					o.addProperty("z", ke.getValue().z());
					m.add(ke.getKey(), o);
				}
				root.add(me.getKey(), m);
			}
			Files.createDirectories(file().getParent());
			Files.writeString(file(), GSON.toJson(root), StandardCharsets.UTF_8);
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not save doors.json: " + t);
		}
	}

	private static double r2(double v) { return Math.round(v * 100.0) / 100.0; }
	private static double dist2(Door a, Door b) {
		double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
		return dx * dx + dy * dy + dz * dz;
	}
	private static String fmt(Door d) { return d.x() + " " + d.y() + " " + d.z(); }
}
