package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Element;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.RegistryOps;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;

final class DialogCapture {
	private static final int KEEP = 30;
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final Deque<JsonObject> recent = new ArrayDeque<>();
	private static Screen lastScreen;
	private static int settle;

	private DialogCapture() {}

	static void tick(MinecraftClient c) {
		try {
			Screen s = c.currentScreen;
			if (s != lastScreen) { lastScreen = s; settle = 0; }
			if (s == null || c.world == null || !interesting(s)) return;
			if (++settle == 3 || settle % 20 == 0) record(c, s);
		} catch (Throwable t) {
			System.err.println("[HuskUI] dialog capture error: " + t);
		}
	}

	private static boolean interesting(Screen s) {
		if (s instanceof HandledScreen<?> || s instanceof ChatScreen || s instanceof GameMenuScreen) return false;
		return !s.getClass().getName().startsWith("dev.delenomes.");
	}

	private static void record(MinecraftClient c, Screen s) {
		RegistryOps<JsonElement> ops = c.world == null ? null : RegistryOps.of(JsonOps.INSTANCE, c.world.getRegistryManager());
		JsonObject o = new JsonObject();
		o.addProperty("at", LocalDateTime.now().toString());
		o.addProperty("screenClass", s.getClass().getName());
		o.addProperty("title", s.getTitle().getString());
		o.add("titleJson", text(ops, s.getTitle()));
		o.addProperty("size", s.width + "x" + s.height);
		Map<Object, Boolean> seen = new IdentityHashMap<>();
		int[] budget = { 20000 };
		o.add("screenFields", objectFields(s, ops, Screen.class, 0, seen, budget));
		JsonArray widgets = new JsonArray();
		for (Element e : s.children()) widgets.add(walk(e, ops, 0, seen, budget));
		o.add("widgets", widgets);

		if (!recent.isEmpty() && recent.peekLast().has("_id") && recent.peekLast().get("_id").getAsInt() == System.identityHashCode(s)) recent.pollLast();
		o.addProperty("_id", System.identityHashCode(s));
		recent.addLast(o);
		while (recent.size() > KEEP) recent.pollFirst();
	}

	private static final int MAX_DEPTH = 9;

	private static boolean skip(Object v) {
		if (v instanceof MinecraftClient || v instanceof Screen || v instanceof Class<?> || v instanceof Thread) return true;
		String n = v.getClass().getName();
		return n.startsWith("java.lang.ref") || n.startsWith("java.util.concurrent") || n.startsWith("sun.")
				|| n.startsWith("jdk.") || n.contains("Renderer") || n.contains("Texture") || n.contains("Sound")
				|| n.startsWith("com.google.common.cache") || n.startsWith("it.unimi") && !(v instanceof Iterable<?>)
				|| v instanceof net.minecraft.world.World || v instanceof net.minecraft.entity.Entity;
	}

