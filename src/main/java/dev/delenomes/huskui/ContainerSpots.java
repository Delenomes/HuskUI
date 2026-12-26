package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class ContainerSpots {
	static final int FURNITURE = 0, BLOCK = 1, CART = 2;

	static final class Spot {
		final int kind;
		final double x, y, z;
		final Map<String, Integer> models;
		double yaw;
		double pitch;
		final float[] translation;
		int misses;
		boolean tracked;
		boolean revealed;
		boolean done;
		String bestSig;
		int colour = 0xFFD257;

		Spot(int kind, double x, double y, double z, Map<String, Integer> models, double yaw, double pitch, float[] translation) {
			this.kind = kind; this.x = x; this.y = y; this.z = z; this.models = models; this.yaw = yaw; this.pitch = pitch; this.translation = translation;
		}
	}

	private static final Map<String, List<Spot>> templates = new HashMap<>();
	private static boolean loaded;
	private static int version;
	private static Map<String, Map<String, Integer>> searched = new HashMap<>();
	private static java.util.Set<String> allSigs = new java.util.HashSet<>();
	private static java.util.Set<String> bosses = new java.util.HashSet<>();

	static int version() { return version; }

	static Map<String, Map<String, Integer>> searchedModels() {
		if (!loaded) load();
		return searched;
	}

	static boolean isBoss(String container) {
		if (!loaded) load();
		return container != null && bosses.contains(container);
	}

	static java.util.Set<String> allSignatures() {
		if (!loaded) load();
		return allSigs;
	}

	private ContainerSpots() {}

	static final String REMOTE_FILE = "container_spots_remote.json";

	static void load() {
		loaded = true;
		version++;
		templates.clear();
		searched = new HashMap<>();
		allSigs = new java.util.HashSet<>();
		bosses = new java.util.HashSet<>();
		JsonObject jar = readJar(), remote = readRemote();
		JsonObject use = jar;
		if (remote != null && (jar == null || stamp(remote).compareTo(stamp(jar)) > 0)) use = remote;
		if (use == null) { System.out.println("[HuskUI] container_spots.json missing"); return; }
		try {
			for (Map.Entry<String, JsonElement> en : use.getAsJsonObject("maps").entrySet()) {
				JsonObject m = en.getValue().getAsJsonObject();
				List<Spot> list = new ArrayList<>();
				for (JsonElement el : m.getAsJsonArray("spots")) {
					JsonArray a = el.getAsJsonArray();
					double yaw = a.size() > 4 && !a.get(4).isJsonNull() ? a.get(4).getAsDouble() : Double.NaN;
					float[] tr = null;
					if (a.size() > 5 && !a.get(5).isJsonNull()) {
						JsonArray t = a.get(5).getAsJsonArray();
						tr = new float[] { t.get(0).getAsFloat(), t.get(1).getAsFloat(), t.get(2).getAsFloat() };
					}
					double pitch = a.size() > 6 && !a.get(6).isJsonNull() ? a.get(6).getAsDouble() : Double.NaN;
					list.add(new Spot(FURNITURE, a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble(), models(a.get(3)), yaw, pitch, tr));
				}
				if (m.has("blocks")) {
					for (JsonElement el : m.getAsJsonArray("blocks")) {
						JsonArray a = el.getAsJsonArray();
						Map<String, Integer> models = models(a.get(3));
						boolean cart = models.keySet().stream().anyMatch(s -> s.contains("minecart"));
						double x = a.get(0).getAsDouble(), y = a.get(1).getAsDouble(), z = a.get(2).getAsDouble();
						if (cart) list.add(new Spot(CART, x, y, z, models, Double.NaN, Double.NaN, null));
						else list.add(new Spot(BLOCK, Math.floor(x) + 0.5, Math.floor(y), Math.floor(z) + 0.5, models, Double.NaN, Double.NaN, null));
					}
				}
				templates.put(en.getKey(), list);
				for (Spot sp : list) allSigs.addAll(sp.models.keySet());
			}
			if (use.has("models") && use.get("models").isJsonObject()) {
				Map<String, Map<String, Integer>> sm = new HashMap<>();
				for (Map.Entry<String, JsonElement> me : use.getAsJsonObject("models").entrySet()) {
					if (me.getValue().isJsonObject()) sm.put(me.getKey(), models(me.getValue()));
				}
				searched = sm;
			}
			Map<String, MapFrames.Frame> frames = new HashMap<>();
			if (use.has("frames")) for (Map.Entry<String, JsonElement> fe : use.getAsJsonObject("frames").entrySet()) {
				JsonObject o = fe.getValue().getAsJsonObject();
				frames.put(fe.getKey(), new MapFrames.Frame(o.get("cx").getAsDouble(), o.get("cz").getAsDouble(), o.get("width").getAsDouble()));
			}
			MapFrames.setShared(frames);
			Map<String, Map<String, DoorTracker.Door>> doors = new HashMap<>();
			if (use.has("doors")) for (Map.Entry<String, JsonElement> me : use.getAsJsonObject("doors").entrySet()) {
				Map<String, DoorTracker.Door> m = new HashMap<>();
				for (Map.Entry<String, JsonElement> ke : me.getValue().getAsJsonObject().entrySet()) {
					JsonObject o = ke.getValue().getAsJsonObject();
					m.put(ke.getKey(), new DoorTracker.Door(o.get("x").getAsDouble(), o.get("y").getAsDouble(), o.get("z").getAsDouble()));
				}
				doors.put(me.getKey(), m);
			}
			DoorTracker.setShared(doors);
			java.util.Set<String> b = new java.util.HashSet<>();
			if (use.has("bosses")) for (JsonElement e : use.getAsJsonArray("bosses")) b.add(e.getAsString());
			bosses = b;
			System.out.println("[HuskUI] container spots (" + (use == remote ? "downloaded " : "built-in ") + stamp(use) + "): "
					+ templates.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue().size()).toList());
		} catch (Exception ex) {
			System.err.println("[HuskUI] Failed to read container spots: " + ex);
			templates.clear();
			searched = new HashMap<>();
		}
	}

	private static String stamp(JsonObject o) {
		return o.has("generated") && !o.get("generated").isJsonNull() ? o.get("generated").getAsString() : "";
	}

	private static JsonObject readJar() {
		try (InputStream in = ContainerSpots.class.getResourceAsStream("/assets/huskui/container_spots.json")) {
			return in == null ? null : new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
		} catch (Exception ex) {
			System.err.println("[HuskUI] Failed to load container_spots.json: " + ex);
			return null;
		}
	}

	private static JsonObject readRemote() {
		try {
			java.nio.file.Path f = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve(REMOTE_FILE);
			if (!java.nio.file.Files.exists(f)) return null;
			JsonObject o = new Gson().fromJson(java.nio.file.Files.readString(f), JsonObject.class);
			return o != null && o.has("maps") ? o : null;
		} catch (Exception ex) {
			return null;
		}
	}

	private static Map<String, Integer> models(JsonElement el) {
		Map<String, Integer> models = new HashMap<>();
		for (Map.Entry<String, JsonElement> me : el.getAsJsonObject().entrySet()) models.put(me.getKey(), me.getValue().getAsInt());
		return models;
	}

	static java.util.Set<String> maps() {
		if (!loaded) load();
		return new java.util.TreeSet<>(templates.keySet());
	}

	static List<Spot> forMap(String map) {
		if (!loaded) load();
		List<Spot> out = new ArrayList<>();
		for (Spot t : templates.getOrDefault(map, List.of())) out.add(new Spot(t.kind, t.x, t.y, t.z, t.models, t.yaw, t.pitch, t.translation));
		return out;
	}
}
