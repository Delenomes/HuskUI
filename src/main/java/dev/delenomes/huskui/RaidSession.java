package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;

import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class RaidSession {
	static final String EXTRACTED = "extracted", DIED = "died", DISCONNECTED = "disconnected", OPEN = "open";
	private static final Pattern DIM = Pattern.compile("^husk_([a-z0-9_-]+)_(\\d+)$");
	private static final Pattern SINGLE = Pattern.compile("^husk_[a-z0-9]+_\\d+$");
	private static final Random RNG = new Random();

	static final class Raid {
		String id = "", map = "";
		int instance;
		long start, end;
		String outcome = OPEN;
	}

	private static final Pattern STARTED = Pattern.compile("has started on (.+?)\\. Extract");
	private static String pendingName;
	private static Raid current;
	private static boolean died, extracted;

	static void register() {
		net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (overlay) return;
			String txt = message.getString();
			java.util.regex.Matcher sm = STARTED.matcher(txt);
			if (current == null) { if (sm.find()) pendingName = sm.group(1); return; }
			String s = message.getString();
			if (s.contains("You died in the raid")) died = true;
			else if (s.contains("You extracted")) extracted = true;
			java.util.regex.Matcher m = STARTED.matcher(s);
			if (m.find()) MapStyles.linkName(current.map, m.group(1));
		});
	}

	private RaidSession() {}

	static Raid current() { return current; }
	static String map() { return current == null ? null : current.map; }
	static String outcomeSoFar() { return died ? DIED : extracted ? EXTRACTED : OPEN; }

	static boolean huskWorld(String path) {
		return path != null && (SINGLE.matcher(path).matches() || raidMap(path) != null);
	}

	static String mapKey(String name) {
		if (name == null) return null;
		java.util.List<String> words = new java.util.ArrayList<>();
		for (String w : name.toLowerCase(java.util.Locale.ROOT).split("[^a-z0-9]+")) if (!w.isEmpty()) words.add(w);
		if (words.size() > 1 && words.get(0).equals("the")) words.remove(0);
		if (words.isEmpty()) return null;
		java.util.Collections.sort(words);
		return String.join("", words);
	}

	static String raidMap(String path) {
		if (path == null) return null;
		Matcher m = DIM.matcher(path);
		return m.matches() ? raidKey(m) : null;
	}

	private static String raidKey(Matcher m) {
		String first = m.group(1).split("[_-]")[0];
		return first.isEmpty() || first.equals("hideout") || first.equals("hall") ? null : mapKey(m.group(1));
	}

	static void tick(MinecraftClient c) {
		if (c.world == null || c.player == null || !LootStore.isLoaded()) return;
		Matcher m = DIM.matcher(c.world.getRegistryKey().getValue().getPath());
		String map = m.matches() ? raidKey(m) : null;
		int inst = map == null ? 0 : Integer.parseInt(m.group(2));
		if (current != null && (map == null || !map.equals(current.map) || inst != current.instance)) end(died ? DIED : EXTRACTED);
		if (map != null && current == null) begin(map, inst);
		if (current != null && !extracted && (c.player.isDead() || c.player.getHealth() <= 0)) died = true;
	}

	private static void begin(String map, int inst) {
		Raid r = new Raid();
		r.id = Long.toString(System.currentTimeMillis(), 36) + Integer.toString(RNG.nextInt(46656), 36);
		r.map = map;
		r.instance = inst;
		r.start = System.currentTimeMillis();
		current = r;
		died = false;
		extracted = false;
		if (pendingName != null) { MapStyles.linkName(map, pendingName); pendingName = null; }
		LootStore.recordRaid(r);
		RaidTrace.begin(r);
	}

	private static void end(String outcome) {
		Raid r = current;
		current = null;
		died = false;
		extracted = false;
		if (r == null) return;
		r.end = System.currentTimeMillis();
		r.outcome = outcome;
		LootStore.recordRaid(r);
		RaidTrace.end(r);
	}

	static void onDisconnect() {
		if (current != null) end(died ? DIED : extracted ? EXTRACTED : DISCONNECTED);
	}
}