	static JsonElement walk(Object v, RegistryOps<JsonElement> ops, int depth, Map<Object, Boolean> seen, int[] budget) {
		if (v == null) return com.google.gson.JsonNull.INSTANCE;
		if (--budget[0] < 0) return new com.google.gson.JsonPrimitive("...");
		JsonElement known = known(v, ops, depth, seen, budget);
		if (known != null) return known;
		if (v instanceof String str) return new com.google.gson.JsonPrimitive(str);
		if (v instanceof Number num) return new com.google.gson.JsonPrimitive(num);
		if (v instanceof Boolean bo) return new com.google.gson.JsonPrimitive(bo);
		if (v instanceof Character ch) return new com.google.gson.JsonPrimitive(ch);
		if (v instanceof Enum<?> en) return new com.google.gson.JsonPrimitive(en.name());
		if (v instanceof net.minecraft.util.Identifier id) return new com.google.gson.JsonPrimitive(id.toString());
		if (v instanceof ItemStack st) {
			if (st.isEmpty()) return new com.google.gson.JsonPrimitive("empty stack");
			JsonElement e = ops == null ? null : ItemStack.CODEC.encodeStart(ops, st).result().orElse(null);
			return e != null ? e : new com.google.gson.JsonPrimitive(st.toString());
		}
		if (v instanceof net.minecraft.text.Text t) {
			JsonObject o = new JsonObject();
			o.addProperty("string", t.getString());
			JsonElement j = text(ops, t);
			if (j != null) o.add("json", j);
			return o;
		}
		if (skip(v) || depth > MAX_DEPTH) return new com.google.gson.JsonPrimitive("<" + v.getClass().getName() + ">");
		if (seen.put(v, true) != null) return new com.google.gson.JsonPrimitive("<seen " + v.getClass().getName() + ">");
		if (v instanceof java.util.Optional<?> opt) return opt.isPresent() ? walk(opt.get(), ops, depth + 1, seen, budget) : com.google.gson.JsonNull.INSTANCE;
		if (v instanceof Map<?, ?> m) {
			JsonObject o = new JsonObject();
			int i = 0;
			for (Map.Entry<?, ?> e : m.entrySet()) { if (i++ >= 128) break; o.add(String.valueOf(e.getKey()), walk(e.getValue(), ops, depth + 1, seen, budget)); }
			return o;
		}
		if (v instanceof Iterable<?> it && !(v instanceof Element)) {
			JsonArray a = new JsonArray();
			int i = 0;
			for (Object x : it) { if (i++ >= 256) break; a.add(walk(x, ops, depth + 1, seen, budget)); }
			return a;
		}
		if (v.getClass().isArray()) {
			JsonArray a = new JsonArray();
			int n = Math.min(256, java.lang.reflect.Array.getLength(v));
			for (int i = 0; i < n; i++) a.add(walk(java.lang.reflect.Array.get(v, i), ops, depth + 1, seen, budget));
			return a;
		}
		JsonObject o = new JsonObject();
		o.addProperty("class", v.getClass().getName());
		if (ops != null && !(v instanceof Element)) {
			for (Class<?> k = v.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
				JsonElement e = tryCodecs(k, v, ops);
				for (Class<?> i : k.getInterfaces()) if (e == null) e = tryCodecs(i, v, ops);
				if (e != null) { o.add("encoded", e); break; }
			}
		}
		if (v instanceof ClickableWidget cw) {
			o.addProperty("x", cw.getX());
			o.addProperty("y", cw.getY());
			o.addProperty("w", cw.getWidth());
			o.addProperty("h", cw.getHeight());
			o.addProperty("text", cw.getMessage().getString());
		}
		o.add("fields", objectFields(v, ops, Object.class, depth, seen, budget));
		if (v instanceof net.minecraft.client.gui.ParentElement pe) {
			JsonArray kids = new JsonArray();
			try { for (Element e : pe.children()) kids.add(walk(e, ops, depth + 1, seen, budget)); } catch (Throwable ignored) {}
			if (!kids.isEmpty()) o.add("children", kids);
		}
		return o;
	}

	private static JsonElement known(Object v, RegistryOps<JsonElement> ops, int depth, Map<Object, Boolean> seen, int[] budget) {
		try {
			if (v instanceof byte[] b) return new com.google.gson.JsonPrimitive("base64(" + b.length + "):" + java.util.Base64.getEncoder().encodeToString(b));
			if (v instanceof java.util.UUID u) return new com.google.gson.JsonPrimitive(u.toString());
			if (v instanceof net.minecraft.util.math.BlockPos p) return new com.google.gson.JsonPrimitive(p.getX() + " " + p.getY() + " " + p.getZ());
			if (v instanceof net.minecraft.util.math.Vec3d p) return new com.google.gson.JsonPrimitive(p.x + " " + p.y + " " + p.z);
			if (v instanceof net.minecraft.block.BlockState bs) return new com.google.gson.JsonPrimitive(bs.toString());
			if (v instanceof net.minecraft.item.Item it) return new com.google.gson.JsonPrimitive(net.minecraft.registry.Registries.ITEM.getId(it).toString());
			if (v instanceof net.minecraft.block.Block bl) return new com.google.gson.JsonPrimitive(net.minecraft.registry.Registries.BLOCK.getId(bl).toString());
			if (v instanceof net.minecraft.entity.EntityType<?> et) return new com.google.gson.JsonPrimitive(net.minecraft.registry.Registries.ENTITY_TYPE.getId(et).toString());
			if (v instanceof net.minecraft.screen.ScreenHandlerType<?> st) return new com.google.gson.JsonPrimitive(String.valueOf(net.minecraft.registry.Registries.SCREEN_HANDLER.getId(st)));
			if (v instanceof net.minecraft.registry.RegistryKey<?> rk) return new com.google.gson.JsonPrimitive(rk.getValue().toString());
			if (v instanceof net.minecraft.registry.entry.RegistryEntry<?> re) {
				if (re.getKey().isPresent()) return new com.google.gson.JsonPrimitive(re.getKey().get().getValue().toString());
				return walk(re.value(), ops, depth + 1, seen, budget);
			}
		} catch (Throwable ignored) {}
		return null;
	}

