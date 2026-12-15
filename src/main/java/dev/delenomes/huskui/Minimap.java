package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import org.joml.Matrix3x2fStack;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.registry.Registries;
import net.minecraft.item.Items;
import net.minecraft.item.Item;
import net.minecraft.entity.EntityType;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.map.MapDecoration;
import net.minecraft.block.MapColor;
import net.minecraft.item.map.MapState;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Minimap {
	private record Info(String name, double cx, double cz, double width) {}
	private record Pt(double x, double y, double z, String name) {}
	private record Cached(ItemStack stack, String sig) {}

	private static final Pattern DIM = Pattern.compile("^husk_([a-z0-9]+)_\\d+$");

	private static final Map<String, Info> maps = new HashMap<>();
	private static boolean active, hidden, warned;
	private static boolean holding;
	private static String mapKey = "";
	private static Info info;
	private static MapState state;
	private static final int[] argb = new int[128 * 128];
	private static MapState colorsFor;
	private static int colorHash;
	private static Object lastWorld;
	private static int tick, trackedVersion = -1, indexAge;
	private static final Map<String, String> sigToName = new HashMap<>();
	private static final Set<String> trackedContainers = new HashSet<>();
	private static final Map<String, Set<String>> sigNames = new HashMap<>();
	private static final Map<Integer, Cached> sigCache = new HashMap<>();
	private static final Map<Long, Pt> seen = new HashMap<>();
	private static final Map<Long, ContainerSpots.Spot> pending = new HashMap<>();
	private static long worldSince;
	private static final double SPOT_RANGE = 90;
	private static final int SPOT_MISSES = 6;
	private static final Identifier TEX_ID = Identifier.of("huskui", "minimap_map");
	private static NativeImageBackedTexture mapTex;
	private static boolean texFailed;
	private static final Identifier PLAYER_ID = Identifier.of("huskui", "minimap_player");
	private static boolean playerTried, playerOk;
	private static final int ICON_UP = 8;
	private static int[][] rects = new int[0][];

	private Minimap() {}

	static String mapName(String key) {
		if (key == null || key.isEmpty()) return "";
		Info i = maps.get(key);
		if (i != null) return i.name();
		String learned = MapStyles.displayName(key);
		return learned != null ? learned : key.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + key.substring(1);
	}

	static double[] frameOf(String key) {
		Info i = maps.get(key);
		if (i == null) i = learnedInfo(key);
		return i == null ? null : new double[] { i.cx(), i.cz(), i.width() };
	}

	static boolean knows(String key) { return key != null && maps.containsKey(key); }

	static java.util.List<String> mapKeys() {
		java.util.List<String> l = new java.util.ArrayList<>(maps.keySet());
		l.sort(java.util.Comparator.comparing(Minimap::mapName, String.CASE_INSENSITIVE_ORDER));
		return l;
	}

	static void register() {
		loadMaps();
		HudRenderCallback.EVENT.register((ctx, tickCounter) -> {
			try {
				render(ctx);
			} catch (Throwable t) {
				if (!warned) { warned = true; System.err.println("[HuskUI] minimap render error: " + t); }
			}
		});
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (overlay) return;
			String s = message.getString();
			if (s.contains("You died in the raid") || s.contains("You extracted")) hidden = true;
		});
	}

	private static void loadMaps() {
		maps.clear();
		try (InputStream in = Minimap.class.getResourceAsStream("/assets/huskui/data/maps.json")) {
			if (in == null) return;
			JsonObject root = new Gson().fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
			for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("maps").entrySet()) {
				JsonObject o = e.getValue().getAsJsonObject();
				maps.put(e.getKey(), new Info(o.get("name").getAsString(), o.get("centerX").getAsDouble(),
						o.get("centerZ").getAsDouble(), o.get("width").getAsDouble()));
			}
		} catch (Exception ex) {
			System.err.println("[HuskUI] Failed to load maps.json: " + ex);
		}
		System.out.println("[HuskUI] raid maps: " + maps.keySet());
	}

	static void tick(MinecraftClient client) {
		try {
			update(client);
		} catch (Throwable t) {
			active = false;
			if (!warned) { warned = true; System.err.println("[HuskUI] minimap error: " + t); }
		}
	}

	private static void update(MinecraftClient client) {
		tick++;
		if (client.world == null || client.player == null) { active = false; holding = false; return; }
		holding = isRaidMap(client.player.getMainHandStack()) || isRaidMap(client.player.getOffHandStack());
		if (client.world != lastWorld) {
			lastWorld = client.world;
			hidden = false;
			mapKey = "";
			info = null;
			state = null;
			seen.clear();
			pending.clear();
			SpotGhosts.removeAll(null);
			worldSince = tick;
			sigCache.clear();
			indexAge = 0;
		}
		if (active) {
			revealFurniture(client);
			if (tick % 2 == 0) ruleSpots(client);
			if (state != null && !maps.containsKey(mapKey)) MapFrames.sample(mapKey, state, client.player.getX(), client.player.getZ());
		}
		if (tick % 100 == 0 && active && info != null && state != null) {
			for (MapDecoration d : state.getDecorations()) {
				if (!d.type().getIdAsString().contains("target_point")) continue;
				MapPictures.noteExtract(mapKey, info.cx() + d.x() * info.width() / 256.0, info.cz() + d.z() * info.width() / 256.0);
			}
		}
		if (tick % 5 != 0) return;
		active = evaluate(client);
		if (active && tick % 10 == 0) scan(client);
	}

	private static boolean evaluate(MinecraftClient client) {
		if (!Tracking.minimap() || hidden || client.player.isSpectator() || client.player.isDead()) return false;
		Matcher m = DIM.matcher(client.world.getRegistryKey().getValue().getPath());
		if (!m.matches() || m.group(1).equals("hideout")) return false;
		MapState st = raidMap(client);
		if (st == null) return false;
		String key = m.group(1);
		if (!key.equals(mapKey)) {
			mapKey = key;
			info = maps.get(key);
			if (info == null) info = learnedInfo(key);
			if (info == null) System.out.println("[HuskUI] minimap: map '" + key + "' not in maps.json and not calibrated yet: "
					+ "showing the server's own markers until it calibrates itself (walk around)");
			pending.clear();
			for (ContainerSpots.Spot sp : ContainerSpots.forMap(key)) pending.put(key(sp.x, sp.y, sp.z), sp);
			indexAge = 0;
		}
		if (info == null) info = learnedInfo(key);
		state = st;
		refreshColors();
		return true;
	}

	private static Info learnedInfo(String key) {
		MapFrames.Frame f = MapFrames.get(key);
		return f == null ? null : new Info(mapName(key), f.cx(), f.cz(), f.width());
	}

	private static MapState raidMap(MinecraftClient client) {
		for (int i = 0; i < 9; i++) {
			ItemStack s = client.player.getInventory().getStack(i);
			if (isRaidMap(s)) return client.world.getMapState(s.get(DataComponentTypes.MAP_ID));
		}
		return null;
	}

	private static boolean isRaidMap(ItemStack s) {
		if (s == null || s.isEmpty() || s.get(DataComponentTypes.MAP_ID) == null) return false;
		NbtComponent data = s.get(DataComponentTypes.CUSTOM_DATA);
		return data != null && data.copyNbt().toString().contains("tool/raid_map");
	}

	private static void refreshColors() {
		int h = Arrays.hashCode(state.colors);
		if (colorsFor == state && h == colorHash) return;
		colorsFor = state;
		colorHash = h;
		for (int i = 0; i < argb.length; i++) {
			int id = state.colors[i] & 0xFF;
			if ((id >> 2) == 0) { argb[i] = 0; continue; }
			argb[i] = 0xFF000000 | MapColor.getRenderColor(id);
		}
		if (!uploadTexture()) buildRects();
		MapPictures.offer(mapKey, argb, info == null ? Double.NaN : info.cx(), info == null ? Double.NaN : info.cz(),
				info == null ? Double.NaN : info.width());
	}

	private static boolean uploadTexture() {
		if (texFailed) return false;
		try {
			if (mapTex == null) {
				NativeImage image = new NativeImage(128, 128, false);
				mapTex = new NativeImageBackedTexture(() -> "huskui minimap", image);
				MinecraftClient.getInstance().getTextureManager().registerTexture(TEX_ID, mapTex);
			}
			NativeImage img = mapTex.getImage();
			if (img == null) throw new IllegalStateException("no image");
			for (int i = 0; i < argb.length; i++) img.setColorArgb(i & 127, i >> 7, argb[i] != 0 ? argb[i] : 0xFF0D0D16);
			mapTex.upload();
			return true;
		} catch (Throwable t) {
			texFailed = true;
			mapTex = null;
			System.err.println("[HuskUI] minimap texture unavailable, drawing with rectangles: " + t);
			return false;
		}
	}

	private static void buildRects() {
		List<int[]> out = new ArrayList<>();
		Map<String, int[]> open = new HashMap<>();
		for (int j = 0; j < 128; j++) {
			Map<String, int[]> next = new HashMap<>();
			int i = 0;
			while (i < 128) {
				int c = argb[j * 128 + i];
				int e = i + 1;
				while (e < 128 && argb[j * 128 + e] == c) e++;
				if (c != 0) {
					String key = i + "," + e + "," + c;
					int[] r = open.remove(key);
					if (r == null) { r = new int[] { i, j, e, j + 1, c }; out.add(r); }
					else r[3] = j + 1;
					next.put(key, r);
				}
				i = e;
			}
			open = next;
		}
		rects = out.toArray(new int[0][]);
	}

	private static String sigOf(MinecraftClient client, DisplayEntity.ItemDisplayEntity d, ItemStack s) {
		Cached c = sigCache.get(d.getId());
		if (c != null && c.stack() == s) return c.sig();
		String sig = ModelSig.of(client, s);
		if (sigCache.size() > 4000) sigCache.clear();
		sigCache.put(d.getId(), new Cached(s, sig));
		return sig;
	}

	private static void revealFurniture(MinecraftClient client) {
		if (pending.isEmpty()) return;
		ClientWorld w = client.world;
		for (Entity e : w.getEntities()) {
			if (!(e instanceof DisplayEntity.ItemDisplayEntity d) || d.getId() < 0) continue;
			long k = key(d.getX(), d.getY(), d.getZ());
			ContainerSpots.Spot sp = pending.get(k);
			if (sp == null || sp.kind != ContainerSpots.FURNITURE || !sp.tracked || sp.revealed) continue;
			ItemStack s = IconCapture.rawStack(d);
			if (s == null || s.isEmpty()) continue;
			String sig = sigOf(client, d, s);
			if (!isTrackedSig(sig)) { SpotGhosts.drop(w, k); pending.remove(k); continue; }
			sp.revealed = true;
			sp.bestSig = sig;
			sp.yaw = d.getYaw();
			sp.pitch = d.getPitch();
			SpotGhosts.drop(w, k);
		}
	}

	private static void ruleSpots(MinecraftClient client) {
		if (pending.isEmpty()) return;
		ClientWorld w = client.world;
		double px = client.player.getX(), py = client.player.getY(), pz = client.player.getZ();
		net.minecraft.util.math.Vec3d eye = client.player.getEyePos(), look = client.player.getRotationVec(1.0f);
		boolean settled = tick - worldSince > 60;
		Set<Long> shown = new HashSet<>();
		for (Entity e : w.getEntities()) {
			if (!(e instanceof DisplayEntity.ItemDisplayEntity d) || d.getId() < 0) continue;
			ItemStack s = IconCapture.rawStack(d);
			if (s != null && !s.isEmpty()) shown.add(key(d.getX(), d.getY(), d.getZ()));
		}
		for (var it = pending.entrySet().iterator(); it.hasNext(); ) {
			var en = it.next();
			long k = en.getKey();
			ContainerSpots.Spot sp = en.getValue();
			if (!sp.tracked) continue;
			boolean block = sp.kind != ContainerSpots.FURNITURE;
			BlockPos bp = BlockPos.ofFloored(sp.x, sp.y, sp.z);
			if (sp.kind == ContainerSpots.BLOCK && ContainerWorld.isSearchedBlock(bp.asLong())) { SpotGhosts.drop(w, k); it.remove(); continue; }
			if (!block && shown.contains(k)) { sp.misses = 0; continue; }
			double dx = sp.x - px, dz = sp.z - pz;
			boolean inView = dx * look.x + (sp.y + 0.5 - eye.y) * look.y + dz * look.z > -0.2 * Math.sqrt(dx * dx + dz * dz + (sp.y + 0.5 - eye.y) * (sp.y + 0.5 - eye.y));
			if (!settled || Math.abs(dx) >= SPOT_RANGE || Math.abs(dz) >= SPOT_RANGE || !inView
					|| !(block ? ContainerWorld.blockSpotVisible(client, bp) : ContainerWorld.spotVisible(client, sp.x, sp.y, sp.z))) { sp.misses = 0; continue; }
			if (block) {
				String real = realSig(client, sp, bp);
				if (real != null) {
					sp.misses = 0;
					if (!isTrackedSig(real)) { SpotGhosts.drop(w, k); it.remove(); }
					else if (!sp.revealed) { sp.revealed = true; SpotGhosts.drop(w, k); }
					continue;
				}
			}
			if (++sp.misses >= SPOT_MISSES) { SpotGhosts.vanish(client, k, sp, nameOf(sp.bestSig)); it.remove(); }
		}
	}

	static void searched(MinecraftClient client, java.util.UUID entity, BlockPos block) {
		if (pending.isEmpty() || client.world == null) return;
		long k = Long.MIN_VALUE;
		if (block != null) k = key(block.getX() + 0.5, block.getY(), block.getZ() + 0.5);
		else if (entity != null) {
			for (Entity e : client.world.getEntities()) {
				if (e.getUuid().equals(entity)) { k = key(e.getX(), e.getY(), e.getZ()); break; }
			}
		}
		if (k != Long.MIN_VALUE && pending.remove(k) != null) SpotGhosts.drop(client.world, k);
	}

	static java.util.Set<Map.Entry<Long, ContainerSpots.Spot>> pendingSpots() { return pending.entrySet(); }

	static String nameOf(String sig) {
		if (sig == null) return null;
		Set<String> names = sigNames.get(sig);
		if (names != null) for (String n : names) if (trackedContainers.contains(n)) return n;
		String n = sigToName.get(sig);
		if (n != null) return n;
		if (names != null && !names.isEmpty()) return names.iterator().next();
		return ContainerModels.owner(sig);
	}

	static int colourOf(String sig) {
		Set<String> names = sig == null ? null : sigNames.get(sig);
		if (names == null || names.isEmpty()) return Ui.GOLD & 0xFFFFFF;
		for (String n : names) if (trackedContainers.contains(n)) return PlannerState.colour(n);
		String n = sigToName.get(sig);
		return PlannerState.colour(n != null ? n : names.iterator().next());
	}

	private static boolean isTrackedSig(String sig) {
		Set<String> names = sig == null ? null : sigNames.get(sig);
		if (names == null) return false;
		for (String n : names) if (trackedContainers.contains(n)) return true;
		return false;
	}

	private static String realSig(MinecraftClient client, ContainerSpots.Spot sp, BlockPos bp) {
		if (sp.kind == ContainerSpots.BLOCK) {
			if (!(client.world.getBlockEntity(bp) instanceof net.minecraft.inventory.Inventory)) return null;
			Item it = client.world.getBlockState(bp).getBlock().asItem();
			return it == Items.AIR ? null : "item:" + Registries.ITEM.getId(it);
		}
		for (Entity e : client.world.getEntities()) {
			if (e.getType() == EntityType.CHEST_MINECART && e.squaredDistanceTo(sp.x, sp.y, sp.z) < 4.0) return "item:minecraft:chest_minecart";
		}
		return null;
	}

	private static void scan(MinecraftClient client) {
		if (indexAge-- <= 0 || trackedVersion != Tracking.version()) rebuildIndex();
		if (sigToName.isEmpty() && sigNames.isEmpty()) return;
		double px = client.player.getX(), pz = client.player.getZ();
		Set<Long> live = new HashSet<>();
		Map<Long, DisplayEntity.ItemDisplayEntity> shownEnt = new HashMap<>();
		Map<Long, String> shownSig = new HashMap<>();
		for (Entity e : client.world.getEntities()) {
			if (!(e instanceof DisplayEntity.ItemDisplayEntity d)) continue;
			if (Math.abs(d.getX() - px) < SPOT_RANGE && Math.abs(d.getZ() - pz) < SPOT_RANGE) live.add(key(d.getX(), d.getY(), d.getZ()));
			ItemStack s = IconCapture.rawStack(d);
			if (s == null || s.isEmpty()) continue;
			shownEnt.put(key(d.getX(), d.getY(), d.getZ()), d);
			String sig = sigOf(client, d, s);
			shownSig.put(key(d.getX(), d.getY(), d.getZ()), sig);
			String name = sig == null ? null : sigToName.get(sig);
			if (name != null) seen.put(key(d.getX(), d.getY(), d.getZ()), new Pt(d.getX(), d.getY(), d.getZ(), name));
		}
		seen.entrySet().removeIf(en -> Math.abs(en.getValue().x() - px) < 40 && Math.abs(en.getValue().z() - pz) < 40 && !live.contains(en.getKey()));
	}

	static long spotKey(double x, double y, double z) { return key(x, y, z); }

	private static long key(double x, double y, double z) {
		return (((long) Math.floor(x) & 0x1FFFFF) << 42) | (((long) Math.floor(y + 0.02) & 0x1FFFFF) << 21) | ((long) Math.floor(z) & 0x1FFFFF);
	}

	private static void rebuildIndex() {
		indexAge = 20;
		trackedVersion = Tracking.version();
		sigToName.clear();
		sigNames.clear();
		for (String name : LootStore.containerNames()) {
			for (String sig : ContainerModels.signatures(name)) {
				sigToName.putIfAbsent(sig, name);
				sigNames.computeIfAbsent(sig, x -> new HashSet<>()).add(name);
			}
		}
		trackedContainers.clear();
		trackedContainers.addAll(Tracking.shownContainers());
		for (Map.Entry<Long, ContainerSpots.Spot> pe : pending.entrySet()) {
			ContainerSpots.Spot sp = pe.getValue();
			sp.tracked = false;
			sp.bestSig = null;
			int best = -1;
			for (Map.Entry<String, Integer> me : sp.models.entrySet()) {
				if (isTrackedSig(me.getKey()) && me.getValue() > best) { best = me.getValue(); sp.bestSig = me.getKey(); sp.tracked = true; }
			}
			if (!sp.tracked && PlannerState.picked(mapKey, pe.getKey())) {
				for (Map.Entry<String, Integer> me : sp.models.entrySet()) {
					if (me.getValue() > best) { best = me.getValue(); sp.bestSig = me.getKey(); sp.tracked = true; }
				}
			}
			if (sp.bestSig != null) sp.colour = colourOf(sp.bestSig);
		}
	}

	static boolean visibleNow() {
		MinecraftClient client = MinecraftClient.getInstance();
		return active && state != null && client.player != null && !client.options.hudHidden && HuskGate.display();
	}

	private static void render(DrawContext ctx) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (!visibleNow() || ScreenshotDefer.hideMinimap()) return;
		TextRenderer tr = client.textRenderer;

		final int S = Math.max(32, Math.round(128 * Tracking.minimapSize() / 100f));
		int x0 = Tracking.minimapLeft() ? 8 : client.getWindow().getScaledWidth() - S - 8, y0 = 10;
		double px = client.player.getX(), py = client.player.getY(), pz = client.player.getZ();

		ctx.fill(x0 - 3, y0 - 3, x0 + S + 3, y0 + S + 3, 0xFF0A0A12);
		Ui.border(ctx, x0 - 3, y0 - 3, S + 6, S + 6, Ui.BORDER);
		ctx.fill(x0 - 2, y0 - 3, x0 + S + 2, y0 - 2, 0xFFB8892A);
		ctx.fill(x0, y0, x0 + S, y0 + S, 0xFF0D0D16);

		if (mapTex != null) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, TEX_ID, x0, y0, 0f, 0f, S, S, 128, 128, 128, 128);
		else for (int[] r : rects) ctx.fill(x0 + r[0] * S / 128, y0 + r[1] * S / 128, x0 + r[2] * S / 128, y0 + r[3] * S / 128, r[4]);

		final double gs = client.getWindow().getScaleFactor();
		Matrix3x2fStack m = ctx.getMatrices();

		if (info == null) {
			renderUncalibrated(ctx, client, tr, m, x0, y0, S, gs, px, py, pz);
			return;
		}
		double minX = info.cx() - info.width() / 2, minZ = info.cz() - info.width() / 2;

		if (Tracking.minimapContainers()) {
			int r = Math.max(2, (int) Math.round(1.25 * gs)), t = Math.max(1, (int) Math.round(gs * 0.5));
			if (!drawBakedMarkers(ctx, x0, y0, S, minX, minZ, gs, r, t)) {
				for (var en : pending.entrySet()) {
					ContainerSpots.Spot sp = en.getValue();
					if (sp.tracked) marker(ctx, m, sp.x, sp.z, x0, y0, S, minX, minZ, gs, r, t, sp.colour);
				}
				for (var en : seen.entrySet()) {
					Pt p = en.getValue();
					if (!pending.containsKey(en.getKey()) && trackedContainers.contains(p.name())) marker(ctx, m, p.x(), p.z(), x0, y0, S, minX, minZ, gs, r, t, PlannerState.colour(p.name()));
				}
			}
		}

		if (Tracking.minimapExtracts()) {
			for (MapDecoration d : state.getDecorations()) {
				if (!d.type().getIdAsString().contains("target_point")) continue;
				double wx = info.cx() + d.x() * info.width() / 256.0, wz = info.cz() + d.z() * info.width() / 256.0;
				double gx = Math.max(x0 + 4, Math.min(x0 + S - 4, x0 + (wx - minX) / info.width() * S));
				double gy = Math.max(y0 + 4, Math.min(y0 + S - 4, y0 + (wz - minZ) / info.width() * S));
				layer(m, gx, gy, gs);
				int arm = (int) Math.round(3.5 * gs), th = Math.max(2, (int) Math.round(gs * 1.5)), o = Math.max(1, (int) Math.round(gs * 0.75));
				plus(ctx, arm + o, th + 2 * o, 0xFF000000);
				plus(ctx, arm, th, 0xFF5CE08A);
				m.popMatrix();
			}
		}

		for (var de : DoorTracker.markers(mapKey).entrySet()) {
			DoorTracker.Door d = de.getValue();
			double dgx = Math.max(x0 + 4, Math.min(x0 + S - 4, x0 + (d.x() - minX) / info.width() * S));
			double dgy = Math.max(y0 + 4, Math.min(y0 + S - 4, y0 + (d.z() - minZ) / info.width() * S));
			layer(m, dgx, dgy, gs);
			int dr = Math.max(3, (int) Math.round(2 * gs)), dt = Math.max(1, (int) Math.round(gs * 0.6));
			diamond(ctx, dr + dt, 0xFF000000);
			diamond(ctx, dr, 0xFF000000 | PlannerState.keyColour(de.getKey()));
			m.popMatrix();
		}

		if (holding) drawYou(ctx, client, m, x0, y0, S, gs, px, pz, minX, minZ);

		Ui.centered(ctx, tr, "N", x0 + S / 2, y0 + 2, Ui.GOLD);

		Ui.centered(ctx, tr, (int) Math.floor(px) + ", " + (int) Math.floor(py) + ", " + (int) Math.floor(pz), x0 + S / 2, y0 + S + 6, Ui.WHITE);
		Ui.centered(ctx, tr, info.name(), x0 + S / 2, y0 + S + 16, Ui.DIM);
	}

	private static void drawYou(DrawContext ctx, MinecraftClient client, Matrix3x2fStack m, int x0, int y0, int S, double gs,
			double px, double pz, double minX, double minZ) {
		double gx = Math.max(x0 + 3, Math.min(x0 + S - 3, x0 + (px - minX) / info.width() * S));
		double gy = Math.max(y0 + 3, Math.min(y0 + S - 3, y0 + (pz - minZ) / info.width() * S));
		layer(m, gx, gy, gs);
		if (!playerTried) loadPlayerIcon();
		if (playerOk) {
			m.rotate((float) (Math.toRadians(client.player.getYaw()) + Math.PI));
			int sz = (int) Math.round(13 * gs);
			ctx.drawTexture(RenderPipelines.GUI_TEXTURED, PLAYER_ID, -sz / 2, -sz / 2, 0f, 0f, sz, sz, 8 * ICON_UP, 8 * ICON_UP, 8 * ICON_UP, 8 * ICON_UP);
		} else {
			m.rotate((float) Math.toRadians(client.player.getYaw()));
			int o = Math.max(1, (int) Math.round(gs * 0.8));
			double u = gs;
			arrow(ctx, 9 * u + o, 5 * u + o, 5 * u + o, 3 * u, 0xFF000000);
			arrow(ctx, 9 * u, 5 * u, 5 * u, 3 * u, 0xFFFFFFFF);
		}
		m.popMatrix();
	}

	private static void renderUncalibrated(DrawContext ctx, MinecraftClient client, TextRenderer tr, Matrix3x2fStack m,
			int x0, int y0, int S, double gs, double px, double py, double pz) {
		for (MapDecoration d : state.getDecorations()) {
			String type = d.type().getIdAsString();
			double gx = x0 + (d.x() + 128) / 256.0 * S, gy = y0 + (d.z() + 128) / 256.0 * S;
			gx = Math.max(x0 + 3, Math.min(x0 + S - 3, gx));
			gy = Math.max(y0 + 3, Math.min(y0 + S - 3, gy));
			if (type.contains("target_point")) {
				if (!Tracking.minimapExtracts()) continue;
				layer(m, gx, gy, gs);
				int arm = (int) Math.round(3.5 * gs), th = Math.max(2, (int) Math.round(gs * 1.5)), o = Math.max(1, (int) Math.round(gs * 0.75));
				plus(ctx, arm + o, th + 2 * o, 0xFF000000);
				plus(ctx, arm, th, 0xFF5CE08A);
				m.popMatrix();
			} else if (type.endsWith(":player") && holding) {
				layer(m, gx, gy, gs);
				if (!playerTried) loadPlayerIcon();
				if (playerOk) {
					m.rotate((float) (Math.toRadians(client.player.getYaw()) + Math.PI));
					int sz = (int) Math.round(13 * gs);
					ctx.drawTexture(RenderPipelines.GUI_TEXTURED, PLAYER_ID, -sz / 2, -sz / 2, 0f, 0f, sz, sz, 8 * ICON_UP, 8 * ICON_UP, 8 * ICON_UP, 8 * ICON_UP);
				} else {
					m.rotate((float) Math.toRadians(client.player.getYaw()));
					int o = Math.max(1, (int) Math.round(gs * 0.8));
					double u = gs;
					arrow(ctx, 9 * u + o, 5 * u + o, 5 * u + o, 3 * u, 0xFF000000);
					arrow(ctx, 9 * u, 5 * u, 5 * u, 3 * u, 0xFFFFFFFF);
				}
				m.popMatrix();
			}
		}
		Ui.centered(ctx, tr, "N", x0 + S / 2, y0 + 2, Ui.GOLD);
		Ui.centered(ctx, tr, (int) Math.floor(px) + ", " + (int) Math.floor(py) + ", " + (int) Math.floor(pz), x0 + S / 2, y0 + S + 6, Ui.WHITE);
		Ui.centered(ctx, tr, mapName(mapKey), x0 + S / 2, y0 + S + 16, Ui.DIM);
		Ui.centered(ctx, tr, "Calibrating map - walk around", x0 + S / 2, y0 + S + 26, 0xFF8CC4FF);
	}

	private static void loadPlayerIcon() {
		playerTried = true;
		MinecraftClient client = MinecraftClient.getInstance();
		String[][] sources = { { "textures/map/decorations/player.png", "0" }, { "textures/map/map_icons.png", "1" } };
		for (String[] src : sources) {
			try (InputStream in = client.getResourceManager().getResource(Identifier.of("minecraft", src[0])).orElseThrow().getInputStream();
			     NativeImage icon = NativeImage.read(in)) {
				int ox = 0, oy = 0;
				int n = 8, big = n * ICON_UP;
				NativeImage out = new NativeImage(big, big, false);
				for (int y = 0; y < big; y++) {
					for (int x = 0; x < big; x++) {
						out.setColorArgb(x, y, icon.getColorArgb(ox + x / ICON_UP, oy + y / ICON_UP));
					}
				}
				NativeImageBackedTexture tex = new NativeImageBackedTexture(() -> "huskui minimap player", out);
				client.getTextureManager().registerTexture(PLAYER_ID, tex);
				playerOk = true;
				System.out.println("[HuskUI] minimap: using vanilla map player icon (" + src[0] + ")");
				return;
			} catch (Throwable t) {
				System.err.println("[HuskUI] minimap: player icon " + src[0] + " unavailable: " + t);
			}
		}
	}

	private static void marker(DrawContext ctx, Matrix3x2fStack m, double wx, double wz, int x0, int y0, int S, double minX, double minZ, double gs, int r, int t, int rgb) {
		double gx = x0 + (wx - minX) / info.width() * S, gy = y0 + (wz - minZ) / info.width() * S;
		if (gx < x0 + 3 || gy < y0 + 3 || gx > x0 + S - 3 || gy > y0 + S - 3) return;
		layer(m, gx, gy, gs);
		diamond(ctx, r + t, 0xFF000000);
		diamond(ctx, r, 0xFF000000 | rgb);
		m.popMatrix();
	}

	private static final Identifier MARK_ID = Identifier.of("huskui", "minimap_markers");
	private static NativeImageBackedTexture markTex;
	private static int markSize = -1;
	private static long markHash = Long.MIN_VALUE;
	private static boolean markFailed;
	private static final java.util.List<int[]> markPts = new java.util.ArrayList<>();

	private static boolean drawBakedMarkers(DrawContext ctx, int x0, int y0, int S, double minX, double minZ, double gs, int r, int t) {
		if (markFailed) return false;
		try {
			int P = (int) Math.round(S * gs);
			markPts.clear();
			long h = 1469598103934665603L ^ P ^ ((long) r << 20) ^ ((long) t << 28);
			for (var en : pending.entrySet()) {
				ContainerSpots.Spot sp = en.getValue();
				if (sp.tracked) h = addMark(sp.x, sp.z, S, minX, minZ, gs, h, sp.colour);
			}
			for (var en : seen.entrySet()) {
				Pt pt = en.getValue();
				if (!pending.containsKey(en.getKey()) && trackedContainers.contains(pt.name()))
					h = addMark(pt.x(), pt.z(), S, minX, minZ, gs, h, PlannerState.colour(pt.name()));
			}
			if (markTex == null || markSize != P) {
				MinecraftClient c = MinecraftClient.getInstance();
				if (markTex != null) c.getTextureManager().destroyTexture(MARK_ID);
				markTex = new NativeImageBackedTexture(() -> "huskui minimap markers", new NativeImage(P, P, true));
				c.getTextureManager().registerTexture(MARK_ID, markTex);
				markSize = P;
				markHash = Long.MIN_VALUE;
			}
			if (h != markHash) {
				NativeImage img = markTex.getImage();
				if (img == null) throw new IllegalStateException("no image");
				img.fillRect(0, 0, P, P, 0);
				for (int[] p : markPts) paintDiamond(img, p[0], p[1], r + t, 0xFF000000, P);
				for (int[] p : markPts) paintDiamond(img, p[0], p[1], r, 0xFF000000 | p[2], P);
				markTex.upload();
				markHash = h;
			}
			if (!markPts.isEmpty()) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, MARK_ID, x0, y0, 0f, 0f, S, S, P, P, P, P);
			return true;
		} catch (Throwable e) {
			markFailed = true;
			markTex = null;
			System.err.println("[HuskUI] minimap marker texture unavailable, drawing markers live: " + e);
			return false;
		}
	}

	private static long addMark(double wx, double wz, int S, double minX, double minZ, double gs, long h, int rgb) {
		double gx = (wx - minX) / info.width() * S, gy = (wz - minZ) / info.width() * S;
		if (gx < 3 || gy < 3 || gx > S - 3 || gy > S - 3) return h;
		int px = (int) Math.round(gx * gs), py = (int) Math.round(gy * gs);
		markPts.add(new int[] { px, py, rgb & 0xFFFFFF });
		h = (h ^ (((long) px << 32) | (py & 0xFFFFFFFFL))) * 1099511628211L;
		return (h ^ rgb) * 1099511628211L;
	}

	private static void paintDiamond(NativeImage img, int cx, int cy, int r, int argb, int P) {
		for (int y = -r; y <= r; y++) {
			int w = r - Math.abs(y), yy = cy + y;
			if (yy < 0 || yy >= P) continue;
			for (int x = -w; x <= w; x++) {
				int xx = cx + x;
				if (xx >= 0 && xx < P) img.setColorArgb(xx, yy, argb);
			}
		}
	}

	private static void layer(Matrix3x2fStack m, double gx, double gy, double gs) {
		m.pushMatrix();
		m.translate((float) (Math.round(gx * gs) / gs), (float) (Math.round(gy * gs) / gs));
		float inv = (float) (1.0 / gs);
		m.scale(inv, inv);
	}

	private static void diamond(DrawContext ctx, int r, int color) {
		Matrix3x2fStack m = ctx.getMatrices();
		m.pushMatrix();
		m.translate(0.5f, 0.5f);
		m.rotate((float) (Math.PI / 4));
		float s = (float) ((r + 0.5) / Math.sqrt(2));
		m.scale(s, s);
		ctx.fill(-1, -1, 1, 1, color);
		m.popMatrix();
	}

	private static void plus(DrawContext ctx, int arm, int th, int color) {
		int h = th / 2;
		ctx.fill(-arm, -h, arm + 1, th - h, color);
		ctx.fill(-h, -arm, th - h, arm + 1, color);
	}

	private static void arrow(DrawContext ctx, double tip, double halfW, double back, double notch, int color) {
		for (int a = (int) Math.floor(-back); a <= (int) Math.ceil(tip); a++) {
			double w = halfW * (tip - a) / (tip + back);
			if (w < 0) continue;
			double ex = a + back < notch ? halfW * (1 - (a + back) / notch) : 0;
			int W = (int) Math.round(w), E = (int) Math.round(Math.min(ex, w));
			if (E <= 0) ctx.fill(-W, a, W + 1, a + 2, color);
			else if (E < W) { ctx.fill(-W, a, -E + 1, a + 2, color); ctx.fill(E, a, W + 1, a + 2, color); }
		}
	}
}
