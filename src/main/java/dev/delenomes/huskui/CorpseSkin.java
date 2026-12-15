package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;

import java.lang.reflect.Method;
import java.util.Collection;

final class CorpseSkin {
	record Skin(String name, String textures) {}

	private CorpseSkin() {}

	static Skin find(MinecraftClient c, HitResult hit) {
		try {
			if (c.world == null || c.player == null) return null;
			PlayerEntity p = null;
			if (hit instanceof EntityHitResult eh && eh.getEntity() instanceof PlayerEntity pe && pe != c.player) p = pe;
			if (p == null) {
				Vec3d at = hit != null ? hit.getPos() : c.player.getEyePos();
				double best = 36;
				for (Entity e : c.world.getEntities()) {
					if (!(e instanceof PlayerEntity pe) || pe == c.player) continue;
					double d = pe.getEyePos().squaredDistanceTo(at);
					double d2 = new Vec3d(pe.getX(), pe.getY(), pe.getZ()).squaredDistanceTo(at);
					if (Math.min(d, d2) < best) { best = Math.min(d, d2); p = pe; }
				}
			}
			if (p == null) return null;
			Object profile = p.getGameProfile();
			String name = str(call(profile, "name", "getName"));
			String tex = null;
			Object props = call(profile, "properties", "getProperties");
			Object list = props == null ? null : call1(props, "get", "textures");
			if (list instanceof Collection<?> col) {
				for (Object prop : col) { tex = str(call(prop, "value", "getValue")); if (tex != null) break; }
			}
			return new Skin(name, tex);
		} catch (Throwable t) {
			return null;
		}
	}

	private static Object call(Object o, String... names) {
		if (o == null) return null;
		for (String n : names) {
			try { Method m = o.getClass().getMethod(n); return m.invoke(o); } catch (Throwable ignored) {}
		}
		return null;
	}

	private static Object call1(Object o, String name, Object arg) {
		for (Method m : o.getClass().getMethods()) {
			if (!m.getName().equals(name) || m.getParameterCount() != 1) continue;
			try { return m.invoke(o, arg); } catch (Throwable ignored) {}
		}
		return null;
	}

	private static String str(Object o) { return o instanceof String s && !s.isEmpty() ? s : null; }

	static com.google.gson.JsonObject headJson(String name, String textures) {
		com.google.gson.JsonObject prof = new com.google.gson.JsonObject();
		if (name != null && name.matches("[A-Za-z0-9_]{1,16}")) prof.addProperty("name", name);
		if (textures != null) {
			com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
			com.google.gson.JsonObject t = new com.google.gson.JsonObject();
			t.addProperty("name", "textures");
			t.addProperty("value", textures);
			arr.add(t);
			prof.add("properties", arr);
		}
		com.google.gson.JsonObject comps = new com.google.gson.JsonObject();
		if (prof.size() > 0) comps.add("minecraft:profile", prof);
		com.google.gson.JsonObject o = new com.google.gson.JsonObject();
		o.addProperty("id", "minecraft:player_head");
		o.addProperty("count", 1);
		o.add("components", comps);
		return o;
	}
}