	private static final ClassValue<Field[]> FIELDS = new ClassValue<>() {
		@Override protected Field[] computeValue(Class<?> type) {
			java.util.List<Field> out = new java.util.ArrayList<>();
			for (Class<?> k = type; k != null && k != Object.class; k = k.getSuperclass())
				for (Field f : k.getDeclaredFields()) {
					if (Modifier.isStatic(f.getModifiers())) continue;
					try { f.setAccessible(true); out.add(f); } catch (Throwable ignored) {}
				}
			return out.toArray(new Field[0]);
		}
	};

	static Field[] fields(Class<?> type) { return FIELDS.get(type); }

	private static JsonObject objectFields(Object obj, RegistryOps<JsonElement> ops, Class<?> stopAt, int depth, Map<Object, Boolean> seen, int[] budget) {
		JsonObject out = new JsonObject();
		for (Field f : FIELDS.get(obj.getClass())) {
			Class<?> k = f.getDeclaringClass();
			if (stopAt != Object.class && k.isAssignableFrom(stopAt)) continue;
			Object v;
			try { v = f.get(obj); } catch (Throwable t) { continue; }
			if (v == null) continue;
			String key = k.getSimpleName() + "#" + f.getName();
			try { out.add(key, walk(v, ops, depth + 1, seen, budget)); } catch (Throwable t) { out.addProperty(key, "<" + t + ">"); }
		}
		return out;
	}

	private static final ClassValue<Field[]> CODECS = new ClassValue<>() {
		@Override protected Field[] computeValue(Class<?> type) {
			java.util.List<Field> out = new java.util.ArrayList<>();
			for (Field f : type.getDeclaredFields()) {
				if (!Modifier.isStatic(f.getModifiers()) || !Codec.class.isAssignableFrom(f.getType())) continue;
				try { f.setAccessible(true); out.add(f); } catch (Throwable ignored) {}
			}
			return out.toArray(new Field[0]);
		}
	};

	@SuppressWarnings("unchecked")
	private static JsonElement tryCodecs(Class<?> k, Object v, RegistryOps<JsonElement> ops) {
		for (Field f : CODECS.get(k)) {
			try {
				Codec<Object> codec = (Codec<Object>) f.get(null);
				if (codec == null) continue;
				JsonElement e = codec.encodeStart(ops, v).result().orElse(null);
				if (e != null) return e;
			} catch (Throwable ignored) {}
		}
		return null;
	}

	private static JsonElement text(RegistryOps<JsonElement> ops, net.minecraft.text.Text t) {
		if (ops == null || t == null) return null;
		try { return net.minecraft.text.TextCodecs.CODEC.encodeStart(ops, t).result().orElse(null); } catch (Throwable e) { return null; }
	}

	static int count() { return recent.size(); }

	static Path save() {
		try {
			JsonObject root = new JsonObject();
			root.addProperty("modVersion", FabricLoader.getInstance().getModContainer("huskui")
					.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?"));
			root.addProperty("savedAt", LocalDateTime.now().toString());
			JsonArray list = new JsonArray();
			for (JsonObject o : recent) list.add(o);
			root.add("dialogs", list);
			Path dir = FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("debug");
			Files.createDirectories(dir);
			Path f = dir.resolve("dialog-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".json");
			Files.writeString(f, GSON.toJson(root), StandardCharsets.UTF_8);
			return f;
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not save dialog capture: " + t);
			return null;
		}
	}
}
