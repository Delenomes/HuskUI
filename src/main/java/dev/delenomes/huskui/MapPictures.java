package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

final class MapPictures {
	record Extract(double x, double z) {}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final long SAVE_EVERY_MS = 15_000;

	private static final Map<String, Integer> savedHash = new HashMap<>();
	private static final Map<String, Long> savedAt = new HashMap<>();
	private static final Map<String, List<Extract>> extracts = new HashMap<>();
	private static final Map<String, NativeImageBackedTexture> textures = new HashMap<>();
	private static final Map<String, Boolean> missing = new HashMap<>();

	private MapPictures() {}

	private static Path dir() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("maps");
	}

	static List<String> keys() {
		List<String> out = new ArrayList<>();
		try (Stream<Path> s = Files.exists(dir()) ? Files.list(dir()) : Stream.empty()) {
			s.forEach(p -> {
				String n = p.getFileName().toString();
				if (n.endsWith(".png") && !n.endsWith("_hi.png")) out.add(n.substring(0, n.length() - 4));
			});
		} catch (Exception ignored) {}
		return out;
	}

	static boolean has(String map) {
		return map != null && Files.exists(dir().resolve(map + ".png"));
	}

	static void offer(String map, int[] argb, double cx, double cz, double width) {
		if (map == null || map.isEmpty()) return;
		int painted = 0;
		for (int c : argb) if (c != 0) painted++;
		if (painted < argb.length / 4) return;
		int h = java.util.Arrays.hashCode(argb);
		Integer before = savedHash.get(map);
		if (before != null && before == h) return;
		long now = System.currentTimeMillis();
		if (before != null && now - savedAt.getOrDefault(map, 0L) < SAVE_EVERY_MS) return;
		savedHash.put(map, h);
		savedAt.put(map, now);
		try (NativeImage img = new NativeImage(128, 128, true)) {
			for (int i = 0; i < argb.length; i++) img.setColorArgb(i & 127, i >> 7, argb[i]);
			Files.createDirectories(dir());
			img.writeTo(dir().resolve(map + ".png"));
			if (!Double.isNaN(width)) writeInfo(map, cx, cz, width);
			NativeImageBackedTexture old = textures.remove(map);
			if (old != null) MinecraftClient.getInstance().getTextureManager().destroyTexture(texId(map));
			missing.remove(map);
			System.out.println("[HuskUI] raid planner: saved the picture of map '" + map + "'");
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not save the map picture of '" + map + "': " + t);
		}
	}

	static void noteExtract(String map, double x, double z) {
		List<Extract> l = extractsOf(map);
		for (Extract e : l) if (Math.abs(e.x() - x) < 12 && Math.abs(e.z() - z) < 12) return;
		l.add(new Extract(Math.round(x * 2) / 2.0, Math.round(z * 2) / 2.0));
		double[] f = savedFrame(map);
		if (f != null) writeInfo(map, f[0], f[1], f[2]);
	}

	static List<Extract> extractsOf(String map) {
		return extracts.computeIfAbsent(map, m -> {
			List<Extract> l = new ArrayList<>();
			JsonObject info = readInfo(m);
			if (info != null && info.has("extracts")) {
				for (var el : info.getAsJsonArray("extracts")) {
					JsonArray a = el.getAsJsonArray();
					l.add(new Extract(a.get(0).getAsDouble(), a.get(1).getAsDouble()));
				}
			}
			return l;
		});
	}

	private static void writeInfo(String map, double cx, double cz, double width) {
		try {
			JsonObject o = new JsonObject();
			o.addProperty("cx", cx);
			o.addProperty("cz", cz);
			o.addProperty("width", width);
			JsonArray ex = new JsonArray();
			for (Extract e : extractsOf(map)) { JsonArray a = new JsonArray(); a.add(e.x()); a.add(e.z()); ex.add(a); }
			o.add("extracts", ex);
			Files.createDirectories(dir());
			Files.writeString(dir().resolve(map + ".json"), GSON.toJson(o), StandardCharsets.UTF_8);
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not save the map info of '" + map + "': " + t);
		}
	}

	private static JsonObject readInfo(String map) {
		try {
			Path p = dir().resolve(map + ".json");
			if (!Files.exists(p)) return null;
			return JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (Throwable t) {
			return null;
		}
	}

	static double[] frame(String map) {
		double[] f = Minimap.frameOf(map);
		return f != null ? f : savedFrame(map);
	}

	private static double[] savedFrame(String map) {
		JsonObject info = readInfo(map);
		if (info == null || !info.has("cx") || !info.has("cz") || !info.has("width")) return null;
		try {
			return new double[] { info.get("cx").getAsDouble(), info.get("cz").getAsDouble(), info.get("width").getAsDouble() };
		} catch (Exception e) {
			return null;
		}
	}

	static Identifier texId(String map) {
		return Identifier.of("huskui", "planner_map/" + map.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_"));
	}

	static Identifier texture(String map) {
		if (map == null || missing.containsKey(map)) return null;
		if (textures.containsKey(map)) return texId(map);
		Path p = dir().resolve(map + ".png");
		if (!Files.exists(p)) { missing.put(map, true); return null; }
		try (InputStream in = Files.newInputStream(p)) {
			NativeImage img = NativeImage.read(in);
			NativeImageBackedTexture tex = new NativeImageBackedTexture(() -> "huskui planner map " + map, img);
			MinecraftClient.getInstance().getTextureManager().registerTexture(texId(map), tex);
			textures.put(map, tex);
			return texId(map);
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not load the map picture of '" + map + "': " + t);
			missing.put(map, true);
			return null;
		}
	}
}
