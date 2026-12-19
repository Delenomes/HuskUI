package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.BundlePacket;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.s2c.play.EntitiesDestroyS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityEquipmentUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.EntitySpawnS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryOps;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;

import java.io.BufferedWriter;
import java.io.OutputStreamWriter;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

public final class Recorder {
	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

	private static final Set<String> SKIP = Set.of(
			"level_chunk_with_light", "light_update", "forget_level_chunk", "set_chunk_cache_center", "set_chunk_cache_radius",
			"set_simulation_distance", "chunk_batch_start", "chunk_batch_finished", "chunks_biomes", "section_blocks_update",
			"keep_alive", "ping", "pong_response", "set_time", "ticking_state", "ticking_step", "bundle_delimiter",
			"move_entity_pos", "move_entity_pos_rot", "move_entity_rot", "move_minecart_along_track", "entity_position_sync",
			"teleport_entity", "rotate_head", "set_entity_motion", "animate", "update_attributes",
			"level_particles", "block_changed_ack", "block_destruction", "award_stats",
			"commands", "update_recipes", "update_tags", "registry_data", "select_known_packs", "recipe_book_add",
			"recipe_book_remove", "recipe_book_settings", "update_advancements",
			"move_player_pos", "move_player_pos_rot", "move_player_rot", "move_player_status_only", "move_vehicle",
			"client_tick_end", "player_input", "chunk_batch_received", "accept_teleportation", "swing", "client_information");

	private static final Map<String, String[]> NAMES = Map.ofEntries(
			Map.entry("open_screen", new String[] { "syncId", "screenType", "title" }),
			Map.entry("container_set_content", new String[] { "syncId", "revision", "contents", "cursor" }),
			Map.entry("container_set_slot", new String[] { "syncId", "revision", "slot", "stack" }),
			Map.entry("container_close", new String[] { "syncId" }),
			Map.entry("system_chat", new String[] { "content", "overlay" }),
			Map.entry("set_title_text", new String[] { "text" }),
			Map.entry("set_subtitle_text", new String[] { "text" }),
			Map.entry("set_action_bar_text", new String[] { "text" }),
			Map.entry("set_health", new String[] { "health", "food", "saturation" }),
			Map.entry("damage_event", new String[] { "entityId", "sourceType", "sourceCauseId", "sourceDirectId", "sourcePosition" }),
			Map.entry("entity_event", new String[] { "entityId", "status" }),
			Map.entry("hurt_animation", new String[] { "entityId", "yaw" }),
			Map.entry("player_combat_kill", new String[] { "playerId", "message" }),
			Map.entry("player_combat_end", new String[] { "duration" }),
			Map.entry("sound", new String[] { "sound", "category", "x8", "y8", "z8", "volume", "pitch", "seed" }),
			Map.entry("sound_entity", new String[] { "sound", "category", "entityId", "volume", "pitch", "seed" }),
			Map.entry("show_dialog", new String[] { "dialog" }),
			Map.entry("container_click", new String[] { "syncId", "revision", "slot", "button", "action", "changedSlots", "cursor" }),
			Map.entry("chat_command", new String[] { "command" }),
			Map.entry("set_carried_item", new String[] { "slot" }),
			Map.entry("custom_click_action", new String[] { "id", "payload" }));

	private static volatile boolean recording;
	private static long startMs;
	private static Path file;
	private static BufferedWriter out;
	private static final ConcurrentLinkedQueue<String> pending = new ConcurrentLinkedQueue<>();
	private static final AtomicInteger count = new AtomicInteger();
	private static final Map<Integer, String> entityTypes = new ConcurrentHashMap<>();
	private static final Map<Integer, Integer> lastData = new ConcurrentHashMap<>();

	private static Object lastWorld;
	private static String lastScreen = "";
	private static double lastX = 1e9, lastY = 1e9, lastZ = 1e9;
	private static int tick;
	private static final Map<Integer, double[]> lastMob = new java.util.HashMap<>();
	private static String lastPlayers = "";
	private static int markers;

	private Recorder() {}

	static boolean isRecording() { return recording; }
	static int eventCount() { return count.get(); }
	static long elapsedMs() { return recording ? System.currentTimeMillis() - startMs : 0; }

