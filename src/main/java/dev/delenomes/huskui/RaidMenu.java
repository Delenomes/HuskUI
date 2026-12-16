package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.network.packet.BundlePacket;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.CustomClickActionC2SPacket;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.text.TextColor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RaidMenu {
	record MapEntry(String name, String live, String iconFont, String iconGlyph, String action) {}

	static final class State {
		final List<MapEntry> maps = new ArrayList<>();
		String selected;
		String description = "";
		String sectorsLive = "";
		String takes = "";
		String status = "";
		boolean waitFuller;
		String region = "";
		String party = "";
		String fullerAction, regionAction, queueAction, backAction;
	}

	private static final Pattern SESSION = Pattern.compile("s=([A-Za-z0-9]+);v=(\\d+);a=(h\\d+|close)");
	private static final Pattern LIVE = Pattern.compile("^\\d+ live$");
	private static final Pattern PARTY = Pattern.compile("^\\d+ ?/ ?\\d+$");
	private static final int WAIT_ON = 0xDAAF5D;

	private static volatile String title;
	private static String session;
	private static int version;
	private static ClickEvent.Custom template;
	private static List<String[]> buttons = List.of();
	private static State raid;
	private static boolean queued;
	private static String queuedMap = "", queueStatus = "", queueEstimate = "";
	private static long changed;

	private static final class Saved {
		List<SavedMap> maps = new ArrayList<>();
		String selected;
		boolean waitFuller;
		String region = "";
		String party = "";
		Map<String, SavedDetail> details = new LinkedHashMap<>();
	}

	private static final class SavedMap { String name; String live; String iconFont; String iconGlyph; }

	private static final class SavedDetail { String description = ""; String sectorsLive = ""; String takes = ""; String status = ""; }

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static Saved saved;
	private static boolean savedLoaded;
	private static String savedJson;

	private static volatile boolean plannerOpen;
	private static volatile long swallowUntil;
	private static boolean autoRaid;
	private static long autoRaidUntil;
	private static boolean leaving;
	private static boolean fresh;
	private static boolean pendingLeave;
	private static boolean freshRaid;
	private static Object world;

	private RaidMenu() {}

	public static void incoming(Packet<?> packet) {
		if (packet == null) return;
		try {
			if (packet instanceof BundlePacket<?> b) { for (Packet<?> p : b.getPackets()) incoming(p); return; }
			String type;
			try { type = packet.getPacketType().id().getPath(); } catch (Throwable t) { return; }
			if (type.equals("show_dialog")) {
				if (plannerOpen) swallowUntil = System.currentTimeMillis() + 2000;
				Text body = null;
				List<Text> texts = new ArrayList<>();
				collect(packet, texts, new IdentityHashMap<>(), 0);
				for (Text t : texts) if (body == null || t.getString().length() > body.getString().length()) body = t;
				Text fb = body;
				MinecraftClient.getInstance().execute(() -> onDialog(fb));
			} else if (type.equals("clear_dialog")) {
				if (plannerOpen) swallowUntil = System.currentTimeMillis() + 2000;
				MinecraftClient.getInstance().execute(RaidMenu::onClear);
			}
		} catch (Throwable t) {
			System.err.println("[HuskUI] raid menu: could not read a dialog: " + t);
		}
	}

	private static void collect(Object o, List<Text> out, IdentityHashMap<Object, Boolean> seen, int depth) {
		if (o == null || depth > 10 || seen.put(o, Boolean.TRUE) != null) return;
		if (o instanceof Text t) { out.add(t); return; }
		if (o instanceof Optional<?> op) { op.ifPresent(v -> collect(v, out, seen, depth + 1)); return; }
		if (o instanceof RegistryEntry<?> re) {
			try { collect(re.value(), out, seen, depth + 1); } catch (Throwable ignored) {}
			return;
		}
		if (o instanceof Collection<?> c) { for (Object v : c) collect(v, out, seen, depth + 1); return; }
		if (o instanceof Map<?, ?> || o instanceof String || o instanceof Number || o instanceof Boolean || o instanceof Enum<?>) return;
		Class<?> k = o.getClass();
		if (k.isArray() || !k.getName().startsWith("net.minecraft")) return;
		for (Field f : DialogCapture.fields(k)) {
			try { collect(f.get(o), out, seen, depth + 1); } catch (Throwable ignored) {}
		}
	}

	private static void onDialog(Text body) {
		if (body == null) return;
		List<String> tokens = new ArrayList<>();
		StringBuilder run = new StringBuilder();
		boolean[] waitOn = { false };
		ClickEvent.Custom[] any = { null };
		String[] sess = { null };
		int[] ver = { 0 };
		List<String[]> pairs = new ArrayList<>();
		List<String> pending = new ArrayList<>();
		Map<String, Integer> firstAt = new java.util.LinkedHashMap<>();
		body.visit((Style style, String s) -> {
			ClickEvent ce = style.getClickEvent();
			String act = null;
			if (ce instanceof ClickEvent.Custom c) {
				Matcher m = SESSION.matcher(String.valueOf(c.payload().orElse(null)));
				if (m.find()) {
					act = m.group(3);
					if (any[0] == null) { any[0] = c; sess[0] = m.group(1); ver[0] = Integer.parseInt(m.group(2)); }
				}
			}
			TextColor col = style.getColor();
			if (col != null && (col.getRgb() & 0xFFFFFF) == WAIT_ON) waitOn[0] = true;
			for (int i = 0; i < s.length(); ) {
				int cp = s.codePointAt(i);
				i += Character.charCount(cp);
				boolean glyph = (cp >= 0xE000 && cp <= 0xF8FF) || cp >= 0xF0000;
				if (glyph || cp == '\n') {
					flush(run, tokens, pending, pairs);
					if (glyph && act != null && !firstAt.containsKey(act)) {
						firstAt.put(act, tokens.size());
						pending.add(act);
					}
					continue;
				}
				if (cp >= 0x2066 && cp <= 0x2069) continue;
				run.appendCodePoint(cp);
			}
			return Optional.empty();
		}, Style.EMPTY);
		flush(run, tokens, pending, pairs);
		if (tokens.isEmpty()) return;
		String kind = tokens.get(0);
		if (sess[0] != null) { session = sess[0]; version = ver[0]; template = any[0]; }
		buttons = pairs;
		title = kind;
		if (plannerOpen) fresh = true;
		changed = System.currentTimeMillis();
		switch (kind) {
			case "Raid" -> {
				queued = false;
				raid = parseRaid(tokens, waitOn[0], icons(body), pairs, firstAt);
				remember(raid);
				autoRaid = false;
				if (!plannerOpen) freshRaid = true;
			}
			case "Queue" -> {
				queued = true;
				autoRaid = false;
				queuedMap = tokens.size() > 2 ? tokens.get(2) : "";
				queueStatus = after(tokens, "Status");
				queueEstimate = after(tokens, "Estimated");
				if (pendingLeave && plannerOpen) {
					pendingLeave = false;
					if (click(labelled("Leave", "h1"))) leaving = true;
				}
			}
			case "Play" -> {
				if (autoRaid && System.currentTimeMillis() < autoRaidUntil) click(labelled("Raid", "h1"));
			}
			default -> {}
		}
	}

	private static void flush(StringBuilder run, List<String> tokens, List<String> pending, List<String[]> pairs) {
		String t = run.toString().trim();
		if (!t.isEmpty()) {
			tokens.add(t);
			if (!pending.isEmpty() && t.codePoints().anyMatch(Character::isLetter))
				pairs.add(new String[] { pending.remove(0), t, String.valueOf(tokens.size() - 1) });
		}
		run.setLength(0);
	}

	private static String labelOf(List<String[]> pairs, String action) {
		for (String[] p : pairs) if (p[0].equals(action)) return p[1];
		return null;
	}

	private static String labelled(String start, String fallback) {
		String a = labelIn(buttons, start);
		return a != null ? a : fallback;
	}

	private static String labelIn(List<String[]> pairs, String start) {
		for (String[] p : pairs) if (!"h0".equals(p[0]) && p[1].startsWith(start)) return p[0];
		return null;
	}

	private static String after(List<String> tokens, String label) {
		int i = tokens.indexOf(label);
		return i >= 0 && i + 1 < tokens.size() ? tokens.get(i + 1) : "";
	}

	private static State parseRaid(List<String> t, boolean waitOn, List<String[]> icons, List<String[]> pairs, Map<String, Integer> firstAt) {
		State st = new State();
		st.waitFuller = waitOn;
		if (t.size() > 3) st.selected = t.get(3);
		int end = t.indexOf("Sectors live");
		if (end < 0) end = t.size();
		List<String> mapActs = new ArrayList<>(), optActs = new ArrayList<>();
		for (Map.Entry<String, Integer> e : firstAt.entrySet()) {
			if ("h0".equals(e.getKey())) continue;
			(e.getValue() > end ? optActs : mapActs).add(e.getKey());
		}
		List<String[]> mapButtons = new ArrayList<>();
		for (String a : mapActs) {
			String label = labelOf(pairs, a);
			if (label == null) { mapButtons.clear(); break; }
			mapButtons.add(new String[] { a, label });
		}
		java.util.Set<String> names = new java.util.LinkedHashSet<>();
		for (String[] p : mapButtons) names.add(p[1]);
		List<String> lives = new ArrayList<>();
		List<String> guessed = new ArrayList<>();
		StringBuilder desc = new StringBuilder();
		for (int i = 2; i < end; i++) {
			if (i == 3 || i == 5) continue;
			String s = t.get(i);
			if (LIVE.matcher(s).matches()) lives.add(s);
			else if (names.contains(s)) continue;
			else if (names.isEmpty() && s.startsWith("The ") && s.length() < 30 && !s.endsWith(".") && !s.endsWith(",")) guessed.add(s);
			else { if (desc.length() > 0) desc.append(' '); desc.append(s); }
		}
		List<String> list = names.isEmpty() ? guessed : new ArrayList<>(names);
		for (int i = 0; i < list.size(); i++) {
			String[] ic = i < icons.size() ? icons.get(i) : null;
			String action = i < mapButtons.size() ? mapButtons.get(i)[0] : "h" + (i + 1);
			st.maps.add(new MapEntry(list.get(i), i < lives.size() ? lives.get(i) : "", ic == null ? null : ic[0], ic == null ? null : ic[1], action));
		}
		String[] byLabel = { labelIn(pairs, "Wait for"), labelIn(pairs, "Region"), labelIn(pairs, "Queue"), labelIn(pairs, "Back") };
		String[] opt;
		if (optActs.size() == 4) {
			opt = optActs.toArray(new String[0]);
			if (!java.util.Arrays.equals(opt, byLabel))
				System.out.println("[HuskUI] raid menu: option buttons by place " + optActs + ", by label " + java.util.Arrays.toString(byLabel) + " (using place)");
		} else {
			opt = byLabel;
			System.out.println("[HuskUI] raid menu: " + optActs.size() + " option buttons " + optActs + ", by label " + java.util.Arrays.toString(byLabel));
		}
		st.fullerAction = opt[0];
		st.regionAction = opt[1];
		st.queueAction = opt[2];
		st.backAction = opt[3];
		st.description = desc.toString();
		st.sectorsLive = after(t, "Sectors live");
		st.takes = after(t, "Takes");
		int ti = t.indexOf("Takes"), wi = t.indexOf("Wait for a fuller sector");
		if (ti >= 0 && wi > ti + 2) st.status = String.join(" ", t.subList(ti + 2, wi));
		for (String s : t) {
			if (s.startsWith("Region:")) st.region = s.substring("Region:".length()).trim();
			if (PARTY.matcher(s).matches()) st.party = s;
		}
		return st;
	}

	private static List<String[]> icons(Text body) {
		List<String[]> out = new ArrayList<>();
		try {
			var nh = MinecraftClient.getInstance().getNetworkHandler();
			if (nh == null) return out;
			var ops = net.minecraft.registry.RegistryOps.of(com.mojang.serialization.JsonOps.INSTANCE, nh.getRegistryManager());
			com.google.gson.JsonElement json = net.minecraft.text.TextCodecs.CODEC.encodeStart(ops, body).result().orElse(null);
			if (json == null) return out;
			List<String[]> all = new ArrayList<>();
			iconWalk(json, null, all);
			java.util.Map<String, Integer> byFont = new java.util.HashMap<>();
			for (String[] a : all) byFont.merge(a[0], 1, Integer::sum);
			String listFont = null;
			int best = 0;
			for (var e : byFont.entrySet()) if (e.getValue() > best) { best = e.getValue(); listFont = e.getKey(); }
			for (String[] a : all) if (a[0].equals(listFont)) out.add(a);
		} catch (Throwable t) {
			System.err.println("[HuskUI] raid menu: map icons not found: " + t);
		}
		return out;
	}

	private static void iconWalk(com.google.gson.JsonElement e, String font, List<String[]> out) {
		if (e == null || e.isJsonNull()) return;
		if (e.isJsonArray()) { for (var x : e.getAsJsonArray()) iconWalk(x, font, out); return; }
		if (e.isJsonPrimitive()) { addIcon(e.getAsString(), font, out); return; }
		if (!e.isJsonObject()) return;
		var o = e.getAsJsonObject();
		String f = o.has("font") && o.get("font").isJsonPrimitive() ? o.get("font").getAsString() : font;
		if (o.has("text") && o.get("text").isJsonPrimitive()) addIcon(o.get("text").getAsString(), f, out);
		if (o.has("extra")) iconWalk(o.get("extra"), f, out);
	}

	private static void addIcon(String s, String font, List<String[]> out) {
		if (font == null || s.isEmpty()) return;
		int cp = s.codePointAt(0);
		if (cp >= 0xF0000 && Character.charCount(cp) == s.length()) out.add(new String[] { font, s });
	}

	private static void onClear() {
		changed = System.currentTimeMillis();
		title = null;
		freshRaid = false;
		if (leaving) {
			leaving = false;
			queued = false;
			if (plannerOpen) open();
		}
	}

	static boolean click(String action) {
		MinecraftClient c = MinecraftClient.getInstance();
		if (action == null || c.getNetworkHandler() == null || template == null || session == null) return false;
		var nbt = new net.minecraft.nbt.NbtCompound();
		nbt.putString("cc", "s=" + session + ";v=" + version + ";a=" + action);
		c.getNetworkHandler().sendPacket(new CustomClickActionC2SPacket(template.id(), Optional.of(nbt)));
		return true;
	}

	static void unqueue() {
		if (fresh && "Queue".equals(title) && click(labelled("Leave", "h1"))) { leaving = true; return; }
		pendingLeave = true;
		open();
	}

	static void open() {
		MinecraftClient c = MinecraftClient.getInstance();
		if (c.getNetworkHandler() == null) return;
		autoRaid = true;
		autoRaidUntil = System.currentTimeMillis() + 5000;
		c.getNetworkHandler().sendChatCommand("raid");
	}

	static void plannerOpened() {
		plannerOpen = true;
		fresh = false;
		pendingLeave = false;
	}

	static void plannerClosed(boolean closeServerMenu) {
		plannerOpen = false;
		swallowUntil = 0;
		pendingLeave = false;
		if (closeServerMenu && !queued && "Raid".equals(title)) click("h0");
	}

	public static boolean swallowScreen(Screen next) {
		if (!plannerOpen || next instanceof PlannerScreen) return false;
		if (!(MinecraftClient.getInstance().currentScreen instanceof PlannerScreen p) || p.isClosing()) return false;
		return System.currentTimeMillis() < swallowUntil;
	}

	static void tick(MinecraftClient c) {
		if (c.world != world) {
			world = c.world;
			title = null; session = null; template = null; queued = false; autoRaid = false; leaving = false; freshRaid = false;
		}
		if (!freshRaid) return;
		freshRaid = false;
		if (plannerOpen || !Tracking.plannerOnQueueMenu() || !HuskGate.display() || RaidSession.map() != null) return;
		if (!"Raid".equals(title) || raid == null || queued) return;
		c.setScreen(new PlannerScreen(false));
		fresh = true;
	}

	static State raid() { return raid; }
	static boolean queued() { return queued; }
	static String queuedMap() { return queuedMap; }
	static String queueStatus() { return queueStatus; }
	static String queueEstimate() { return queueEstimate; }
	static boolean raidMenuOpen() { return "Raid".equals(title) && !queued && fresh; }

	static void register() {
		net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (overlay) return;
			String s = message.getString();
			if (!s.startsWith("Queue")) return;
			if (s.contains("You left the queue")) queued = false;
			else if (s.contains("Queued for ")) {
				queued = true;
				String m = s.substring(s.indexOf("Queued for ") + "Queued for ".length()).trim();
				queuedMap = m.endsWith(".") ? m.substring(0, m.length() - 1) : m;
			}
		});
	}
	static long changed() { return changed; }

	static String keyOf(String displayName) {
		if (displayName == null) return null;
		for (String k : Minimap.mapKeys()) if (Minimap.mapName(k).equalsIgnoreCase(displayName)) return k;
		for (String k : MapPictures.keys()) if (Minimap.mapName(k).equalsIgnoreCase(displayName)) return k;
		String[] w = displayName.trim().split("\\s+");
		return w[w.length - 1].toLowerCase(Locale.ROOT);
	}

	static String mapAction(String displayName) {
		if (raid == null) return null;
		for (MapEntry e : raid.maps) if (e.name().equalsIgnoreCase(displayName)) return e.action();
		return null;
	}

	private static Path savedFile() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("queue_menu.json");
	}

	private static Saved saved() {
		if (!savedLoaded) {
			savedLoaded = true;
			try {
				Path f = savedFile();
				if (Files.exists(f)) {
					savedJson = Files.readString(f, StandardCharsets.UTF_8);
					saved = GSON.fromJson(savedJson, Saved.class);
				}
			} catch (Exception e) {
				System.err.println("[HuskUI] could not read the saved queue menu: " + e);
			}
		}
		return saved;
	}

	private static void remember(State st) {
		if (st == null || st.maps.isEmpty()) return;
		Saved old = saved();
		Saved s = new Saved();
		for (MapEntry e : st.maps) {
			SavedMap m = new SavedMap();
			m.name = e.name();
			m.live = e.live();
			m.iconFont = e.iconFont();
			m.iconGlyph = e.iconGlyph();
			s.maps.add(m);
		}
		s.selected = st.selected;
		s.waitFuller = st.waitFuller;
		s.region = st.region;
		s.party = st.party;
		if (old != null && old.details != null) s.details.putAll(old.details);
		String key = keyOf(st.selected);
		if (key != null) {
			SavedDetail d = new SavedDetail();
			d.description = st.description;
			d.sectorsLive = st.sectorsLive;
			d.takes = st.takes;
			d.status = st.status;
			s.details.put(key, d);
		}
		saved = s;
		String json = GSON.toJson(s);
		if (json.equals(savedJson)) return;
		savedJson = json;
		try {
			Path f = savedFile();
			Files.createDirectories(f.getParent());
			Files.writeString(f, json, StandardCharsets.UTF_8);
		} catch (Exception e) {
			System.err.println("[HuskUI] could not save the queue menu: " + e);
		}
	}

	static State snapshot(String key) {
		Saved s = saved();
		if (s == null) return null;
		State st = new State();
		if (s.maps != null) for (SavedMap m : s.maps) st.maps.add(new MapEntry(m.name, nz(m.live), m.iconFont, m.iconGlyph, null));
		st.waitFuller = s.waitFuller;
		st.region = nz(s.region);
		st.party = nz(s.party);
		st.selected = s.selected;
		if (key != null) for (MapEntry e : st.maps) if (key.equals(keyOf(e.name()))) st.selected = e.name();
		SavedDetail d = s.details == null || key == null ? null : s.details.get(key);
		if (d != null) {
			st.description = nz(d.description);
			st.sectorsLive = nz(d.sectorsLive);
			st.takes = nz(d.takes);
			st.status = nz(d.status);
		}
		return st;
	}

	private static String nz(String s) { return s == null ? "" : s; }

	static boolean clickFuller() { State r = raid; return r != null && click(r.fullerAction); }
	static boolean clickRegion() { State r = raid; return r != null && click(r.regionAction); }
	static boolean clickQueue() { State r = raid; return r != null && click(r.queueAction); }
	static boolean clickBack() { State r = raid; return r != null && click(r.backAction); }
}
