package dev.delenomes.huskui;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.block.entity.SignText;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemDisplayContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.AffineTransformation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RotationPropertyHelper;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

final class SpotGhosts {
	private static final Map<Long, Entity> ghosts = new HashMap<>();
	private static final Map<Long, String> used = new HashMap<>();
	private static final Set<Long> signs = new HashSet<>();
	private static final List<Puff> puffs = new ArrayList<>();
	private static final Random RNG = new Random();
	private static final int PUFF_TICKS = 24, SIGN_WIDTH = 90;
	private static ClientWorld lastWorld;
	private static int nextId = -3_000_000, tickN;
	private static boolean warned;
	private static Object warnedRaid;

	private SpotGhosts() {}

	private static final class Puff {
		final double x, y, z;
		int left = PUFF_TICKS;
		Puff(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
	}

	static void tick(MinecraftClient client) {
		try {
			if (client.world != lastWorld) { puffs.clear(); signs.clear(); }
			smoke(client.world);
			run(client);
		} catch (Throwable t) {
			if (!warned) { warned = true; System.err.println("[HuskUI] spot ghosts error: " + t); }
		}
	}

	private static void run(MinecraftClient client) {
		ClientWorld w = client.world;
		if (w != lastWorld) { ghosts.clear(); used.clear(); lastWorld = w; }
		if (!Tracking.spotIndicators()) { removeAll(w); clearSigns(w); return; }
		if (w == null || client.player == null || Tracking.nothingTracked() || !HuskGate.display()) { removeAll(w); return; }
		if ((++tickN & 1) == 1) return;

		double range = Math.min(Tracking.range(), client.options.getViewDistance().getValue() * 16.0);
		double r2 = range * range;
		double px = client.player.getX(), py = client.player.getY(), pz = client.player.getZ();
		Set<Long> keep = new HashSet<>();
		for (Map.Entry<Long, ContainerSpots.Spot> en : Minimap.pendingSpots()) {
			ContainerSpots.Spot sp = en.getValue();
			if (!sp.tracked || sp.kind == ContainerSpots.CART) continue;
			if (sp.revealed || sp.done) continue;
			double dx = sp.x - px, dy = sp.y - py, dz = sp.z - pz;
			if (dx * dx + dy * dy + dz * dz > r2) continue;
			keep.add(en.getKey());
			if (sp.kind == ContainerSpots.FURNITURE && ghosts.containsKey(en.getKey()) && !state(sp).equals(used.get(en.getKey()))) drop(w, en.getKey());
			if (!ghosts.containsKey(en.getKey())) {
				Entity g = sp.kind == ContainerSpots.FURNITURE ? spawnFurniture(w, sp) : spawnBlock(w, sp);
				if (g != null) { ghosts.put(en.getKey(), g); if (sp.kind == ContainerSpots.FURNITURE) used.put(en.getKey(), state(sp)); }
			}
		}
		for (Iterator<Map.Entry<Long, Entity>> it = ghosts.entrySet().iterator(); it.hasNext(); ) {
			Map.Entry<Long, Entity> g = it.next();
			if (keep.contains(g.getKey())) continue;
			w.removeEntity(g.getValue().getId(), Entity.RemovalReason.DISCARDED);
			used.remove(g.getKey());
			it.remove();
		}
	}

	private static String state(ContainerSpots.Spot sp) { return sp.bestSig + "|" + sp.yaw + "|" + sp.pitch; }

	static void drop(ClientWorld w, long key) {
		used.remove(key);
		Entity g = ghosts.remove(key);
		if (g != null && w != null) w.removeEntity(g.getId(), Entity.RemovalReason.DISCARDED);
	}

