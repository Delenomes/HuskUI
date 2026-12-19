package dev.delenomes.huskui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.block.MapColor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class HighResMap {
	static final double READY = 0.95;
	private static final int CHUNKS_PER_TICK = 2, CUT_ABOVE = 3, CUT_DEPTH = 40;
	private static final long RETRY_EMPTY_MS = 3000;
	private static final int NEAR_EVERY_TICKS = 100, NEAR_RADIUS = 2;
	private static final long SAVE_EVERY_MS = 30_000;

	private static String map;
	private static Object world;
	private static int size;
	private static double minX, minZ;
	private static int[] argb;
	private static boolean underground, dirty;
	private static long savedAt;
	private static int retry;
	private static final Map<Long, Set<Integer>> done = new HashMap<>();
	private static final Map<Long, Long> retryAt = new HashMap<>();
	private static int nearTicks;
	private static int statRecorded, statResent, statEmpty;

	private static final Map<String, Double> coverage = new HashMap<>();
	private static final Map<String, NativeImageBackedTexture> textures = new HashMap<>();
	private static final Map<String, Integer> sizes = new HashMap<>();

	private HighResMap() {}

	private static Path dir() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("maps");
	}

	static void tick(MinecraftClient c) {
		try {
			if (c.world != world) { finish(); world = c.world; }
			String key = RaidSession.map();
			if (c.world == null || c.player == null || key == null) return;
			if (!key.equals(map)) { finish(); if (!start(key, c.world)) return; }
			if (argb == null) {
				if (++retry % 100 == 0) start(key, c.world);
				return;
			}
			record(c);
			if (dirty && System.currentTimeMillis() - savedAt > SAVE_EVERY_MS) save();
		} catch (Throwable t) {
			System.err.println("[HuskUI] high-res map: " + t);
			argb = null;
		}
	}

	private static boolean start(String key, ClientWorld w) {
		map = key;
		done.clear();
		retryAt.clear();
		double[] f = MapPictures.frame(key);
		if (f == null) { argb = null; return false; }
		size = (int) Math.ceil(f[2]);
		if (size < 16 || size > 2048) { argb = null; return false; }
		minX = f[0] - f[2] / 2;
		minZ = f[1] - f[2] / 2;
		underground = w.getDimension().hasCeiling() || key.toLowerCase(Locale.ROOT).contains("stronghold");
		argb = new int[size * size];
		Path p = dir().resolve(key + "_hi.png");
		if (Files.exists(p)) {
			try (InputStream in = Files.newInputStream(p); NativeImage img = NativeImage.read(in)) {
				if (img.getWidth() == size && img.getHeight() == size)
					for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) argb[y * size + x] = img.getColorArgb(x, y);
			} catch (Throwable t) {
				System.err.println("[HuskUI] high-res map of '" + key + "' unreadable, starting over: " + t);
			}
		}
		savedAt = System.currentTimeMillis();
		dirty = false;
		return true;
	}

	private static long chunkKey(int cx, int cz) { return ((long) cx << 32) | (cz & 0xFFFFFFFFL); }

	static void register() {
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents.CHUNK_LOAD.register((cw, chunk) -> forget(chunk.getPos().x, chunk.getPos().z));
	}

	private static void forget(int cx, int cz) {
		long k = chunkKey(cx, cz);
		if (done.remove(k) != null && map != null) statResent++;
		retryAt.remove(k);
	}

	private static void forgetNear(int cx, int cz) {
		long k = chunkKey(cx, cz);
		done.remove(k);
		retryAt.remove(k);
	}

	private static void record(MinecraftClient c) {
		ClientWorld w = c.world;
		int pcx = c.player.getBlockX() >> 4, pcz = c.player.getBlockZ() >> 4;
		if (++nearTicks >= NEAR_EVERY_TICKS) {
			nearTicks = 0;
			for (int dx = -NEAR_RADIUS; dx <= NEAR_RADIUS; dx++) for (int dz = -NEAR_RADIUS; dz <= NEAR_RADIUS; dz++) forgetNear(pcx + dx, pcz + dz);
		}
		int level = underground ? Math.floorDiv(c.player.getBlockY(), 6) : 0;
		int cut = c.player.getBlockY() + CUT_ABOVE;
		int r = Math.max(2, Math.min(32, c.options.getViewDistance().getValue()));
		int budget = CHUNKS_PER_TICK;
		long now = System.currentTimeMillis();
		for (int ring = 0; ring <= r && budget > 0; ring++) {
			for (int dx = -ring; dx <= ring && budget > 0; dx++) {
				for (int dz = -ring; dz <= ring && budget > 0; dz++) {
					if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
					int cx = pcx + dx, cz = pcz + dz;
					long id = chunkKey(cx, cz);
					Set<Integer> levels = done.get(id);
					if ((levels != null && levels.contains(level)) || w.getChunkManager().getWorldChunk(cx, cz) == null) continue;
					if (!overlaps(cx, cz)) { done.computeIfAbsent(id, k -> new HashSet<>()).add(level); continue; }
					Long again = retryAt.get(id);
					if (again != null && now < again) continue;
					int found = chunk(w, cx, cz, cut);
					if (found >= 0) budget--;
					if (found > 0) {
						done.computeIfAbsent(id, k -> new HashSet<>()).add(level);
						retryAt.remove(id);
						statRecorded++;
					} else {
						if (again == null) statEmpty++;
						retryAt.put(id, now + RETRY_EMPTY_MS);
					}
				}
			}
		}
	}

	static void refreshAround(MinecraftClient c) {
		try {
			if (argb == null || map == null || c.world == null || c.player == null || !map.equals(RaidSession.map())) return;
			ClientWorld w = c.world;
			int pcx = c.player.getBlockX() >> 4, pcz = c.player.getBlockZ() >> 4;
			int level = underground ? Math.floorDiv(c.player.getBlockY(), 6) : 0;
			int cut = c.player.getBlockY() + CUT_ABOVE;
			for (int dx = -NEAR_RADIUS; dx <= NEAR_RADIUS; dx++) for (int dz = -NEAR_RADIUS; dz <= NEAR_RADIUS; dz++) {
				int cx = pcx + dx, cz = pcz + dz;
				if (!overlaps(cx, cz) || w.getChunkManager().getWorldChunk(cx, cz) == null) continue;
				long id = chunkKey(cx, cz);
				if (chunk(w, cx, cz, cut) > 0) {
					done.computeIfAbsent(id, k -> new HashSet<>()).add(level);
					retryAt.remove(id);
				}
			}
			if (dirty) save();
		} catch (Throwable t) {
			System.err.println("[HuskUI] high-res map: " + t);
		}
	}

	private static boolean overlaps(int cx, int cz) {
		double x0 = cx * 16, z0 = cz * 16;
		return x0 + 16 > minX && z0 + 16 > minZ && x0 < minX + size && z0 < minZ + size;
	}

	private static int chunk(ClientWorld w, int cx, int cz, int cut) {
		BlockPos.Mutable pos = new BlockPos.Mutable();
		WorldChunk ch = w.getChunkManager().getWorldChunk(cx, cz);
		if (ch == null || ch.getHighestNonEmptySection() < 0) return -1;
		int found = 0;
		WorldChunk north = w.getChunkManager().getWorldChunk(cx, cz - 1);
		for (int lx = 0; lx < 16; lx++) {
			int x = cx * 16 + lx;
			int px = (int) Math.floor(x - minX);
			if (px < 0 || px >= size) continue;
			int northY = Integer.MIN_VALUE;
			for (int lz = -1; lz < 16; lz++) {
				int z = cz * 16 + lz;
				if (lz < 0) { northY = north == null ? Integer.MIN_VALUE : surface(w, north, pos, x, z, cut); continue; }
				int y = surface(w, ch, pos, x, z, cut);
				int pz = (int) Math.floor(z - minZ);
				if (pz < 0 || pz >= size || y == Integer.MIN_VALUE) { northY = y; continue; }
				pos.set(x, y, z);
				BlockState st = ch.getBlockState(pos);
				MapColor mc = st.getMapColor(w, pos);
				if (mc == null || mc == MapColor.CLEAR) { northY = y; continue; }
				int shade = northY == Integer.MIN_VALUE || y == northY ? 1 : y > northY ? 2 : 0;
				int c = 0xFF000000 | MapColor.getRenderColor(mc.id * 4 + shade);
				int i = pz * size + px;
				if (argb[i] != c) { argb[i] = c; dirty = true; }
				found++;
				northY = y;
			}
		}
		return found;
	}

	private static int surface(ClientWorld w, WorldChunk ch, BlockPos.Mutable pos, int x, int z, int cut) {
		int bottom = w.getBottomY();
		int hi = ch.getHighestNonEmptySection();
		if (hi < 0) return Integer.MIN_VALUE;
		int y = bottom + hi * 16 + 15;
		int stop = bottom;
		if (underground) {
			y = Math.min(y, cut);
			stop = Math.max(bottom, cut - CUT_DEPTH + 1);
		}
		ChunkSection[] secs = ch.getSectionArray();
		while (y >= stop) {
			int si = (y - bottom) >> 4;
			ChunkSection sec = si >= 0 && si < secs.length ? secs[si] : null;
			if (sec == null || sec.isEmpty()) { y = bottom + si * 16 - 1; continue; }
			BlockState st = sec.getBlockState(x & 15, (y - bottom) & 15, z & 15);
			if (!st.isAir() && st.getMapColor(w, pos.set(x, y, z)) != MapColor.CLEAR && !SpotGhosts.isFakeSign(pos.asLong())) return y;
			y--;
		}
		return Integer.MIN_VALUE;
	}

	static void flush() {
		if (argb != null && dirty) save();
	}

	private static void finish() {
		if (map != null && argb != null)
			System.out.println("[HuskUI] high-res map of '" + map + "' this raid: " + statRecorded + " chunk recordings, "
					+ statResent + " chunk(s) sent again by the server, " + statEmpty + " chunk(s) that came in empty");
		statRecorded = statResent = statEmpty = 0;
		if (argb != null && dirty) save();
		argb = null;
		map = null;
		done.clear();
		retryAt.clear();
	}

	private static void save() {
		if (argb == null || map == null) return;
		dirty = false;
		savedAt = System.currentTimeMillis();
		try (NativeImage img = new NativeImage(size, size, true)) {
			for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) img.setColorArgb(x, y, argb[y * size + x]);
			Files.createDirectories(dir());
			img.writeTo(dir().resolve(map + "_hi.png"));
			double cov = computeCoverage(map, argb, size);
			JsonObject o = new JsonObject();
			o.addProperty("size", size);
			o.addProperty("coverage", cov);
			o.addProperty("underground", underground);
			Files.writeString(dir().resolve(map + "_hi.json"), o.toString(), StandardCharsets.UTF_8);
			coverage.put(map, cov);
			NativeImageBackedTexture old = textures.remove(map);
			if (old != null) MinecraftClient.getInstance().getTextureManager().destroyTexture(texId(map));
			System.out.println(String.format(Locale.ROOT, "[HuskUI] high-res map of '%s': %.1f%% recorded", map, cov * 100));
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not save the high-res map of '" + map + "': " + t);
		}
	}

	private static double computeCoverage(String key, int[] px, int n) {
		boolean[] mask = null;
		Path low = dir().resolve(key + ".png");
		if (Files.exists(low)) {
			try (InputStream in = Files.newInputStream(low); NativeImage img = NativeImage.read(in)) {
				mask = new boolean[128 * 128];
				for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) mask[y * 128 + x] = (img.getColorArgb(x, y) >>> 24) != 0;
			} catch (Throwable ignored) {}
		}
		long area = 0, got = 0;
		for (int y = 0; y < n; y++) {
			int my = Math.min(127, y * 128 / n);
			for (int x = 0; x < n; x++) {
				if (mask != null && !mask[my * 128 + Math.min(127, x * 128 / n)]) continue;
				area++;
				if (px[y * n + x] != 0) got++;
			}
		}
		return area == 0 ? 0 : (double) got / area;
	}

	static double coverage(String key) {
		if (key == null) return 0;
		Double c = coverage.get(key);
		if (c != null) return c;
		double v = 0;
		try {
			Path p = dir().resolve(key + "_hi.json");
			if (Files.exists(p)) v = JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject().get("coverage").getAsDouble();
		} catch (Throwable ignored) {}
		coverage.put(key, v);
		return v;
	}

	static boolean ready(String key) {
		return coverage(key) >= READY && Files.exists(dir().resolve(key + "_hi.png"));
	}

	static Identifier texId(String key) {
		return Identifier.of("huskui", "planner_map_hi/" + key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_"));
	}

	static Identifier texture(String key) {
		if (key == null) return null;
		if (textures.containsKey(key)) return texId(key);
		Path p = dir().resolve(key + "_hi.png");
		if (!Files.exists(p)) return null;
		try (InputStream in = Files.newInputStream(p)) {
			NativeImage img = NativeImage.read(in);
			NativeImageBackedTexture tex = new NativeImageBackedTexture(() -> "huskui planner hi-res map " + key, img);
			MinecraftClient.getInstance().getTextureManager().registerTexture(texId(key), tex);
			textures.put(key, tex);
			sizes.put(key, img.getWidth());
			return texId(key);
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not load the high-res map of '" + key + "': " + t);
			return null;
		}
	}

	static int textureSize(String key) { return sizes.getOrDefault(key, 0); }

	static NativeImage crop(String key, int bx, int bz, int n) {
		double[] f = key == null ? null : MapPictures.frame(key);
		if (f == null) return null;
		int[] src = key.equals(map) ? argb : null;
		int sz = src != null ? size : (int) Math.ceil(f[2]);
		double ox = src != null ? minX : f[0] - f[2] / 2, oz = src != null ? minZ : f[1] - f[2] / 2;
		NativeImage file = null;
		try {
			if (src == null) {
				Path p = dir().resolve(key + "_hi.png");
				if (!Files.exists(p)) return null;
				try (InputStream in = Files.newInputStream(p)) { file = NativeImage.read(in); }
				if (file.getWidth() != sz || file.getHeight() != sz) return null;
			}
			NativeImage out = new NativeImage(n, n, true);
			boolean any = false;
			for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
				int px = (int) Math.floor(bx + i - ox), pz = (int) Math.floor(bz + j - oz);
				int c = 0;
				if (px >= 0 && pz >= 0 && px < sz && pz < sz) c = src != null ? src[pz * sz + px] : file.getColorArgb(px, pz);
				if (c != 0) any = true;
				out.setColorArgb(i, j, c);
			}
			if (any) return out;
			out.close();
			return null;
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not read the high-res map of '" + key + "': " + t);
			return null;
		} finally {
			if (file != null) file.close();
		}
	}
}
