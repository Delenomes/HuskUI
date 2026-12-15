package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.Box;

import net.minecraft.util.math.BlockPos;

import java.util.UUID;

final class IconCapture {
	record Found(String source, ItemStack stack) {}

	record Target(UUID entity, BlockPos block) {}

	static final double RADIUS = 2.0;

	private IconCapture() {}

	static Found find(MinecraftClient client, HitResult hit) {
		try {
			ClientWorld w = client.world;
			if (w == null || hit == null) return null;
			if (hit.getType() != HitResult.Type.BLOCK && hit.getType() != HitResult.Type.ENTITY) return null;

			if (hit instanceof EntityHitResult eh) {
				Entity e = eh.getEntity();
				if (e instanceof DisplayEntity.ItemDisplayEntity d) {
					ItemStack s = stackOf(d);
					if (s != null) return new Found("item_display", s);
				}
				if (e.getType() == EntityType.CHEST_MINECART) return new Found("entity", new ItemStack(Items.CHEST_MINECART));
			} else if (hit instanceof BlockHitResult bh) {
				BlockPos bp = containerBlock(w, bh);
				if (bp != null) {
					Item it = w.getBlockState(bp).getBlock().asItem();
					if (it != Items.AIR) return new Found("block", new ItemStack(it));
				}
			}

			DisplayEntity.ItemDisplayEntity best = nearestContainer(client, w, hit);
			ItemStack s = best == null ? null : stackOf(best);
			return s == null ? null : new Found("item_display", s);
		} catch (Throwable t) {
			return null;
		}
	}

	static Target findTarget(MinecraftClient client, HitResult hit) {
		try {
			ClientWorld w = client.world;
			if (w == null || hit == null) return null;
			if (hit.getType() != HitResult.Type.BLOCK && hit.getType() != HitResult.Type.ENTITY) return null;
			if (hit instanceof EntityHitResult eh && eh.getEntity() instanceof DisplayEntity.ItemDisplayEntity d) {
				return new Target(d.getUuid(), null);
			}
			if (hit instanceof EntityHitResult eh && eh.getEntity().getType() == EntityType.CHEST_MINECART) {
				return new Target(eh.getEntity().getUuid(), null);
			}
			if (hit instanceof BlockHitResult bh) {
				BlockPos bp = containerBlock(w, bh);
				if (bp != null) return new Target(null, bp);
			}
			DisplayEntity.ItemDisplayEntity best = nearestContainer(client, w, hit);
			return best == null ? null : new Target(best.getUuid(), null);
		} catch (Throwable t) {
			return null;
		}
	}

	static BlockPos containerBlock(ClientWorld w, BlockHitResult bh) {
		BlockPos hit = bh.getBlockPos();
		if (w.getBlockEntity(hit) instanceof Inventory) return hit.toImmutable();
		Vec3d p = bh.getPos();
		BlockPos best = null;
		double bestD = Double.MAX_VALUE;
		int r = (int) Math.ceil(RADIUS);
		for (int dx = -r; dx <= r; dx++) for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++) {
			BlockPos q = hit.add(dx, dy, dz);
			if (!(w.getBlockEntity(q) instanceof Inventory)) continue;
			double d = q.toCenterPos().squaredDistanceTo(p);
			if (d <= RADIUS * RADIUS && d < bestD) { bestD = d; best = q.toImmutable(); }
		}
		return best;
	}

	private static DisplayEntity.ItemDisplayEntity nearestContainer(MinecraftClient client, ClientWorld w, HitResult hit) {
		Vec3d p = hit instanceof EntityHitResult eh
				? new Vec3d(eh.getEntity().getX(), eh.getEntity().getY(), eh.getEntity().getZ())
				: hit.getPos();
		Box box = new Box(p.x - RADIUS, p.y - RADIUS, p.z - RADIUS, p.x + RADIUS, p.y + RADIUS, p.z + RADIUS);
		DisplayEntity.ItemDisplayEntity best = null;
		double bestD = Double.MAX_VALUE;
		for (DisplayEntity.ItemDisplayEntity d : w.getEntitiesByClass(DisplayEntity.ItemDisplayEntity.class, box, e -> true)) {
			ItemStack raw = rawStack(d);
			if (raw == null || !isContainerModel(ModelSig.of(client, raw))) continue;
			double dx = d.getX() - p.x, dy = d.getY() - p.y, dz = d.getZ() - p.z;
			double dist = dx * dx + dy * dy * 0.25 + dz * dz;
			if (dist < bestD) { bestD = dist; best = d; }
		}
		return best;
	}

	static boolean isContainerModel(String sig) {
		return sig != null && (ContainerModels.isContainerModel(sig) || sig.startsWith("model:nexo:techno_") || sig.startsWith("model:nexo:husk_"));
	}

	static ItemStack rawStack(DisplayEntity.ItemDisplayEntity d) {
		if (d.getId() < 0) return null;
		try {
			ItemStack s = d.getStackReference(0).get();
			return s == null || s.isEmpty() ? null : s;
		} catch (Throwable t) {
			return null;
		}
	}

	static ItemStack stackOf(DisplayEntity.ItemDisplayEntity d) {
		if (d.getId() < 0) return null;
		try {
			ItemStack s = d.getStackReference(0).get();
			return s == null || s.isEmpty() ? null : s.copy();
		} catch (Throwable t) {
			return null;
		}
	}
}