	static void vanish(MinecraftClient client, long key, ContainerSpots.Spot sp, String name) {
		ClientWorld w = client.world;
		used.remove(key);
		Entity g = ghosts.remove(key);
		if (g == null || w == null) return;
		w.removeEntity(g.getId(), Entity.RemovalReason.DISCARDED);
		double cx, cy, cz;
		if (sp.kind == ContainerSpots.FURNITURE) { cx = sp.x; cy = sp.y + 0.5; cz = sp.z; }
		else { BlockPos b = BlockPos.ofFloored(sp.x, sp.y, sp.z); cx = b.getX() + 0.5; cy = b.getY() + 0.5; cz = b.getZ() + 0.5; }
		for (int i = 0; i < 4; i++) particle(w, ParticleTypes.LARGE_SMOKE, cx, cy, cz, 0.35, 0.03);
		for (int i = 0; i < 12; i++) particle(w, ParticleTypes.SMOKE, cx, cy, cz, 0.45, 0.05);
		puffs.add(new Puff(cx, cy, cz));
		boolean placed = false;
		try {
			placed = placeSign(client, w, sp, name);
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not place the sign of a vanished fake container: " + t);
		}
		if (placed) signNotice(client);
	}

	private static void signNotice(MinecraftClient client) {
		if (client.player == null) return;
		client.player.sendMessage(Text.literal("Sign placed at empty container spot"), true);
		Object raid = RaidSession.current() != null ? RaidSession.current() : client.world;
		if (!Tracking.emptySpotWarning() || raid == warnedRaid) return;
		warnedRaid = raid;
		client.player.sendMessage(Text.literal("[HuskUI]").formatted(Formatting.GOLD)
				.append(Text.literal(" \u00BB ").formatted(Formatting.DARK_GRAY))
				.append(Text.literal("Potential container spot ended up being empty. The container was replaced with a sign to indicate the spot container could have spawned at.").formatted(Formatting.WHITE))
				.append(Text.literal("\nDisable this warning in settings.").formatted(Formatting.GRAY)), false);
	}

	static boolean isFakeSign(long blockKey) { return !signs.isEmpty() && signs.contains(blockKey); }

	private static void smoke(ClientWorld w) {
		if (puffs.isEmpty()) return;
		if (w == null) { puffs.clear(); return; }
		for (Iterator<Puff> it = puffs.iterator(); it.hasNext(); ) {
			Puff p = it.next();
			for (int i = 0; i < 2; i++) particle(w, ParticleTypes.SMOKE, p.x, p.y, p.z, 0.4, 0.04);
			if (--p.left <= 0) it.remove();
		}
	}

	private static void particle(ClientWorld w, ParticleEffect type, double x, double y, double z, double spread, double rise) {
		w.addImportantParticleClient(type, x + (RNG.nextDouble() - 0.5) * 2 * spread, y + (RNG.nextDouble() - 0.5) * spread,
				z + (RNG.nextDouble() - 0.5) * 2 * spread, 0, rise * (0.5 + RNG.nextDouble()), 0);
	}

	private static boolean placeSign(MinecraftClient client, ClientWorld w, ContainerSpots.Spot sp, String name) {
		if (name == null || name.isBlank()) return false;
		BlockPos o = BlockPos.ofFloored(sp.x, sp.y, sp.z), best = null;
		double bd = Double.MAX_VALUE;
		int bdy = 0;
		for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
			BlockPos p = o.add(dx, dy, dz);
			if (!w.getBlockState(p).isAir()) continue;
			double ex = p.getX() + 0.5 - sp.x, ey = p.getY() + 0.5 - sp.y, ez = p.getZ() + 0.5 - sp.z, d = ex * ex + ey * ey + ez * ez;
			if (best == null || d < bd - 1e-6 || (d < bd + 1e-6 && dy > bdy)) { best = p; bd = d; bdy = dy; }
		}
		if (best == null) return false;
		float yaw = client.player != null ? client.player.getYaw() : 0f;
		BlockState st = Blocks.OAK_SIGN.getDefaultState().with(Properties.ROTATION, RotationPropertyHelper.fromYaw(yaw + 180f));
		w.setBlockState(best, st, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
		BlockEntity be = w.getBlockEntity(best);
		SignBlockEntity sign;
		if (be instanceof SignBlockEntity s) sign = s;
		else {
			sign = new SignBlockEntity(best, st);
			w.addBlockEntity(sign);
		}
		sign.setText(signText(client, name), true);
		signs.add(best.asLong());
		return true;
	}

