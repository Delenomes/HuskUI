package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public final class Blacklist {
	private static class Holder { List<String> titles = new ArrayList<>(); }

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Set<String> titles = new TreeSet<>(String.CASE_INSENSITIVE_ORDER.thenComparing(String::compareTo));

	private static final Set<String> builtin = new TreeSet<>(String.CASE_INSENSITIVE_ORDER.thenComparing(String::compareTo));

	private Blacklist() {}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("blacklist.json");
	}

	public static void load() {
		titles.clear();
		builtin.clear();
		try (InputStream in = Blacklist.class.getResourceAsStream("/assets/huskui/blacklist.json")) {
			if (in != null) {
				Holder h = GSON.fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), Holder.class);
				if (h != null && h.titles != null) builtin.addAll(h.titles);
			}
			System.out.println("[HuskUI] built-in blacklist: " + builtin.size() + " title(s)" + (in == null ? " (no file in jar)" : ""));
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to load built-in blacklist: " + e);
		}
		try {
			Path f = file();
			if (Files.exists(f)) {
				Holder h = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Holder.class);
				if (h != null && h.titles != null) titles.addAll(h.titles);
			}
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to load blacklist: " + e);
		}
	}

	private static void save() {
		try {
			Path f = file();
			Files.createDirectories(f.getParent());
			Holder h = new Holder();
			h.titles = new ArrayList<>(titles);
			Files.writeString(f, GSON.toJson(h), StandardCharsets.UTF_8);
		} catch (Exception e) {
			System.err.println("[HuskUI] Failed to save blacklist: " + e);
		}
	}

	private static final java.util.regex.Pattern AUTO_IGNORE =
			java.util.regex.Pattern.compile("(?i)['\u2019]s corpse|^corpse-\\S+$|^\\S+-corpse$|^search:");

	public static boolean isAutoIgnored(String title) {
		return title != null && (AUTO_IGNORE.matcher(title.replaceAll("\u00a7.", "").trim()).find() || PlayerNames.isPlayer(title));
	}

	public static boolean contains(String title) {
		return title != null && (isAutoIgnored(title) || titles.contains(title) || builtin.contains(title));
	}
	public static boolean isBuiltin(String title) { return builtin.contains(title) || isAutoIgnored(title); }
	public static List<String> all() {
		Set<String> u = new TreeSet<>(String.CASE_INSENSITIVE_ORDER.thenComparing(String::compareTo));
		u.addAll(builtin);
		u.addAll(titles);
		return new ArrayList<>(u);
	}

	public static void add(String title) {
		if (title != null && titles.add(title)) save();
	}

	public static void remove(String title) {
		if (titles.remove(title)) save();
	}
}
