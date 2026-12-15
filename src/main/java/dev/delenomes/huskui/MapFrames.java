package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.item.map.MapDecoration;
import net.minecraft.item.map.MapState;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class MapFrames {
	record Frame(double cx, double cz, double width) {}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final int MIN_SAMPLES = 6;
	private static final double MIN_SPAN = 64;
	private static final double MAX_RMS = 1.0;

	private static final Map<String, Frame> learned = new HashMap<>();
	private static final Map<String, Frame> shared = new HashMap<>();
	private static boolean loaded;

	private static String calMap;
	private static final List<double[]> samples = new ArrayList<>();
	private static int lastDx = Integer.MIN_VALUE, lastDz = Integer.MIN_VALUE;
	private static Frame fit;
	private static int fitSamples;

	private MapFrames() {}

	static Frame get(String map) {
		load();
		Frame f = shared.get(map);
		return f != null ? f : learned.get(map);
	}

	static void setShared(Map<String, Frame> frames) {
		shared.clear();
		shared.putAll(frames);
	}

	static void sample(String map, MapState state, double px, double pz) {
		if (map == null || state == null) return;
		if (!map.equals(calMap)) {
			calMap = map;
			samples.clear();
			lastDx = lastDz = Integer.MIN_VALUE;
			fit = null;
			fitSamples = 0;
		}
		for (MapDecoration d : state.getDecorations()) {
			String type = d.type().getIdAsString();
			if (!type.endsWith(":player")) continue;
			int dx = d.x(), dz = d.z();
			if (Math.abs(dx) >= 126 || Math.abs(dz) >= 126) return;
			if (dx == lastDx && dz == lastDz) return;
			lastDx = dx;
			lastDz = dz;
			if (samples.size() < 600) samples.add(new double[] { dx, dz, px, pz });
			refit(map);
			return;
		}
	}

	private static void refit(String map) {
		int n = samples.size();
		if (n < MIN_SAMPLES) return;
		double mdx = 0, mdz = 0, mx = 0, mz = 0;
		double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
		for (double[] s : samples) {
			mdx += s[0]; mdz += s[1]; mx += s[2]; mz += s[3];
			minX = Math.min(minX, s[2]); maxX = Math.max(maxX, s[2]);
			minZ = Math.min(minZ, s[3]); maxZ = Math.max(maxZ, s[3]);
		}
		if (Math.max(maxX - minX, maxZ - minZ) < MIN_SPAN) return;
		mdx /= n; mdz /= n; mx /= n; mz /= n;
		double num = 0, den = 0;
		for (double[] s : samples) {
			num += (s[2] - mx) * (s[0] - mdx) + (s[3] - mz) * (s[1] - mdz);
			den += (s[2] - mx) * (s[2] - mx) + (s[3] - mz) * (s[3] - mz);
		}
		if (den <= 0) return;
		double a = num / den;
		if (a <= 0) return;
		double width = 256 / a;
		if (width < 64 || width > 8192) return;
		double cx = mx - mdx / a, cz = mz - mdz / a;
		double err = 0;
		for (double[] s : samples) {
			double ex = s[0] - a * (s[2] - cx), ez = s[1] - a * (s[3] - cz);
			err += ex * ex + ez * ez;
		}
		double rms = Math.sqrt(err / (2.0 * n));
		if (rms > MAX_RMS) return;
		Frame f = new Frame(round(cx), round(cz), round(width));
		Frame before = learned.get(map);
		fit = f;
		fitSamples = n;
		if (before == null || Math.abs(before.width() - f.width()) > f.width() * 0.002
				|| Math.abs(before.cx() - f.cx()) > 0.5 || Math.abs(before.cz() - f.cz()) > 0.5) {
			learned.put(map, f);
			save();
			if (before == null) System.out.println("[HuskUI] minimap: calibrated map '" + map + "' from " + n
					+ " points: centre " + f.cx() + ", " + f.cz() + ", width " + f.width() + " (rms " + String.format(Locale.ROOT, "%.2f", rms) + ")");
		}
	}

	static JsonObject uploadFor(String map) {
		if (fit == null || map == null || !map.equals(calMap)) return null;
		JsonObject o = new JsonObject();
		o.addProperty("cx", fit.cx());
		o.addProperty("cz", fit.cz());
		o.addProperty("width", fit.width());
		o.addProperty("n", fitSamples);
		return o;
	}

	private static double round(double v) { return Math.round(v * 100.0) / 100.0; }

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("map_frames.json");
	}

	private static void load() {
		if (loaded) return;
		loaded = true;
		try {
			Path f = file();
			if (!Files.exists(f)) return;
			JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
			for (Map.Entry<String, JsonElement> e : root.entrySet()) {
				JsonObject o = e.getValue().getAsJsonObject();
				learned.put(e.getKey(), new Frame(o.get("cx").getAsDouble(), o.get("cz").getAsDouble(), o.get("width").getAsDouble()));
			}
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not read map_frames.json: " + t);
		}
	}

	private static void save() {
		try {
			JsonObject root = new JsonObject();
			for (Map.Entry<String, Frame> e : learned.entrySet()) {
				JsonObject o = new JsonObject();
				o.addProperty("cx", e.getValue().cx());
				o.addProperty("cz", e.getValue().cz());
				o.addProperty("width", e.getValue().width());
				root.add(e.getKey(), o);
			}
			Files.createDirectories(file().getParent());
			Files.writeString(file(), GSON.toJson(root), StandardCharsets.UTF_8);
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not save map_frames.json: " + t);
		}
	}
}
