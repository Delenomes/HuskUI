package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import org.joml.Vector3f;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

final class SpotLogger {
	private static final Gson GSON = new Gson();
	private static final int MAX_FURNITURE = 1500, MAX_BLOCKS = 3000, MAX_TRAIL = 4000, MAX_SEARCHES = 400;

	private static ClientWorld lastWorld;
	private static String raid, map;
	private static long started;
	private static int tick;
	private static double lastX = 1e9, lastZ = 1e9;
	private static final JsonArray trail = new JsonArray();
	private static final Map<Long, JsonArray> furniture = new LinkedHashMap<>();
	private static final Map<Long, JsonArray> blocks = new LinkedHashMap<>();
	private static final Map<Long, JsonArray> carts = new LinkedHashMap<>();
	private static final JsonArray searches = new JsonArray();
	private static final Map<String, JsonObject> doors = new java.util.LinkedHashMap<>();

	static void noteDoor(String key, double x, double y, double z, boolean unlocked) {
		if (map == null) return;
		JsonObject o = new JsonObject();
		o.addProperty("key", key);
		o.addProperty("x", x);
		o.addProperty("y", y);
		o.addProperty("z", z);
		o.addProperty("how", unlocked ? "unlocked" : "locked");
		doors.put(key, o);
		dirty = true;
	}
	private static final Map<Integer, String> sigCache = new HashMap<>();
	private static boolean warned, dirty;
	private static String install;

	private SpotLogger() {}

	static void tick(MinecraftClient client) {
		try {
			run(client);
		} catch (Throwable t) {
			if (!warned) { warned = true; System.err.println("[HuskUI] spot logger error: " + t); }
		}
	}

	private static void run(MinecraftClient client) {
		tick++;
		ClientWorld w = client.world;
		if (w != lastWorld) {
			finish();
			lastWorld = w;
			if (w != null) {
				String key = RaidSession.raidMap(w.getRegistryKey().getValue().getPath());
				if (key != null) {
					map = key;
					raid = UUID.randomUUID().toString();
					started = System.currentTimeMillis() / 1000;
				}
			}
		}
		if (w == null || client.player == null || map == null) return;
		if (tick % 60 == 0 && !client.player.isSpectator() && !client.player.isDead()) {
			double x = client.player.getX(), z = client.player.getZ();
			if (trail.size() < MAX_TRAIL && (x - lastX) * (x - lastX) + (z - lastZ) * (z - lastZ) >= 64) {
				lastX = x; lastZ = z;
				JsonArray p = new JsonArray();
				p.add((int) Math.round(x)); p.add((int) Math.round(z));
				trail.add(p);
				dirty = true;
			}
		}
		if (tick % 20 == 0) collect(client, w);
		if (tick % 1200 == 0 && dirty) save();
	}

	private static void collect(MinecraftClient client, ClientWorld w) {
		for (Entity e : w.getEntities()) {
			if (e.getType() == EntityType.CHEST_MINECART) {
				long k = key(e.getX(), e.getY(), e.getZ());
				if (carts.size() < 300 && !carts.containsKey(k)) { carts.put(k, arr(round(e.getX()), round(e.getY()), round(e.getZ()))); dirty = true; }
				continue;
			}
			if (!(e instanceof DisplayEntity.ItemDisplayEntity d) || d.getId() < 0) continue;
			ItemStack s = IconCapture.rawStack(d);
			if (s == null || s.isEmpty()) continue;
			long k = key(d.getX(), d.getY(), d.getZ());
			if (furniture.containsKey(k) || furniture.size() >= MAX_FURNITURE) continue;
			String sig = sigCache.get(d.getId());
			if (sig == null) {
				sig = ModelSig.of(client, s);
				sigCache.put(d.getId(), sig == null ? "" : sig);
			}
			if (sig == null || !(ContainerModels.isContainerModel(sig) || sig.startsWith("model:nexo:techno_") || sig.startsWith("model:nexo:husk_"))) continue;
			JsonArray a = arr(round(d.getX()), round(d.getY()), round(d.getZ()));
			a.add(sig);
			a.add(round(d.getYaw()));
			a.add(round(d.getPitch()));
			float[] tr = translation(d);
			if (tr != null) { a.add(Math.round(tr[0] * 10000) / 10000.0); a.add(Math.round(tr[1] * 10000) / 10000.0); a.add(Math.round(tr[2] * 10000) / 10000.0); }
			furniture.put(k, a);
			dirty = true;
		}
		ContainerWorld.forEachBlock(w, (pos, sig) -> {
			if (!(sig.equals("item:minecraft:chest") || sig.equals("item:minecraft:trapped_chest") || sig.equals("item:minecraft:barrel")
					|| sig.endsWith("copper_chest"))) return;
			long k = pos.asLong();
			if (blocks.size() >= MAX_BLOCKS || blocks.containsKey(k)) return;
			JsonArray a = arr(pos.getX(), pos.getY(), pos.getZ());
			a.add(sig);
			blocks.put(k, a);
			dirty = true;
		});
		if (sigCache.size() > 4000) sigCache.clear();
	}