	static synchronized boolean start() {
		if (recording) return true;
		try {
			Path dir = FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("debug");
			Files.createDirectories(dir);
			file = dir.resolve("rec-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".jsonl.gz");
			out = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(file), 1 << 16, true), StandardCharsets.UTF_8));
			pending.clear();
			count.set(0);
			entityTypes.clear();
			lastData.clear();
			lastWorld = null;
			lastScreen = "";
			lastX = lastY = lastZ = 1e9;
			tick = 0;
			lastMob.clear();
			lastPlayers = "";
			markers = 0;
			startMs = System.currentTimeMillis();
			MinecraftClient c = MinecraftClient.getInstance();
			JsonObject meta = line("meta", "client");
			meta.addProperty("modVersion", version("huskui"));
			meta.addProperty("minecraft", version("minecraft"));
			meta.addProperty("startedAt", LocalDateTime.now().toString());
			meta.addProperty("server", c.getCurrentServerEntry() == null ? "?" : c.getCurrentServerEntry().address);
			meta.addProperty("player", c.player == null ? "?" : c.player.getName().getString());
			meta.addProperty("selfId", c.player == null ? -1 : c.player.getId());
			meta.addProperty("entityMovement", Tracking.recordMovement());
			out.write(GSON.toJson(meta));
			out.newLine();
			recording = true;
			return true;
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not start recording: " + t);
			close();
			return false;
		}
	}

	static synchronized Path saveAndStop() {
		if (!recording) return null;
		recording = false;
		Path f = file;
		try {
			drain();
			JsonObject end = line("end", "client");
			end.addProperty("savedAt", LocalDateTime.now().toString());
			end.addProperty("lines", count.get());
			out.write(GSON.toJson(end));
			out.newLine();
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not finish recording: " + t);
		}
		close();
		return f;
	}

	static void autosave() {
		if (recording) saveAndStop();
	}

	private static void close() {
		try { if (out != null) out.close(); } catch (Throwable ignored) {}
		out = null;
	}

	public static void incoming(Packet<?> packet) {
		if (!recording || packet == null) return;
		try {
			if (packet instanceof BundlePacket<?> bundle) {
				for (Packet<?> p : bundle.getPackets()) record("in", p, true);
			} else record("in", packet, false);
		} catch (Throwable t) {
			System.err.println("[HuskUI] recorder error: " + t);
		}
	}

	public static void outgoing(Packet<?> packet) {
		if (!recording || packet == null) return;
		try {
			record("out", packet, false);
		} catch (Throwable t) {
			System.err.println("[HuskUI] recorder error: " + t);
		}
	}

	private static void record(String dir, Packet<?> packet, boolean bundled) {
		String type;
		try { type = packet.getPacketType().id().getPath(); } catch (Throwable t) { type = packet.getClass().getSimpleName(); }
		if (SKIP.contains(type)) return;
		JsonObject o = line(type, dir);
		if (bundled) o.addProperty("bundled", true);
		RegistryOps<JsonElement> ops = ops();
		JsonElement data = convert(type, packet, ops);
		if (data == null) return;
		o.add("data", data);
		pending.add(GSON.toJson(o));
	}

	private static JsonElement convert(String type, Packet<?> packet, RegistryOps<JsonElement> ops) {
		if (packet instanceof EntitySpawnS2CPacket p) {
			String et = Registries.ENTITY_TYPE.getId(p.getEntityType()).toString();
			entityTypes.put(p.getEntityId(), et);
			lastData.remove(p.getEntityId());
			JsonObject o = new JsonObject();
			o.addProperty("entityId", p.getEntityId());
			o.addProperty("uuid", String.valueOf(p.getUuid()));
			o.addProperty("entityType", et);
			o.addProperty("pos", round(p.getX()) + " " + round(p.getY()) + " " + round(p.getZ()));
			o.add("fields", generic(packet, ops, null));
			return o;
		}
		if (packet instanceof EntityTrackerUpdateS2CPacket p) {
			JsonObject values = new JsonObject();
			for (var e : p.trackedValues()) values.add(String.valueOf(e.id()), walk(e.value(), ops));
			int h = values.toString().hashCode();
			Integer old = lastData.put(p.id(), h);
			if (old != null && old == h) return null;
			JsonObject o = new JsonObject();
			o.addProperty("entityId", p.id());
			o.addProperty("entityType", entityTypes.getOrDefault(p.id(), "?"));
			o.add("values", values);
			return o;
		}
		if (packet instanceof EntityEquipmentUpdateS2CPacket p) {
			JsonObject o = new JsonObject();
			o.addProperty("entityId", p.getEntityId());
			o.addProperty("entityType", entityTypes.getOrDefault(p.getEntityId(), "?"));
			JsonObject slots = new JsonObject();
			for (var pair : p.getEquipmentList()) slots.add(pair.getFirst().asString(), walk(pair.getSecond(), ops));
			o.add("equipment", slots);
			return o;
		}
		if (packet instanceof EntitiesDestroyS2CPacket p) {
			JsonArray a = new JsonArray();
			for (int id : p.getEntityIds()) {
				JsonObject e = new JsonObject();
				e.addProperty("entityId", id);
				e.addProperty("entityType", entityTypes.getOrDefault(id, "?"));
				a.add(e);
				entityTypes.remove(id);
				lastData.remove(id);
			}
			return a;
		}
		return generic(packet, ops, NAMES.get(type));
	}

	private static JsonObject generic(Object packet, RegistryOps<JsonElement> ops, String[] names) {
		JsonObject o = new JsonObject();
		Field[] fields = DialogCapture.fields(packet.getClass());
		boolean named = names != null && names.length == fields.length;
		Map<Object, Boolean> seen = new IdentityHashMap<>();
		int[] budget = { 6000 };
		for (int i = 0; i < fields.length; i++) {
			String key = named ? names[i] : fields[i].getName();
			try {
				Object v = fields[i].get(packet);
				if (v == null) continue;
				o.add(key, DialogCapture.walk(v, ops, 0, seen, budget));
			} catch (Throwable t) {
				o.addProperty(key, "<" + t + ">");
			}
		}
		return o;
	}

	private static JsonElement walk(Object v, RegistryOps<JsonElement> ops) {
		return DialogCapture.walk(v, ops, 0, new IdentityHashMap<>(), new int[] { 2000 });
	}

	private static RegistryOps<JsonElement> ops() {
		try {
			ClientPlayNetworkHandler nh = MinecraftClient.getInstance().getNetworkHandler();
			return nh == null ? null : RegistryOps.of(JsonOps.INSTANCE, nh.getRegistryManager());
		} catch (Throwable t) {
			return null;
		}
	}

	static void search(MinecraftClient client, UUID entity, BlockPos block) {
		if (!recording || client.world == null) return;
		try {
			JsonObject e = line("search", "client");
			e.addProperty("title", client.currentScreen == null ? "" : client.currentScreen.getTitle().getString());
			if (block != null) {
				e.addProperty("block", Registries.BLOCK.getId(client.world.getBlockState(block).getBlock()).toString());
				e.addProperty("pos", block.getX() + " " + block.getY() + " " + block.getZ());
			} else if (entity != null) {
				for (Entity en : client.world.getEntities()) {
					if (!en.getUuid().equals(entity)) continue;
					e.addProperty("entityId", en.getId());
					e.addProperty("entityType", Registries.ENTITY_TYPE.getId(en.getType()).toString());
					e.addProperty("pos", round(en.getX()) + " " + round(en.getY()) + " " + round(en.getZ()));
					break;
				}
			}
			pending.add(GSON.toJson(e));
		} catch (Throwable ignored) {}
	}

	static void tick(MinecraftClient client) {
		if (!recording) return;
		try {
			tick++;
			String screen = client.currentScreen == null ? "" : client.currentScreen.getClass().getName() + " | " + client.currentScreen.getTitle().getString();
			if (!screen.equals(lastScreen)) {
				lastScreen = screen;
				JsonObject e = line("screen", "client");
				e.addProperty("screen", screen);
				pending.add(GSON.toJson(e));
			}
			if (client.world != null && client.player != null) {
				if (client.world != lastWorld) {
					lastWorld = client.world;
					JsonObject e = line("world", "client");
					e.addProperty("dimension", client.world.getRegistryKey().getValue().toString());
					e.addProperty("selfId", client.player.getId());
					e.addProperty("selfName", client.player.getName().getString());
					pending.add(GSON.toJson(e));
					lastX = lastY = lastZ = 1e9;
				}
				if (tick % 20 == 0) {
					double x = client.player.getX(), y = client.player.getY(), z = client.player.getZ();
					if (Math.abs(x - lastX) + Math.abs(y - lastY) + Math.abs(z - lastZ) >= 0.5) {
						lastX = x; lastY = y; lastZ = z;
						JsonObject e = line("pos", "client");
						e.addProperty("pos", round(x) + " " + round(y) + " " + round(z));
						e.addProperty("yaw", round(client.player.getYaw()));
						pending.add(GSON.toJson(e));
					}
				}
			}
			if (tick % 4 == 0 && client.world != null && Tracking.recordMovement()) mobs(client);
			if (tick % 10 == 0 && client.world != null && client.player != null) players(client);
			synchronized (Recorder.class) {
				drain();
				if (tick % 20 == 0 && out != null) out.flush();
			}
		} catch (Throwable t) {
			System.err.println("[HuskUI] recorder error: " + t);
		}
	}

	static void register() {
		AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
			if (recording && player == MinecraftClient.getInstance().player) attack(player, entity);
			return ActionResult.PASS;
		});
		UseItemCallback.EVENT.register((player, world, hand) -> {
			if (recording && player == MinecraftClient.getInstance().player) use(player, hand);
			return ActionResult.PASS;
		});
	}

	private static void attack(PlayerEntity player, Entity target) {
		try {
			JsonObject e = line("attack", "client");
			e.addProperty("targetId", target.getId());
			e.addProperty("targetType", Registries.ENTITY_TYPE.getId(target.getType()).toString());
			e.addProperty("targetName", target.getName().getString());
			if (target instanceof LivingEntity le) e.addProperty("targetHealth", round(le.getHealth()));
			e.addProperty("targetPos", round(target.getX()) + " " + round(target.getY()) + " " + round(target.getZ()));
			e.addProperty("selfPos", round(player.getX()) + " " + round(player.getY()) + " " + round(player.getZ()));
			e.addProperty("distance", round(player.distanceTo(target)));
			e.add("held", walk(player.getMainHandStack(), ops()));
			pending.add(GSON.toJson(e));
		} catch (Throwable ignored) {}
	}

	private static void use(PlayerEntity player, Hand hand) {
		try {
			MinecraftClient c = MinecraftClient.getInstance();
			JsonObject e = line("use_item", "client");
			e.addProperty("hand", hand.name());
			e.addProperty("selfPos", round(player.getX()) + " " + round(player.getY()) + " " + round(player.getZ()));
			e.addProperty("yaw", round(player.getYaw()));
			e.addProperty("pitch", round(player.getPitch()));
			if (c.targetedEntity != null) {
				e.addProperty("aimedId", c.targetedEntity.getId());
				e.addProperty("aimedName", c.targetedEntity.getName().getString());
			}
			e.add("held", walk(player.getStackInHand(hand), ops()));
			pending.add(GSON.toJson(e));
		} catch (Throwable ignored) {}
	}

	static int mark(MinecraftClient client) {
		if (!recording || client.player == null) return 0;
		markers++;
		JsonObject e = line("marker", "client");
		e.addProperty("n", markers);
		e.addProperty("selfPos", round(client.player.getX()) + " " + round(client.player.getY()) + " " + round(client.player.getZ()));
		e.addProperty("health", round(client.player.getHealth()));
		pending.add(GSON.toJson(e));
		client.player.sendMessage(Text.literal("Recording marker " + markers), true);
		return markers;
	}

	private static void players(MinecraftClient client) {
		JsonArray a = new JsonArray();
		for (PlayerEntity p : client.world.getPlayers()) {
			if (p == client.player || p.squaredDistanceTo(client.player) > 64 * 64) continue;
			ItemStack held = p.getMainHandStack();
			JsonArray r = new JsonArray();
			r.add(p.getId());
			r.add(p.getName().getString());
			r.add(round(p.getX())); r.add(round(p.getY())); r.add(round(p.getZ()));
			r.add(round(p.getHealth()));
			r.add(held.isEmpty() ? "" : Registries.ITEM.getId(held.getItem()).toString());
			r.add(held.isEmpty() ? "" : held.getName().getString());
			a.add(r);
		}
		String s = a.toString();
		if (s.equals(lastPlayers)) return;
		lastPlayers = s;
		JsonObject e = line("players", "client");
		e.add("p", a);
		pending.add(GSON.toJson(e));
	}

	private static void mobs(MinecraftClient client) {
		JsonArray moved = new JsonArray();
		java.util.Set<Integer> present = new java.util.HashSet<>();
		for (Entity en : client.world.getEntities()) {
			if (!(en instanceof LivingEntity) || en instanceof PlayerEntity || en instanceof ArmorStandEntity) continue;
			int id = en.getId();
			present.add(id);
			double x = en.getX(), y = en.getY(), z = en.getZ();
			double[] last = lastMob.get(id);
			if (last != null && Math.abs(x - last[0]) + Math.abs(y - last[1]) + Math.abs(z - last[2]) < 0.1) continue;
			lastMob.put(id, new double[] { x, y, z });
			JsonArray a = new JsonArray();
			a.add(id); a.add(round(x)); a.add(round(y)); a.add(round(z)); a.add(Math.round(en.getYaw()));
			moved.add(a);
		}
		lastMob.keySet().retainAll(present);
		if (moved.isEmpty()) return;
		JsonObject e = line("mob_pos", "client");
		e.add("p", moved);
		pending.add(GSON.toJson(e));
	}

	private static void drain() throws java.io.IOException {
		if (out == null) return;
		String s;
		while ((s = pending.poll()) != null) {
			out.write(s);
			out.newLine();
			count.incrementAndGet();
		}
	}

	private static JsonObject line(String type, String dir) {
		JsonObject o = new JsonObject();
		o.addProperty("ms", System.currentTimeMillis() - startMs);
		o.addProperty("dir", dir);
		o.addProperty("type", type);
		return o;
	}

	private static String version(String mod) {
		return FabricLoader.getInstance().getModContainer(mod).map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
	}

	private static double round(double v) { return Math.round(v * 100.0) / 100.0; }
}
