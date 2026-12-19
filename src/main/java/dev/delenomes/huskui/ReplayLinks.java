package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class ReplayLinks {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final long INDEX_TTL = 30_000;

	private static final class Link { String file; String uuid; }

	private static Map<String, Link> links;
	private static Map<String, Path> index;
	private static long indexedAt;

	private ReplayLinks() {}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("replays.json");
	}

	private static Map<String, Link> links() {
		if (links != null) return links;
		links = new LinkedHashMap<>();
		try {
			Path f = file();
			if (Files.exists(f)) {
				JsonObject o = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
				for (Map.Entry<String, JsonElement> e : o.entrySet()) {
					Link l = GSON.fromJson(e.getValue(), Link.class);
					if (l != null && l.file != null) links.put(e.getKey(), l);
				}
			}
		} catch (Exception e) {
			System.err.println("[HuskUI] could not read replay links: " + e);
		}
		return links;
	}

	private static void save() {
		try {
			Path f = file();
			Files.createDirectories(f.getParent());
			Files.writeString(f, GSON.toJson(links()), StandardCharsets.UTF_8);
		} catch (Exception e) {
			System.err.println("[HuskUI] could not save replay links: " + e);
		}
	}

	static void put(String raid, String file, String uuid) {
		if (raid == null || raid.isEmpty() || file == null) return;
		Link l = new Link();
		l.file = file;
		l.uuid = uuid;
		links().put(raid, l);
		save();
	}

	static Set<String> available(Collection<String> raids) {
		Set<String> out = new HashSet<>();
		for (String id : raids) if (links().containsKey(id) && resolve(id) != null) out.add(id);
		return out;
	}

	static Path resolve(String raid) {
		Link l = links().get(raid);
		if (l == null) return null;
		Path dir = FlashbackLink.replayFolder();
		if (dir == null) return null;
		Path p = dir.resolve(l.file);
		if (Files.isRegularFile(p)) return p;
		if (l.uuid == null) return null;
		Path found = index(dir).get(l.uuid);
		if (found == null || !Files.isRegularFile(found)) return null;
		l.file = dir.relativize(found).toString();
		save();
		return found;
	}

	private static Map<String, Path> index(Path dir) {
		long now = System.currentTimeMillis();
		if (index != null && now - indexedAt < INDEX_TTL) return index;
		indexedAt = now;
		index = new HashMap<>();
		if (!Files.isDirectory(dir)) return index;
		try (Stream<Path> s = Files.walk(dir, 4)) {
			List<Path> zips = s.filter(p -> p.getFileName().toString().endsWith(".zip") && Files.isRegularFile(p)).toList();
			for (Path z : zips) {
				String uuid = uuidOf(z);
				if (uuid != null) index.put(uuid, z);
			}
		} catch (Exception e) {
			System.err.println("[HuskUI] could not scan the replay folder: " + e);
		}
		return index;
	}

	private static String uuidOf(Path zip) {
		try (ZipFile zf = new ZipFile(zip.toFile())) {
			ZipEntry e = zf.getEntry("metadata.json");
			if (e == null) return null;
			try (InputStream in = zf.getInputStream(e)) {
				return uuidIn(new String(in.readAllBytes(), StandardCharsets.UTF_8));
			}
		} catch (Exception e) {
			return null;
		}
	}

	static String uuidIn(String metadata) {
		try {
			JsonObject o = JsonParser.parseString(metadata).getAsJsonObject();
			return o.has("uuid") ? o.get("uuid").getAsString() : null;
		} catch (Exception e) {
			return null;
		}
	}
}
