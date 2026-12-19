package dev.delenomes.huskui;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.gui.screen.multiplayer.MultiplayerScreen;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class FlashbackLink {
	private static final DateTimeFormatter NAME_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);
	private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss", Locale.ROOT);
	private static final int START_DELAY = 40;

	private static boolean looked, ready, warned;
	private static Field recorder;
	private static Method start, incompatible, folder, inReplay, endTick, finish, export, openReplay;

	private static RaidSession.Raid raid, tried;
	private static Object ours;
	private static int wait;
	private static ServerInfo returnTo;
	private static boolean watched;
	private static int away;

	private FlashbackLink() {}

	static boolean installed() {
		return FabricLoader.getInstance().isModLoaded("flashback");
	}

	private static boolean ready() {
		if (looked) return ready;
		looked = true;
		if (!installed()) return false;
		try {
			Class<?> fb = Class.forName("com.moulberry.flashback.Flashback");
			Class<?> rec = Class.forName("com.moulberry.flashback.record.Recorder");
			Class<?> exp = Class.forName("com.moulberry.flashback.record.ReplayExporter");
			recorder = fb.getField("RECORDER");
			start = fb.getMethod("startRecordingReplay");
			incompatible = fb.getMethod("getRecordingIncompatibleMods");
			folder = fb.getMethod("getReplayFolder");
			inReplay = fb.getMethod("isInReplay");
			endTick = rec.getMethod("endTick", boolean.class);
			finish = rec.getMethod("finish");
			export = exp.getMethod("export", Path.class, Path.class, String.class);
			openReplay = fb.getMethod("openReplayWorld", Path.class);
			ready = true;
		} catch (Throwable t) {
			System.err.println("[HuskUI] Flashback is installed but its recording controls were not found: " + t);
		}
		return ready;
	}

	static boolean inReplay(MinecraftClient c) {
		return c.getServer() != null && c.getServer().getClass().getName().startsWith("com.moulberry.flashback.");
	}

	static Path replayFolder() {
		if (!ready()) return null;
		try {
			return (Path) folder.invoke(null);
		} catch (Throwable t) {
			return null;
		}
	}

	static boolean watch(MinecraftClient c, String raidId) {
		if (!ready() || RaidSession.current() != null) return false;
		Path p = ReplayLinks.resolve(raidId);
		if (p == null) return false;
		returnTo = c.getCurrentServerEntry();
		watched = false;
		away = 0;
		try {
			openReplay.invoke(null, p);
			return true;
		} catch (Throwable t) {
			failed(c, t);
			if (c.world == null) return true;
			returnTo = null;
			return false;
		}
	}

	private static void rejoin(MinecraftClient c) {
		if (returnTo == null) return;
		if (inReplay(c)) {
			watched = true;
			away = 0;
			return;
		}
		if (c.world != null) {
			if (watched) returnTo = null;
			away = 0;
			return;
		}
		if (c.getServer() != null || c.getOverlay() != null || c.currentScreen instanceof ConnectScreen) {
			away = 0;
			return;
		}
		if (++away < (watched ? 10 : 200)) return;
		ServerInfo info = returnTo;
		returnTo = null;
		ConnectScreen.connect(new MultiplayerScreen(new TitleScreen()), c, ServerAddress.parse(info.address), info, false, null);
	}

	static void tick(MinecraftClient c) {
		rejoin(c);
		RaidSession.Raid cur = RaidSession.current();
		if (raid != null && cur != raid) stopOurs(c);
		if (cur == null || cur == tried) { wait = 0; return; }
		if (!Tracking.flashbackRaids() || !installed() || c.player == null || c.world == null) return;
		if (!ready()) {
			tried = cur;
			warnOnce(c, "HuskUI can't control this version of Flashback, so raids are not being recorded.");
			return;
		}
		if (++wait < START_DELAY) return;
		wait = 0;
		tried = cur;
		begin(c, cur);
	}

	private static void begin(MinecraftClient c, RaidSession.Raid r) {
		try {
			if (Boolean.TRUE.equals(inReplay.invoke(null)) || recorder.get(null) != null) return;
			List<String> bad = new ArrayList<>();
			Object list = incompatible.invoke(null);
			if (list instanceof List<?> l) for (Object o : l) bad.add(String.valueOf(o));
			if (!bad.isEmpty()) {
				warnOnce(c, "Flashback won't record while these mods are installed: " + String.join(", ", bad));
				return;
			}
			start.invoke(null);
			Object rec = recorder.get(null);
			if (rec == null) return;
			ours = rec;
			raid = r;
		} catch (Throwable t) {
			failed(c, t);
		}
	}

	private static void stopOurs(MinecraftClient c) {
		Object rec = ours;
		RaidSession.Raid r = raid;
		ours = null;
		raid = null;
		try {
			if (rec != null && recorder.get(null) == rec) save(c, rec, r, r.outcome);
		} catch (Throwable t) {
			failed(c, t);
		}
	}

	public static boolean interceptFinish() {
		if (!ready()) return false;
		MinecraftClient c = MinecraftClient.getInstance();
		try {
			Object rec = recorder.get(null);
			if (rec == null) return false;
			boolean mine = rec == ours;
			if (!mine && (!Tracking.flashbackRaids() || !HuskGate.inHusk())) return false;
			RaidSession.Raid r = mine ? raid : RaidSession.current();
			if (mine) {
				ours = null;
				raid = null;
			}
			save(c, rec, r, r != null && r == RaidSession.current() ? RaidSession.outcomeSoFar() : r == null ? null : r.outcome);
			return true;
		} catch (Throwable t) {
			failed(c, t);
			return false;
		}
	}

	private static void save(MinecraftClient c, Object rec, RaidSession.Raid r, String outcome) throws Exception {
		Path dir = (Path) folder.invoke(null);
		Files.createDirectories(dir);
		LocalDateTime when = LocalDateTime.ofInstant(Instant.ofEpochMilli(r != null && r.start > 0 ? r.start : System.currentTimeMillis()), ZoneId.systemDefault());
		String map = r == null ? "" : Minimap.mapName(r.map);
		String name = (map.isEmpty() ? "Husk" : map) + outcomeLabel(outcome) + " - " + NAME_TIME.format(when);
		Path dest = unique(dir, (map.isEmpty() ? "Husk" : "Husk " + map).replaceAll("[^A-Za-z0-9 _-]", "") + " " + FILE_TIME.format(when));
		recorder.set(null, null);
		endTick.invoke(rec, true);
		Path tmp = (Path) finish.invoke(rec);
		String uuid = null;
		try {
			Path meta = tmp.resolve("metadata.json");
			if (Files.exists(meta)) uuid = ReplayLinks.uuidIn(Files.readString(meta, StandardCharsets.UTF_8));
		} catch (Exception ignored) {
		}
		export.invoke(null, tmp, dest, name);
		if (r != null && Files.isRegularFile(dest)) ReplayLinks.put(r.id, dir.relativize(dest).toString(), uuid);
		if (c.player != null) c.player.sendMessage(Text.literal("[HuskUI]").formatted(Formatting.GOLD)
				.append(Text.literal(" \u00BB ").formatted(Formatting.DARK_GRAY))
				.append(Text.literal("Recording saved as ").formatted(Formatting.GRAY))
				.append(Text.literal(name).formatted(Formatting.WHITE)), false);
	}

	private static String outcomeLabel(String outcome) {
		if (RaidSession.EXTRACTED.equals(outcome)) return " - Extracted";
		if (RaidSession.DIED.equals(outcome)) return " - Died";
		if (RaidSession.DISCONNECTED.equals(outcome)) return " - Disconnected";
		return "";
	}

	private static Path unique(Path dir, String base) {
		Path p = dir.resolve(base + ".zip");
		for (int i = 2; Files.exists(p); i++) p = dir.resolve(base + " (" + i + ").zip");
		return p;
	}

	private static void warnOnce(MinecraftClient c, String msg) {
		if (warned || c.player == null) return;
		warned = true;
		c.player.sendMessage(Text.literal("[HuskUI]").formatted(Formatting.GOLD)
				.append(Text.literal(" \u00BB ").formatted(Formatting.DARK_GRAY))
				.append(Text.literal(msg).formatted(Formatting.WHITE)), false);
	}

	private static void failed(MinecraftClient c, Throwable t) {
		System.err.println("[HuskUI] Flashback recording control failed: " + t);
		t.printStackTrace();
		warnOnce(c, "Something went wrong while controlling Flashback. Raids won't be recorded until the game restarts.");
		ready = false;
	}
}
