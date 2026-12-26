package dev.delenomes.huskui;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientBlockEntityEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.*;

final class ContainerWorld {
	private record BlockInfo(ClientWorld world, BlockPos pos, String sig) {}

	private static final Map<Long, BlockInfo> blocks = new HashMap<>();
	private static final Set<UUID> searchedEntities = new HashSet<>();
	private static final Set<Long> searchedBlocks = new HashSet<>();
	private static IconCapture.Target candidate;
	private static double[] loose;

	private ContainerWorld() {}

	static void registerEvents() {
		ClientBlockEntityEvents.BLOCK_ENTITY_LOAD.register((be, world) -> addBlock(be, world));
		ClientBlockEntityEvents.BLOCK_ENTITY_UNLOAD.register((be, world) -> blocks.remove(be.getPos().asLong()));
	}

	private static void addBlock(BlockEntity be, ClientWorld world) {
		try {
			Item item = be.getCachedState().getBlock().asItem();
			if (item == Items.AIR) return;
			String sig = "item:" + Registries.ITEM.getId(item);
			BlockPos pos = be.getPos().toImmutable();
			blocks.put(pos.asLong(), new BlockInfo(world, pos, sig));
		} catch (Throwable ignored) {}
	}

	static void noteOpened(MinecraftClient client, HitResult hit) {
		candidate = IconCapture.findTarget(client, hit);
		loose = candidate == null && hit instanceof EntityHitResult eh
				? new double[] { eh.getEntity().getX(), eh.getEntity().getY(), eh.getEntity().getZ() } : null;
	}

	static void markSearched(String name) {
		IconCapture.Target t = candidate;
		double[] at = loose;
		candidate = null;
		loose = null;
		if (t == null) {
			if (at != null) SpotLogger.searchAt(MinecraftClient.getInstance(), at[0], at[1], at[2], name);
			RaidTrace.search(MinecraftClient.getInstance(), null, null, name);
			return;
		}
		if (t.entity() != null) searchedEntities.add(t.entity());
		if (t.block() != null) searchedBlocks.add(t.block().asLong());
		Recorder.search(MinecraftClient.getInstance(), t.entity(), t.block());
		Minimap.searched(MinecraftClient.getInstance(), t.entity(), t.block());
		SpotLogger.search(MinecraftClient.getInstance(), t.entity(), t.block(), name);
		RaidTrace.search(MinecraftClient.getInstance(), t.entity(), t.block(), name);
	}

	static void forEachBlock(ClientWorld w, java.util.function.BiConsumer<BlockPos, String> f) {
		for (BlockInfo bi : blocks.values()) if (bi.world() == w) f.accept(bi.pos(), bi.sig());
	}

	static boolean isSearchedBlock(long key) { return searchedBlocks.contains(key); }

	static boolean blockSpotVisible(MinecraftClient client, BlockPos pos) {
		try {
			return visible(client.world, client.player, client.player.getEyePos(), new Box(pos), pos);
		} catch (Throwable t) {
			return false;
		}
	}

	static boolean spotVisible(MinecraftClient client, double x, double y, double z) {
		try {
			Box aim = new Box(x - 0.4, y + 0.1, z - 0.4, x + 0.4, y + 0.95, z + 0.4);
			return visible(client.world, client.player, client.player.getEyePos(), aim, null);
		} catch (Throwable t) {
			return false;
		}
	}

	static void forgetSearched() {
		searchedEntities.clear();
		searchedBlocks.clear();
	}

	static void reset(MinecraftClient client) {
		blocks.clear();
		forgetSearched();
		candidate = null;
		loose = null;
	}

	private static boolean visible(ClientWorld w, PlayerEntity p, Vec3d eye, Box b, BlockPos self) {
		Vec3d c = b.getCenter();
		double[] xs = { b.minX, b.maxX }, ys = { b.minY, b.maxY }, zs = { b.minZ, b.maxZ };
		for (double x : xs) for (double y : ys) for (double z : zs) {
			Vec3d pt = new Vec3d(c.x + (x - c.x) * 0.9, c.y + (y - c.y) * 0.9, c.z + (z - c.z) * 0.9);
			if (clear(w, p, eye, pt, c, self)) return true;
		}
		return false;
	}

	private static boolean clear(ClientWorld w, PlayerEntity p, Vec3d from, Vec3d to, Vec3d center, BlockPos self) {
		Vec3d start = from;
		for (int i = 0; i < 8; i++) {
			BlockHitResult r = w.raycast(new RaycastContext(start, to, RaycastContext.ShapeType.COLLIDER,
					RaycastContext.FluidHandling.NONE, p));
			if (r.getType() == HitResult.Type.MISS) return true;
			if (self != null && r.getBlockPos().equals(self)) return true;
			BlockState st = w.getBlockState(r.getBlockPos());
			if (self == null && hitbox(st) && r.getPos().squaredDistanceTo(center) <= 4.0) return true;
			if (!seeThrough(st)) return false;
			Vec3d dir = to.subtract(start);
			double len = dir.length();
			if (len < 1.0E-4) return true;
			start = r.getPos().add(dir.multiply(0.02 / len));
		}
		return false;
	}

	private static boolean hitbox(BlockState st) {
		return st.isOf(Blocks.BARRIER) || st.isOf(Blocks.LIGHT) || st.isOf(Blocks.STRUCTURE_VOID);
	}

	private static boolean seeThrough(BlockState st) {
		return st.getBlock() instanceof net.minecraft.block.PaneBlock
				|| st.getBlock() instanceof net.minecraft.block.TransparentBlock
				|| st.isIn(net.minecraft.registry.tag.BlockTags.FENCES)
				|| st.isIn(net.minecraft.registry.tag.BlockTags.WALLS)
				|| st.isOf(Blocks.LADDER)
				|| Registries.BLOCK.getId(st.getBlock()).getPath().endsWith("chain");
	}
}