	private static SignText signText(MinecraftClient client, String name) {
		List<String> lines = new ArrayList<>();
		String cur = "";
		for (String word : name.trim().split("\\s+")) {
			String next = cur.isEmpty() ? word : cur + " " + word;
			if (!cur.isEmpty() && client.textRenderer.getWidth(next) > SIGN_WIDTH) { lines.add(cur); cur = word; }
			else cur = next;
		}
		if (!cur.isEmpty()) lines.add(cur);
		while (lines.size() > 3) lines.remove(lines.size() - 1);
		int start = lines.size() + 1 >= 3 ? 0 : 1;
		SignText t = new SignText();
		for (int i = 0; i < lines.size(); i++) t = t.withMessage(start + i, Text.literal(lines.get(i)));
		return t.withMessage(start + lines.size(), Text.literal("Potential spot").formatted(Formatting.DARK_GRAY));
	}

	private static void clearSigns(ClientWorld w) {
		if (signs.isEmpty()) return;
		if (w != null) for (long k : signs) {
			BlockPos p = BlockPos.fromLong(k);
			if (w.getBlockState(p).isOf(Blocks.OAK_SIGN)) w.setBlockState(p, Blocks.AIR.getDefaultState(), Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
		}
		signs.clear();
	}

	static void removeAll(ClientWorld w) {
		if (ghosts.isEmpty()) return;
		if (w != null) for (Entity g : ghosts.values()) w.removeEntity(g.getId(), Entity.RemovalReason.DISCARDED);
		ghosts.clear();
		used.clear();
	}

	private static Entity spawnFurniture(ClientWorld w, ContainerSpots.Spot sp) {
		try {
			String sig = sp.bestSig;
			if (sig == null || !sig.startsWith("model:")) return null;
			Identifier model = Identifier.tryParse(sig.substring("model:".length()));
			if (model == null) return null;
			ItemStack stack = new ItemStack(Items.PAPER);
			stack.set(DataComponentTypes.ITEM_MODEL, model);
			DisplayEntity.ItemDisplayEntity e = new DisplayEntity.ItemDisplayEntity(EntityType.ITEM_DISPLAY, w);
			e.setId(nextId--);
			e.getStackReference(0).set(stack);
			e.setItemDisplayContext(ItemDisplayContext.FIXED);
			float[] t = sp.translation != null ? sp.translation : new float[3];
			e.setTransformation(new AffineTransformation(new Vector3f(t[0], t[1], t[2]), new Quaternionf(), new Vector3f(0.5f, 0.5f, 0.5f), new Quaternionf()));
			e.setViewRange(1.6f);
			e.noClip = true;
			e.setNoGravity(true);
			e.setSilent(true);
			e.setPosition(sp.x, sp.y, sp.z);
			e.setYaw(Double.isNaN(sp.yaw) ? 0f : (float) sp.yaw);
			e.setPitch(!Double.isNaN(sp.pitch) ? (float) sp.pitch : sig.contains("clothes") ? 0f : -90f);
			w.addEntity(e);
			return e;
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not create a ghost furniture: " + t);
			return null;
		}
	}

	private static Entity spawnBlock(ClientWorld w, ContainerSpots.Spot sp) {
		try {
			Item item = Items.CHEST;
			String sig = sp.bestSig;
			if (sig != null && sig.startsWith("item:")) {
				Identifier id = Identifier.tryParse(sig.substring("item:".length()));
				Item it = id == null ? Items.AIR : Registries.ITEM.get(id);
				if (it != Items.AIR) item = it;
			}
			BlockPos b = BlockPos.ofFloored(sp.x, sp.y, sp.z);
			DisplayEntity.ItemDisplayEntity e = new DisplayEntity.ItemDisplayEntity(EntityType.ITEM_DISPLAY, w);
			e.setId(nextId--);
			e.getStackReference(0).set(new ItemStack(item));
			e.setTransformation(new AffineTransformation(new Vector3f(), new Quaternionf(), new Vector3f(0.99f, 0.99f, 0.99f), new Quaternionf()));
			e.setViewRange(1.6f);
			e.noClip = true;
			e.setNoGravity(true);
			e.setSilent(true);
			e.setPosition(b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5);
			w.addEntity(e);
			return e;
		} catch (Throwable t) {
			System.err.println("[HuskUI] could not create a fake block container: " + t);
			return null;
		}
	}
}