	private static float[] translation(DisplayEntity.ItemDisplayEntity d) {
		try {
			var list = d.getDataTracker().getChangedEntries();
			if (list == null) return null;
			boolean full = false;
			float[] tr = { 0f, 0f, 0f };
			for (var se : list) {
				if (se.id() == 12 || se.id() == 24) full = true;
				if (se.id() == 11 && se.value() instanceof Vector3f v) tr = new float[] { v.x, v.y, v.z };
			}
			return full ? tr : null;
		} catch (Throwable t) {
			return null;
		}
	}

	static void search(MinecraftClient client, UUID entity, BlockPos block, String name) {
		if (map == null || client.world == null || name == null || searches.size() >= MAX_SEARCHES) return;
		try {
			double x, y, z;
			if (block != null) { x = block.getX(); y = block.getY(); z = block.getZ(); }
			else {
				Entity found = null;
				if (entity != null) for (Entity e : client.world.getEntities()) if (e.getUuid().equals(entity)) { found = e; break; }
				if (found == null) return;
				x = found.getX(); y = found.getY(); z = found.getZ();
			}
			add(block != null ? "block" : "entity", x, y, z, name);
		} catch (Throwable ignored) {}
	}

	static void searchAt(MinecraftClient client, double x, double y, double z, String name) {
		if (map == null || client.world == null || name == null || searches.size() >= MAX_SEARCHES) return;
		add("entity", x, y, z, name);
	}

	private static void add(String kind, double x, double y, double z, String name) {
		JsonObject o = new JsonObject();
		o.addProperty("kind", kind);
		o.addProperty("x", round(x)); o.addProperty("y", round(y)); o.addProperty("z", round(z));
		o.addProperty("name", name.length() > 80 ? name.substring(0, 80) : name);
		searches.add(o);
		dirty = true;
	}

	static Path dir() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("spots");
	}

	static synchronized String installId() {
		if (install != null) return install;
		try {
			Path f = FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("install_id");
			if (Files.exists(f)) {
				String s = Files.readString(f).trim();
				if (s.matches("[0-9a-f-]{32,36}")) return install = s;
			}
			install = UUID.randomUUID().toString();
			Files.createDirectories(f.getParent());
			Files.writeString(f, install);
		} catch (Throwable t) {
			if (install == null) install = UUID.randomUUID().toString();
		}
		return install;
	}

	private static void save() {
		if (map == null || raid == null || trail.size() < 5) return;
		if (furniture.isEmpty() && blocks.isEmpty() && carts.isEmpty() && doors.isEmpty()) return;
		try {
			JsonObject root = new JsonObject();
			root.addProperty("v", 1);
			root.addProperty("raid", raid);
			root.addProperty("map", map);
			root.addProperty("t", started);
			root.addProperty("install", installId());
			root.addProperty("mod", FabricLoader.getInstance().getModContainer("huskui").map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?"));
			root.add("trail", trail);
			JsonArray f = new JsonArray(); furniture.values().forEach(f::add); root.add("furniture", f);
			JsonArray b = new JsonArray(); blocks.values().forEach(b::add); root.add("blocks", b);
			JsonArray c = new JsonArray(); carts.values().forEach(c::add); root.add("carts", c);
			root.add("searches", searches);
			if (!doors.isEmpty()) { JsonArray d = new JsonArray(); doors.values().forEach(d::add); root.add("doors", d); }
			JsonObject frame = MapFrames.uploadFor(map);
			if (frame != null) root.add("frame", frame);
			Files.createDirectories(dir());
			Path tmp = dir().resolve("." + raid + ".tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
			Files.move(tmp, dir().resolve(raid + ".json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			dirty = false;
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not save raid spots: " + t);
		}
	}

	static void finish() {
		if (map != null && dirty) save();
		map = null;
		raid = null;
		trail.asList().clear();
		furniture.clear();
		blocks.clear();
		carts.clear();
		searches.asList().clear();
		doors.clear();
		sigCache.clear();
		lastX = lastZ = 1e9;
		dirty = false;
	}

	private static long key(double x, double y, double z) {
		return (((long) Math.floor(x) & 0x1FFFFF) << 42) | (((long) Math.floor(y + 0.02) & 0x1FFFFF) << 21) | ((long) Math.floor(z) & 0x1FFFFF);
	}

	private static JsonArray arr(double a, double b, double c) {
		JsonArray r = new JsonArray();
		r.add(a); r.add(b); r.add(c);
		return r;
	}

	private static double round(double v) { return Math.round(v * 100.0) / 100.0; }
}
