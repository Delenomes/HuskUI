package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.BundlePacket;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import net.minecraft.network.packet.s2c.play.OverlayMessageS2CPacket;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.util.math.BlockPos;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RaidTrace {
	static final String SEARCH = "search", DOOR = "door", HIT = "hit", HURT = "hurt", KILL = "kill", DEATH = "death", EXTRACT = "extract", LEAVE = "leave";
	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
	private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy_HH-mm");
	private static final Pattern RAID_ID = Pattern.compile("\"raid\"\\s*:\\s*\"([^\"]+)\"");
	private static final Pattern DROPPED = Pattern.compile("^Raid\\s*\u00bb\\s*Dropped (.+?)\\.?$");
	private static final Pattern PUT_DOWN = Pattern.compile("^Raid\\s*\u00bb\\s*Put down\\. By (.+?) with (.+?)\\.?$");
	private static final Pattern PUT_DOWN_TITLE = Pattern.compile("^Put down by (.+?)\\.?$");
	private static final Pattern HEAD_OUT = Pattern.compile("^Headshot(?: (cushioned|deflected))?\\. (.+)$");
	private static final Pattern HUSK_KEY = Pattern.compile("^husk\\.item\\.([a-z0-9_]+)\\.([a-z0-9_]+)\\.name$");
	private static final int MAX_PATH = 8000, SETTLE = 10, SAVE_EVERY = 600, WARMUP = 20;
	private static final long HEAD_WINDOW = 1000, KILL_WINDOW = 15000;

	private static final class Trace {
		final JsonObject root = new JsonObject();
		final JsonArray path = new JsonArray();
		final JsonArray events = new JsonArray();
		String raid;
		long start;
		Path file;
		boolean dead, dirty;
		int ticks;
		double lastX = Double.NaN, lastZ = Double.NaN;
		float lastHp = -1;
		double healed;
	}

	private static final class Pending {
		final JsonObject ev;
		final int id;
		final boolean self;
		final String name;
		final float before;
		float min;
		int age;
		boolean killed;

		Pending(JsonObject ev, int id, boolean self, String name, float before) {
			this.ev = ev;
			this.id = id;
			this.self = self;
			this.name = name;
			this.before = before;
			this.min = before;
		}
	}

	private record Head(String target, String kind, long at, boolean incoming) {}
	private record Strike(String weapon, long at) {}

	private static volatile Trace current;
	private static Trace last;
	private static final List<Pending> pending = new ArrayList<>();
	private static final List<Head> heads = new ArrayList<>();
	private static final Map<String, Strike> strikes = new HashMap<>();
	private static String deathBy;
	private static long deathByAt;
	private static Map<String, Path> index;

	private RaidTrace() {}

	static void register() {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			try {
				String s = message.getString().trim();
				if (overlay) overlay(s);
				else chat(s);
			} catch (Throwable t) {
				System.err.println("[HuskUI] raid overview error: " + t);
			}
		});
	}

	public static void incoming(Packet<?> packet) {
		if (current == null || packet == null) return;
		try {
			if (packet instanceof BundlePacket<?> b) {
				for (Packet<?> p : b.getPackets()) incoming(p);
				return;
			}
			if (packet instanceof EntityDamageS2CPacket d) run(() -> damage(d));
			else if (packet instanceof OverlayMessageS2CPacket m && m.text() != null) {
				String s = m.text().getString().trim();
				run(() -> overlay(s));
			} else if (packet instanceof SubtitleS2CPacket st && st.text() != null) {
				String s = st.text().getString().trim();
				run(() -> subtitle(s));
			}
		} catch (Throwable ignored) {
		}
	}

	private static void run(Runnable r) {
		MinecraftClient.getInstance().execute(() -> {
			try {
				r.run();
			} catch (Throwable t) {
				System.err.println("[HuskUI] raid overview error: " + t);
			}
		});
	}

	static void begin(RaidSession.Raid r) {
		current = null;
		pending.clear();
		heads.clear();
		strikes.clear();
		deathBy = null;
		if (!Tracking.raidOverview()) return;
		MinecraftClient c = MinecraftClient.getInstance();
		Trace t = new Trace();
		t.raid = r.id;
		t.start = r.start;
		t.root.addProperty("v", 1);
		t.root.addProperty("raid", r.id);
		t.root.addProperty("map", r.map);
		t.root.addProperty("instance", r.instance);
		t.root.addProperty("start", r.start);
		t.root.addProperty("player", c.player == null ? "" : c.player.getName().getString());
		t.root.add("path", t.path);
		t.root.add("events", t.events);
		current = t;
	}

	static void end(RaidSession.Raid r) {
		Trace t = current;
		if (t == null || r == null || !t.raid.equals(r.id)) return;
		settleAll(MinecraftClient.getInstance(), t);
		double[] at = lastPoint(t);
		if (at != null) {
			JsonObject o = null;
			if (RaidSession.DIED.equals(r.outcome) && !has(t, DEATH)) o = add(t, DEATH, at[0], at[1]);
			else if (RaidSession.EXTRACTED.equals(r.outcome) && !has(t, EXTRACT) && !has(t, DEATH)) o = add(t, EXTRACT, at[0], at[1]);
			else if (RaidSession.DISCONNECTED.equals(r.outcome) && !has(t, DEATH) && !has(t, EXTRACT)) o = add(t, LEAVE, at[0], at[1]);
			if (o != null) o.addProperty("t", Math.max(0, r.end - t.start));
		}
		t.root.addProperty("end", r.end);
		t.root.addProperty("outcome", r.outcome);
		save(t);
		last = t;
		current = null;
		pending.clear();
		heads.clear();
	}

	static void tick(MinecraftClient c) {
		Trace t = current;
		if (t == null || c.player == null || c.world == null) return;
		t.ticks++;
		if (!t.dead) {
			if (c.player.isDead() || c.player.getHealth() <= 0) died(c, t);
			else {
				if (t.ticks >= WARMUP && (t.path.isEmpty() || t.ticks % 10 == 0) && !c.player.isSpectator()) sample(t, c.player.getX(), c.player.getZ());
				float hp = c.player.getHealth();
				if (t.ticks > WARMUP && t.lastHp >= 0 && hp > t.lastHp) {
					t.healed += hp - t.lastHp;
					t.root.addProperty("healed", Math.round(t.healed * 100) / 100.0);
					t.dirty = true;
				}
				t.lastHp = hp;
			}
		}
		settle(c, t);
		expireHeads(c, t);
		if (t.dirty && t.ticks % SAVE_EVERY == 0) save(t);
	}

	static void search(MinecraftClient c, UUID entity, BlockPos block, String name) {
		Trace t = current;
		if (t == null || t.dead || c.world == null || name == null) return;
		double x, z;
		if (block != null) { x = block.getX() + 0.5; z = block.getZ() + 0.5; }
		else {
			Entity found = null;
			if (entity != null) for (Entity e : c.world.getEntities()) if (e.getUuid().equals(entity)) { found = e; break; }
			if (found == null && c.player == null) return;
			x = found != null ? found.getX() : c.player.getX();
			z = found != null ? found.getZ() : c.player.getZ();
		}
		JsonObject o = add(t, SEARCH, x, z);
		o.addProperty("name", name);
	}

	static void looted(RaidSession.Raid raid, String title, List<LootStore.Drop> drops, boolean corpse) {
		if (raid == null || title == null) return;
		Trace cur = current;
		Trace t = cur != null && raid.id.equals(cur.raid) ? cur : last != null && raid.id.equals(last.raid) ? last : null;
		if (t == null) return;
		for (int i = t.events.size() - 1; i >= 0; i--) {
			JsonObject o = t.events.get(i).getAsJsonObject();
			if (!SEARCH.equals(str(o, "type")) || o.has("items") || !title.equals(str(o, "name"))) continue;
			JsonArray items = new JsonArray();
			for (LootStore.Drop d : drops) {
				JsonArray a = new JsonArray();
				a.add(d.key);
				a.add(d.amount);
				if (d.value != ItemGroups.NONE) a.add(d.value);
				items.add(a);
			}
			o.add("items", items);
			if (corpse) o.addProperty("corpse", true);
			t.dirty = true;
			if (t != cur) save(t);
			return;
		}
	}

	static void door(String key, String name, double x, double z) {
		Trace t = current;
		if (t == null || t.dead || name == null) return;
		for (JsonElement e : t.events) {
			JsonObject o = e.getAsJsonObject();
			if (DOOR.equals(str(o, "type")) && name.equalsIgnoreCase(str(o, "name"))) return;
		}
		JsonObject o = add(t, DOOR, x, z);
		if (key != null) o.addProperty("key", key);
		o.addProperty("name", name);
	}

	private static void chat(String s) {
		Trace t = current;
		MinecraftClient c = MinecraftClient.getInstance();
		if (t == null || c.player == null) return;
		Matcher m;
		if (s.contains("You died in the raid")) died(c, t);
		else if ((m = PUT_DOWN.matcher(s)).find()) {
			JsonObject d = died(c, t);
			d.addProperty("killer", m.group(1));
			d.addProperty("weapon", m.group(2));
		} else if ((m = DROPPED.matcher(s)).find()) kill(c, t, m.group(1));
		else if (s.contains("You extracted")) {
			if (!t.dead && !has(t, EXTRACT)) add(t, EXTRACT, c.player.getX(), c.player.getZ());
		} else if (s.contains("Headshot. Nothing on your head")) note(c, t, new Head(null, "full", now(), true));
	}

	private static void overlay(String s) {
		Trace t = current;
		MinecraftClient c = MinecraftClient.getInstance();
		if (t == null || c.player == null) return;
		Matcher m;
		if (s.equals("Head!")) note(c, t, new Head(null, "full", now(), false));
		else if ((m = HEAD_OUT.matcher(s)).matches()) note(c, t, new Head(m.group(2).trim(), m.group(1) == null ? "full" : m.group(1), now(), false));
		else if (s.startsWith("Your helmet cushioned a headshot")) note(c, t, new Head(null, "cushioned", now(), true));
		else if (s.startsWith("Your helmet deflected a headshot")) note(c, t, new Head(null, "deflected", now(), true));
	}

	private static void subtitle(String s) {
		Trace t = current;
		if (t == null) return;
		Matcher m = PUT_DOWN_TITLE.matcher(s);
		if (!m.matches()) return;
		JsonObject d = find(t, DEATH);
		if (d != null) {
			if (!d.has("killer")) d.addProperty("killer", m.group(1));
		} else {
			deathBy = m.group(1);
			deathByAt = now();
		}
	}

	private static void damage(EntityDamageS2CPacket d) {
		Trace t = current;
		MinecraftClient c = MinecraftClient.getInstance();
		if (t == null || t.dead || c.world == null || c.player == null) return;
		int self = c.player.getId();
		String kind = d.sourceType().getIdAsString();
		if (kind.startsWith("minecraft:")) kind = kind.substring(10);
		if (d.entityId() == self) {
			JsonObject o = add(t, HURT, c.player.getX(), c.player.getZ());
			o.addProperty("kind", kind);
			Entity cause = d.sourceCauseId() >= 0 && d.sourceCauseId() != self ? c.world.getEntityById(d.sourceCauseId()) : null;
			if (cause != null) {
				o.addProperty("source", nameOf(cause));
				if (cause instanceof PlayerEntity p) {
					o.addProperty("player", true);
					o.addProperty("weapon", weapon(p, kind));
				}
				o.addProperty("sx", r1(cause.getX()));
				o.addProperty("sz", r1(cause.getZ()));
			}
			watch(o, c.player, true, null);
			claim(t, o, true, null);
			return;
		}
		if (d.sourceCauseId() != self) return;
		Entity target = c.world.getEntityById(d.entityId());
		if (!(target instanceof LivingEntity le) || target == c.player) return;
		String name = nameOf(target);
		String w = weapon(c.player, kind);
		strikes.put(name.toLowerCase(Locale.ROOT), new Strike(w, now()));
		if (!(target instanceof PlayerEntity)) return;
		JsonObject o = add(t, HIT, c.player.getX(), c.player.getZ());
		o.addProperty("target", name);
		o.addProperty("tx", r1(target.getX()));
		o.addProperty("tz", r1(target.getZ()));
		o.addProperty("kind", kind);
		o.addProperty("weapon", w);
		watch(o, le, false, name);
		claim(t, o, false, name);
	}

	private static JsonObject died(MinecraftClient c, Trace t) {
		JsonObject d = find(t, DEATH);
		if (d != null) return d;
		t.dead = true;
		settleAll(c, t);
		d = add(t, DEATH, c.player.getX(), c.player.getZ());
		if (deathBy != null && now() - deathByAt < 5000) d.addProperty("killer", deathBy);
		else {
			for (int i = t.events.size() - 2; i >= 0; i--) {
				JsonObject o = t.events.get(i).getAsJsonObject();
				if (!HURT.equals(str(o, "type"))) continue;
				if (d.get("t").getAsLong() - o.get("t").getAsLong() <= 5000 && o.has("source")) d.addProperty("killer", str(o, "source"));
				break;
			}
		}
		deathBy = null;
		return d;
	}

	private static void kill(MinecraftClient c, Trace t, String name) {
		if (t.dead) return;
		JsonObject o = add(t, KILL, c.player.getX(), c.player.getZ());
		o.addProperty("target", name);
		LivingEntity v = named(c, name);
		if (v != null) {
			o.addProperty("tx", r1(v.getX()));
			o.addProperty("tz", r1(v.getZ()));
		}
		Strike s = strikes.get(name.toLowerCase(Locale.ROOT));
		o.addProperty("weapon", s != null && now() - s.at() <= KILL_WINDOW ? s.weapon() : weapon(c.player, "player_attack"));
		for (Pending p : pending) if (name.equalsIgnoreCase(p.name)) p.killed = true;
	}

	private static void note(MinecraftClient c, Trace t, Head h) {
		JsonObject o = recent(t, h);
		if (o != null) o.addProperty("head", h.kind());
		else heads.add(h);
	}

	private static JsonObject recent(Trace t, Head h) {
		long since = h.at() - t.start - HEAD_WINDOW;
		for (int i = t.events.size() - 1; i >= 0; i--) {
			JsonObject o = t.events.get(i).getAsJsonObject();
			if (o.get("t").getAsLong() < since) break;
			if (o.has("head") || !(h.incoming() ? HURT : HIT).equals(str(o, "type"))) continue;
			if (h.target() == null || h.target().equalsIgnoreCase(str(o, "target"))) return o;
		}
		return null;
	}

	private static void claim(Trace t, JsonObject o, boolean incoming, String target) {
		long at = t.start + o.get("t").getAsLong();
		for (Iterator<Head> it = heads.iterator(); it.hasNext();) {
			Head h = it.next();
			if (h.incoming() != incoming || at - h.at() > HEAD_WINDOW) continue;
			if (h.target() != null && !h.target().equalsIgnoreCase(target)) continue;
			o.addProperty("head", h.kind());
			it.remove();
			return;
		}
	}

	private static void expireHeads(MinecraftClient c, Trace t) {
		long now = now();
		for (Iterator<Head> it = heads.iterator(); it.hasNext();) {
			Head h = it.next();
			if (now - h.at() <= HEAD_WINDOW) continue;
			it.remove();
			if (!"deflected".equals(h.kind()) || t.dead) continue;
			JsonObject o = add(t, h.incoming() ? HURT : HIT, c.player.getX(), c.player.getZ());
			o.addProperty("t", Math.max(0, h.at() - t.start));
			o.addProperty("kind", "arrow");
			o.addProperty("head", "deflected");
			o.addProperty("amount", 0);
			if (!h.incoming()) {
				o.addProperty("target", h.target());
				o.addProperty("weapon", weapon(c.player, "arrow"));
				LivingEntity v = named(c, h.target());
				if (v != null) {
					o.addProperty("tx", r1(v.getX()));
					o.addProperty("tz", r1(v.getZ()));
				}
			}
		}
	}

	private static void watch(JsonObject o, LivingEntity e, boolean self, String name) {
		for (Iterator<Pending> it = pending.iterator(); it.hasNext();) {
			Pending p = it.next();
			if (p.id == e.getId()) { finish(p); it.remove(); }
		}
		pending.add(new Pending(o, e.getId(), self, name, hp(e)));
	}

	private static void settle(MinecraftClient c, Trace t) {
		for (Iterator<Pending> it = pending.iterator(); it.hasNext();) {
			Pending p = it.next();
			Entity e = c.world.getEntityById(p.id);
			if ((p.self && t.dead) || p.killed) p.min = 0;
			else if (e instanceof LivingEntity le) p.min = Math.min(p.min, le.isAlive() && !le.isRemoved() ? hp(le) : 0f);
			if (++p.age >= SETTLE) { finish(p); it.remove(); }
		}
	}

	private static void settleAll(MinecraftClient c, Trace t) {
		for (Pending p : pending) {
			if ((p.self && t.dead) || p.killed) p.min = 0;
			else if (c.world != null && c.world.getEntityById(p.id) instanceof LivingEntity le) p.min = Math.min(p.min, le.isAlive() ? hp(le) : 0f);
			finish(p);
		}
		pending.clear();
	}

	private static void finish(Pending p) {
		p.ev.addProperty("amount", Math.round(Math.max(0, p.before - p.min) * 100) / 100.0);
	}

	private static float hp(LivingEntity e) {
		return e.getHealth() + e.getAbsorptionAmount();
	}

	private static LivingEntity named(MinecraftClient c, String name) {
		if (c.world == null || c.player == null || name == null) return null;
		LivingEntity best = null;
		double bd = Double.MAX_VALUE;
		for (Entity e : c.world.getEntities()) {
			if (!(e instanceof LivingEntity le) || e == c.player || !name.equalsIgnoreCase(nameOf(e))) continue;
			double d = e.squaredDistanceTo(c.player);
			if (d < bd) { bd = d; best = le; }
		}
		return best;
	}

	private static String nameOf(Entity e) {
		return e.getName().getString().replaceAll("\u00a7.", "").trim();
	}

	static String weapon(LivingEntity e, String kind) {
		ItemStack main = e.getMainHandStack(), off = e.getOffHandStack();
		if ("arrow".equals(kind)) {
			ItemStack b = bow(main) ? main : bow(off) ? off : null;
			return b == null ? "Bow" : itemName(b);
		}
		if ("trident".equals(kind)) return "Trident";
		return main.isEmpty() ? "Fists" : itemName(main);
	}

	private static boolean bow(ItemStack s) {
		if (s.isEmpty()) return false;
		if (s.isOf(Items.BOW) || s.isOf(Items.CROSSBOW)) return true;
		String id = ContainerTracker.huskId(s);
		return id != null && id.endsWith("bow");
	}

	private static String itemName(ItemStack s) {
		String id = ContainerTracker.huskId(s);
		String n = id == null ? null : HuskItems.str(id, "name");
		if (n != null) return n;
		String raw = s.getName().getString().replaceAll("\u00a7.", "").trim();
		Matcher m = HUSK_KEY.matcher(raw);
		if (!m.matches()) return raw;
		n = HuskItems.str(m.group(1) + "/" + m.group(2), "name");
		if (n != null) return n;
		StringBuilder sb = new StringBuilder();
		for (String w : m.group(2).split("_")) {
			if (w.isEmpty()) continue;
			if (!sb.isEmpty()) sb.append(' ');
			sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
		}
		return sb.toString();
	}

	private static void sample(Trace t, double x, double z) {
		if (t.path.size() >= MAX_PATH) return;
		if (!Double.isNaN(t.lastX) && (x - t.lastX) * (x - t.lastX) + (z - t.lastZ) * (z - t.lastZ) < 1) return;
		t.lastX = x;
		t.lastZ = z;
		JsonArray p = new JsonArray();
		p.add(now() - t.start);
		p.add(r1(x));
		p.add(r1(z));
		t.path.add(p);
		t.dirty = true;
	}

	private static JsonObject add(Trace t, String type, double x, double z) {
		JsonObject o = new JsonObject();
		o.addProperty("t", Math.max(0, now() - t.start));
		o.addProperty("type", type);
		o.addProperty("x", r1(x));
		o.addProperty("z", r1(z));
		t.events.add(o);
		t.dirty = true;
		return o;
	}

	private static boolean has(Trace t, String type) {
		return find(t, type) != null;
	}

	private static JsonObject find(Trace t, String type) {
		for (JsonElement e : t.events) if (type.equals(str(e.getAsJsonObject(), "type"))) return e.getAsJsonObject();
		return null;
	}

	private static double[] lastPoint(Trace t) {
		if (!t.path.isEmpty()) {
			JsonArray p = t.path.get(t.path.size() - 1).getAsJsonArray();
			return new double[] { p.get(1).getAsDouble(), p.get(2).getAsDouble() };
		}
		MinecraftClient c = MinecraftClient.getInstance();
		return c.player == null ? null : new double[] { c.player.getX(), c.player.getZ() };
	}

	private static String str(JsonObject o, String k) {
		return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
	}

	private static double r1(double v) { return Math.round(v * 10.0) / 10.0; }

	private static long now() { return System.currentTimeMillis(); }

	private static Path dir() {
		return FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("raids");
	}

	private static void save(Trace t) {
		try {
			Path dir = dir();
			Files.createDirectories(dir);
			if (t.file == null) t.file = pick(dir, t);
			Path tmp = dir.resolve("." + t.file.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(t.root), StandardCharsets.UTF_8);
			Files.move(tmp, t.file, StandardCopyOption.REPLACE_EXISTING);
			index().put(t.raid, t.file);
			t.dirty = false;
		} catch (Throwable e) {
			System.err.println("[HuskUI] could not save raid overview: " + e);
		}
	}

	private static Path pick(Path dir, Trace t) {
		String base = str(t.root, "map") + "_" + str(t.root, "instance") + "_"
				+ FILE_TIME.format(Instant.ofEpochMilli(t.start).atZone(ZoneId.systemDefault()));
		for (int i = 1; ; i++) {
			Path p = dir.resolve(i == 1 ? base + ".json" : base + "_" + i + ".json");
			if (!Files.exists(p) || t.raid.equals(raidOf(p))) return p;
		}
	}

	private static String raidOf(Path p) {
		try (InputStream in = Files.newInputStream(p)) {
			Matcher m = RAID_ID.matcher(new String(in.readNBytes(512), StandardCharsets.UTF_8));
			return m.find() ? m.group(1) : null;
		} catch (Throwable e) {
			return null;
		}
	}

	private static Map<String, Path> index() {
		if (index != null) return index;
		index = new HashMap<>();
		Path dir = dir();
		if (!Files.isDirectory(dir)) return index;
		try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.json")) {
			for (Path p : ds) {
				String id = raidOf(p);
				if (id != null) index.put(id, p);
			}
		} catch (Throwable e) {
			System.err.println("[HuskUI] could not list raid overviews: " + e);
		}
		return index;
	}

	static boolean has(String raidId) {
		if (raidId == null) return false;
		Trace t = current;
		if (t != null && raidId.equals(t.raid)) return true;
		Path p = index().get(raidId);
		return p != null && Files.exists(p);
	}

	static JsonObject load(String raidId) {
		if (raidId == null) return null;
		Trace t = current;
		if (t != null && raidId.equals(t.raid)) return JsonParser.parseString(GSON.toJson(t.root)).getAsJsonObject();
		Path p = index().get(raidId);
		if (p == null) return null;
		try {
			return JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (Throwable e) {
			System.err.println("[HuskUI] could not read raid overview " + p.getFileName() + ": " + e);
			return null;
		}
	}
}
