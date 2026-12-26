package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.item.ItemStack;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2fStack;
import org.lwjgl.glfw.GLFW;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class PlannerScreen extends Screen {
	private static final int M = 8, G = 8, PANEL_MIN = 140, PANEL_MAX = 220, STRIP = 18, ROW = 22, CARD = 30, CUSTOM = 36;
	private static final int WHITE_EDGE = 0xFFF2F2F2, OUTLINE = 0xFF000000;
	private static final int GREEN_TEXT = 0xFF8CF0A4, BLUE_TEXT = 0xFF8CC4FF, HIDDEN_TEXT = 0xFF5A5A6E;
	private static final int CARD_BG = 0xFF1B1B2B, CARD_EDGE = 0xFF2A2A40, CARD_HOVER = 0xFF22223A, SEL_BG = 0xFF2A2410, SEL_EDGE = 0xFF6B5A2A;
	private static final String LOCKED = "Play one raid on this map to unlock planning";
	private static final int RADAR = 48, RADAR_EDGE = 2, B_SPOT = 0, B_DOOR = 1, B_STAR = 2, B_EXIT = 3;
	private static final Identifier RADAR_ID = Identifier.of("huskui", "planner_radar");
	private static boolean radarRegistered;

	private final boolean openMenu, inRaid;
	private RaidMenu.State saved;
	private boolean started, closing, handover, backdropDrawn;

	private int side, panelW, lx, mapX, mapY, rx, top, bottom;

	private String viewKey, localKey, builtFor;
	private double zoom = 1, viewCx, viewCz;
	private static boolean hiRes = true;
	private final List<SpotView> spots = new ArrayList<>();
	private final List<Mark> marks = new ArrayList<>();
	private final Map<Long, Integer> markSel = new HashMap<>();
	private final Map<String, Integer> typeCounts = new LinkedHashMap<>();
	private final Set<String> keysHeld = new HashSet<>();
	private int heldTick;
	private final List<Blip> blips = new ArrayList<>();
	private boolean radarTaken, radarImage;
	private int radarBx, radarBz;
	private double radarPx, radarPz;
	private float radarYaw;
	private String[] radarCoords;

	private boolean leftWas, rightWas, middleWas, dragging;
	private double dragX, dragY;
	private int scroll, listScroll;
	private int listTop, listBottom;
	private int page;
	private long hoverCustom = -1, rowCustom = -1, focusCustom = -1, editing = -1;
	private boolean scrollToFocus;
	private TextFieldWidget nameField;
	private float lastDelta;

	private String pickFor;
	private float pH, pS, pV;
	private int pickX, pickY;
	private static Identifier wheelId, iconsId;

	private Mark hoverMark;
	private String hoverDoor;
	private List<Text> tip;
	private String tipDesc;
	private final List<Runnable> clicks = new ArrayList<>();
	private final List<int[]> clickBoxes = new ArrayList<>();

	private record SpotView(double x, double y, double z, long key, List<String> types, List<Integer> counts, int total) {}
	private record MapCard(String name, String key, String live, String iconFont, String iconGlyph) {}
	private record Mark(double x, double z, List<SpotView> spots) {}
	private record Blip(int kind, double x, double z, int colour, boolean flag) {}

	PlannerScreen(boolean openMenu) {
		super(Text.literal("Raid Planner"));
		this.openMenu = openMenu;
		this.inRaid = RaidSession.map() != null;
	}

	static void openFromKey(MinecraftClient c) {
		if (c.currentScreen != null || c.player == null || !HuskGate.display()) return;
		c.setScreen(new PlannerScreen(RaidSession.map() == null));
	}

	private RaidMenu.State menu() { return inRaid ? saved : RaidMenu.raid(); }

	boolean isClosing() { return closing; }

	@Override
	protected void init() {
		if (started) return;
		started = true;
		if (inRaid) saved = RaidMenu.snapshot(RaidSession.map());
		else {
			RaidMenu.plannerOpened();
			if (openMenu) RaidMenu.open();
		}
		List<String> ks = MapPictures.keys();
		localKey = ks.isEmpty() ? (Minimap.mapKeys().isEmpty() ? null : Minimap.mapKeys().get(0)) : ks.get(0);
	}

	@Override
	public void close() {
		closing = true;
		super.close();
	}

	@Override
	public void removed() {
		commitEdit();
		if (!inRaid) RaidMenu.plannerClosed(!handover);
		super.removed();
	}

	@Override
	public boolean shouldPause() { return false; }

	@Override
	public void tick() {
		MinecraftClient c = MinecraftClient.getInstance();
		if (c.player == null || (RaidSession.map() != null) != inRaid) { handover = true; closing = true; c.setScreen(null); return; }
		if (++heldTick % 20 == 1) {
			keysHeld.clear();
			var inv = c.player.getInventory();
			for (int i = 0; i < inv.size(); i++) {
				ItemStack st = inv.getStack(i);
				String id = st.isEmpty() ? null : ContainerTracker.huskId(st);
				if (id != null && id.startsWith("key/")) keysHeld.add(id);
			}
		}
		if (inRaid && !radarTaken && heldTick >= 1 && viewKey != null && viewKey.equals(builtFor) && viewKey.equals(RaidSession.map())) takeRadar(c);
	}

	private void takeRadar(MinecraftClient c) {
		radarTaken = true;
		radarPx = c.player.getX();
		radarPz = c.player.getZ();
		radarYaw = c.player.getYaw();
		int fx = (int) Math.floor(radarPx), fy = (int) Math.floor(c.player.getY()), fz = (int) Math.floor(radarPz);
		radarCoords = new String[] { "X " + fx + "  Y " + fy + "  Z " + fz, fx + ", " + fy + ", " + fz };
		radarBx = fx - RADAR / 2;
		radarBz = fz - RADAR / 2;
		HighResMap.refreshAround(c);
		NativeImage img = HighResMap.crop(viewKey, radarBx, radarBz, RADAR);
		if (img != null) {
			if (radarRegistered) c.getTextureManager().destroyTexture(RADAR_ID);
			c.getTextureManager().registerTexture(RADAR_ID, new NativeImageBackedTexture(() -> "huskui planner radar", img));
			radarRegistered = true;
			radarImage = true;
		}
		blips.clear();
		MapInfo info = mapInfo(viewKey);
		List<MapInfo.Label> exits = new ArrayList<>(info.extracts);
		if (exits.isEmpty()) for (MapPictures.Extract e : MapPictures.extractsOf(viewKey)) exits.add(new MapInfo.Label("Extraction", e.x(), e.z()));
		for (MapInfo.Label e : exits) if (inRadar(e.x(), e.z())) blips.add(new Blip(B_EXIT, e.x(), e.z(), 0xFF5CE08A, false));
		for (int pass = 0; pass < 2; pass++) {
			for (Mark mk : marks) {
				String type = shownType(mk);
				if (type == null || !inRadar(mk.x(), mk.z())) continue;
				boolean tracked = spotTracked(viewKey, mk);
				if (tracked == (pass == 1)) blips.add(new Blip(B_SPOT, mk.x(), mk.z(), 0xFF000000 | PlannerState.colour(type), tracked));
			}
		}
		for (var de : DoorTracker.doorsOn(viewKey).entrySet()) {
			if (de.getKey().equals("key/safe") || !inRadar(de.getValue().x(), de.getValue().z())) continue;
			blips.add(new Blip(B_DOOR, de.getValue().x(), de.getValue().z(), 0xFF000000 | PlannerState.keyColour(de.getKey()), keysHeld.contains(de.getKey())));
		}
		for (PlannerState.Custom cm : PlannerState.customs(viewKey))
			if (cm.shown && inRadar(cm.x, cm.z)) blips.add(new Blip(B_STAR, cm.x, cm.z, cm.colour, false));
	}

	private boolean inRadar(double x, double z) {
		double dx = x - radarBx, dz = z - radarBz;
		return dx >= RADAR_EDGE && dz >= RADAR_EDGE && dx <= RADAR - RADAR_EDGE && dz <= RADAR - RADAR_EDGE;
	}

	private void drawRadar(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h) {
		int S = Math.min(w - 6, h - 18);
		if (S < 24) return;
		int rx0 = x + (w - S) / 2, ry0 = y + 15;
		if (radarCoords != null) {
			String line = tr.getWidth(radarCoords[0]) <= w ? radarCoords[0] : radarCoords[1];
			Ui.centered(ctx, tr, tr.trimToWidth(line, w), rx0 + S / 2, y, Ui.SOFT);
		}
		ctx.fill(rx0 - 3, ry0 - 3, rx0 + S + 3, ry0 + S + 3, OUTLINE);
		Ui.border(ctx, rx0 - 2, ry0 - 2, S + 4, S + 4, SEL_EDGE);
		for (int cx : new int[] { rx0 - 2, rx0 + S + 1 }) for (int cy : new int[] { ry0 - 2, ry0 + S + 1 }) {
			int dx = cx < rx0 ? 1 : -1, dy = cy < ry0 ? 1 : -1;
			ctx.fill(Math.min(cx, cx + 5 * dx), cy, Math.max(cx, cx + 5 * dx) + 1, cy + 1, Ui.GOLD);
			ctx.fill(cx, Math.min(cy, cy + 5 * dy), cx + 1, Math.max(cy, cy + 5 * dy) + 1, Ui.GOLD);
		}
		ctx.fill(rx0, ry0, rx0 + S, ry0 + S, 0xFF0D0D16);
		if (!radarTaken) return;
		if (!radarImage) {
			List<OrderedText> lines = tr.wrapLines(Text.literal("No high-res map recorded around you yet."), S - 12);
			int ty = ry0 + S / 2 - lines.size() * 5;
			for (OrderedText l : lines) { ctx.drawTextWithShadow(tr, l, rx0 + (S - tr.getWidth(l)) / 2, ty, Ui.DIM); ty += 10; }
			return;
		}
		ctx.enableScissor(rx0, ry0, rx0 + S, ry0 + S);
		ctx.drawTexture(RenderPipelines.GUI_TEXTURED, RADAR_ID, rx0, ry0, 0f, 0f, S, S, RADAR, RADAR, RADAR, RADAR);
		double k = S / (double) RADAR;
		Matrix3x2fStack m = ctx.getMatrices();
		for (Blip b : blips) {
			double gx = rx0 + (b.x() - radarBx) * k, gy = ry0 + (b.z() - radarBz) * k;
			switch (b.kind()) {
				case B_EXIT -> {
					int ex = (int) Math.round(gx), ey = (int) Math.round(gy);
					ctx.fill(ex - 5, ey - 2, ex + 6, ey + 3, OUTLINE);
					ctx.fill(ex - 2, ey - 5, ex + 3, ey + 6, OUTLINE);
					ctx.fill(ex - 4, ey - 1, ex + 5, ey + 2, b.colour());
					ctx.fill(ex - 1, ey - 4, ex + 2, ey + 5, b.colour());
				}
				case B_SPOT -> marker(m, ctx, gx, gy, 4, b.colour(), b.flag());
				case B_DOOR -> {
					door(ctx, gx, gy, 6, b.colour(), b.flag());
				}
				default -> StarIcon.marker(ctx, gx, gy, StarIcon.PLANNER, b.colour(), false);
			}
		}
		if (client != null)
			Minimap.youIcon(ctx, m, rx0 + (radarPx - radarBx) * k, ry0 + (radarPz - radarBz) * k, client.getWindow().getScaleFactor(), radarYaw);
		ctx.disableScissor();
		Ui.centered(ctx, tr, "N", rx0 + S / 2, ry0 + 3, Ui.GOLD);
	}

	private void layout() {
		top = M;
		bottom = height - M;
		side = Math.max(80, Math.min(height - M - STRIP - 4 - M, width - 2 * PANEL_MIN - 2 * M - 2 * G));
		panelW = Math.max(110, Math.min(PANEL_MAX, (width - side - 2 * M - 2 * G) / 2));
		int total = 2 * panelW + side + 2 * G;
		lx = Math.max(M, (width - total) / 2);
		mapX = lx + panelW + G;
		mapY = M + STRIP + 4;
		rx = mapX + side + G;
	}

	private String currentKey() {
		if (inRaid) return RaidSession.map() != null ? RaidSession.map() : viewKey;
		RaidMenu.State st = RaidMenu.raid();
		if (RaidMenu.queued() && !RaidMenu.queuedMap().isEmpty()) return RaidMenu.keyOf(RaidMenu.queuedMap());
		if (st != null && st.selected != null) return RaidMenu.keyOf(st.selected);
		return localKey;
	}

	private static boolean unlocked(String key) {
		return key != null && MapPictures.has(key) && MapPictures.frame(key) != null;
	}

	private List<MapCard> cards() {
		List<MapCard> out = new ArrayList<>();
		RaidMenu.State st = menu();
		if (st != null && !st.maps.isEmpty()) {
			for (RaidMenu.MapEntry e : st.maps) out.add(new MapCard(e.name(), RaidMenu.keyOf(e.name()), e.live(), e.iconFont(), e.iconGlyph()));
			if (inRaid && viewKey != null) {
				boolean has = false;
				for (MapCard c : out) has |= viewKey.equals(c.key());
				if (!has) out.add(0, new MapCard(Minimap.mapName(viewKey), viewKey, "", null, null));
			}
			return out;
		}
		if (inRaid) {
			if (viewKey != null) out.add(new MapCard(Minimap.mapName(viewKey), viewKey, "", null, null));
			return out;
		}
		Set<String> ks = new LinkedHashSet<>(Minimap.mapKeys());
		ks.addAll(MapPictures.keys());
		for (String k : ks) out.add(new MapCard(Minimap.mapName(k), k, "", null, null));
		return out;
	}

	private void build(String map) {
		builtFor = map;
		spots.clear();
		markSel.clear();
		typeCounts.clear();
		if (map == null) return;
		Set<String> mapNames = new HashSet<>();
		LootStore.useMap(map);
		try {
			mapNames.addAll(LootStore.containerNames());
		} finally {
			LootStore.useMap(null);
		}
		for (ContainerSpots.Spot sp : ContainerSpots.forMap(map)) {
			Map<String, Integer> byName = new LinkedHashMap<>();
			int total = 0;
			for (Map.Entry<String, Integer> me : sp.models.entrySet()) {
				String n = ContainerModels.owner(me.getKey());
				if (n == null || !mapNames.contains(n)) continue;
				byName.merge(n, me.getValue(), Integer::sum);
				total += me.getValue();
			}
			if (byName.isEmpty()) continue;
			List<Map.Entry<String, Integer>> l = new ArrayList<>(byName.entrySet());
			l.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
			List<String> types = new ArrayList<>();
			List<Integer> counts = new ArrayList<>();
			for (var e : l) { types.add(e.getKey()); counts.add(e.getValue()); typeCounts.merge(e.getKey(), 1, Integer::sum); }
			spots.add(new SpotView(sp.x, sp.y, sp.z, Minimap.spotKey(sp.x, sp.y, sp.z), types, counts, total));
		}
		groupMarks();
		List<Map.Entry<String, Integer>> sorted = new ArrayList<>(typeCounts.entrySet());
		sorted.sort((a, b) -> a.getKey().compareToIgnoreCase(b.getKey()));
		typeCounts.clear();
		for (var e : sorted) typeCounts.put(e.getKey(), e.getValue());
		resetView();
		scroll = 0;
	}

	private void groupMarks() {
		marks.clear();
		Map<Long, List<Integer>> grid = new HashMap<>();
		List<List<SpotView>> groups = new ArrayList<>();
		List<double[]> centres = new ArrayList<>();
		for (SpotView sp : spots) {
			long cx = (long) Math.floor(sp.x() / 2), cz = (long) Math.floor(sp.z() / 2);
			int found = -1;
			for (long dx = -1; dx <= 1 && found < 0; dx++) for (long dz = -1; dz <= 1 && found < 0; dz++) {
				List<Integer> cell = grid.get(((cx + dx) << 32) ^ ((cz + dz) & 0xFFFFFFFFL));
				if (cell == null) continue;
				for (int gi : cell) {
					double[] c = centres.get(gi);
					if (Math.abs(c[0] - sp.x()) < 0.6 && Math.abs(c[1] - sp.z()) < 0.6) { found = gi; break; }
				}
			}
			if (found < 0) {
				found = groups.size();
				groups.add(new ArrayList<>());
				centres.add(new double[] { sp.x(), sp.z() });
				grid.computeIfAbsent((cx << 32) ^ (cz & 0xFFFFFFFFL), k -> new ArrayList<>()).add(found);
			}
			groups.get(found).add(sp);
		}
		for (int i = 0; i < groups.size(); i++) {
			List<SpotView> g = groups.get(i);
			g.sort((a, b) -> Double.compare(a.y(), b.y()));
			marks.add(new Mark(centres.get(i)[0], centres.get(i)[1], g));
		}
	}

	private static String shownType(Mark m) {
		if (m.spots().size() == 1) return shownType(m.spots().get(0));
		Map<String, Integer> sum = new HashMap<>();
		for (SpotView s : m.spots()) for (int i = 0; i < s.types().size(); i++) sum.merge(s.types().get(i), s.counts().get(i), Integer::sum);
		String best = null;
		int bestN = -1;
		for (var e : sum.entrySet()) {
			if (PlannerState.mode(e.getKey()) == PlannerState.Mode.HIDE) continue;
			if (e.getValue() > bestN) { bestN = e.getValue(); best = e.getKey(); }
		}
		return best;
	}

	private static boolean spotTracked(String map, Mark m) {
		for (SpotView s : m.spots()) {
			String t = shownType(s);
			if (t != null && spotTracked(map, s, t)) return true;
		}
		return false;
	}

	private int selIndex(Mark m) {
		int n = m.spots().size();
		return n <= 1 ? 0 : Math.floorMod(markSel.getOrDefault(m.spots().get(0).key(), 0), n);
	}

	private void togglePick(Mark m) {
		SpotView s = m.spots().get(selIndex(m));
		String t = shownType(s);
		if (t == null) return;
		PlannerState.Mode mode = PlannerState.mode(t);
		if (mode == PlannerState.Mode.SHOW) stopShowing(t, s.key());
		else if (mode == PlannerState.Mode.PICK) PlannerState.togglePick(viewKey, s.key());
	}

	private void stopShowing(String type, long except) {
		Map<String, List<Long>> keep = new HashMap<>();
		for (String map : ContainerSpots.maps()) {
			Set<String> names = new HashSet<>();
			LootStore.useMap(map);
			try {
				names.addAll(LootStore.containerNames());
			} finally {
				LootStore.useMap(null);
			}
			List<Long> keys = new ArrayList<>();
			for (ContainerSpots.Spot sp : ContainerSpots.forMap(map)) {
				if (!type.equals(topType(sp, names))) continue;
				long k = Minimap.spotKey(sp.x, sp.y, sp.z);
				if (map.equals(viewKey) && k == except) continue;
				keys.add(k);
			}
			if (!keys.isEmpty()) keep.put(map, keys);
		}
		PlannerState.pickAll(keep);
		if (PlannerState.picked(viewKey, except)) PlannerState.togglePick(viewKey, except);
		PlannerState.setMode(type, PlannerState.Mode.PICK);
	}

	private static String topType(ContainerSpots.Spot sp, Set<String> names) {
		Map<String, Integer> byName = new LinkedHashMap<>();
		for (Map.Entry<String, Integer> me : sp.models.entrySet()) {
			String n = ContainerModels.owner(me.getKey());
			if (n != null && names.contains(n)) byName.merge(n, me.getValue(), Integer::sum);
		}
		List<Map.Entry<String, Integer>> l = new ArrayList<>(byName.entrySet());
		l.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
		for (var e : l) if (PlannerState.mode(e.getKey()) != PlannerState.Mode.HIDE) return e.getKey();
		return null;
	}

	private static String coords(SpotView s) {
		return (int) Math.floor(s.x()) + ", " + (int) Math.floor(s.y()) + ", " + (int) Math.floor(s.z());
	}

	private void resetView() {
		double[] f = viewKey == null ? null : MapPictures.frame(viewKey);
		if (f != null) { viewCx = f[0]; viewCz = f[1]; }
		zoom = 1;
	}

	private static String shownType(SpotView s) {
		for (String t : s.types()) if (PlannerState.mode(t) != PlannerState.Mode.HIDE) return t;
		return null;
	}

	private static boolean spotTracked(String map, SpotView s, String type) {
		PlannerState.Mode m = PlannerState.mode(type);
		return m == PlannerState.Mode.SHOW || (m == PlannerState.Mode.PICK && PlannerState.picked(map, s.key()));
	}

	@Override
	public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
		if (backdropDrawn) return;
		backdropDrawn = true;
		ctx.fillGradient(0, 0, width, height, 0xE80B0B12, 0xF0080810);
	}

	@Override
	public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
		backdropDrawn = false;
		renderBackground(ctx, mouseX, mouseY, delta);
		clicks.clear();
		clickBoxes.clear();
		hoverMark = null;
		hoverDoor = null;
		hoverCustom = -1;
		tip = null;
		lastDelta = delta;
		if (nameField != null && !children().contains(nameField)) { addSelectableChild(nameField); setFocused(nameField); }
		layout();
		TextRenderer tr = textRenderer;
		String key = currentKey();
		if (key != null && !key.equals(viewKey)) viewKey = key;
		if (viewKey != null && !viewKey.equals(builtFor)) build(viewKey);
		boolean open = unlocked(viewKey);

		drawLeft(ctx, tr, mouseX, mouseY);
		drawStrip(ctx, tr, mouseX, mouseY, open);
		if (open) drawMap(ctx, tr, mouseX, mouseY);
		else drawLocked(ctx, tr, mapX, mapY, side, side);
		drawRight(ctx, tr, mouseX, mouseY, open);
		if (pickFor != null) drawPicker(ctx, tr, mouseX, mouseY);
		else if (tip != null) ItemView.drawTooltip(client, ctx, tip, mouseX, mouseY);

		handleMouse(mouseX, mouseY);
	}

	private void drawLocked(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h) {
		Ui.pill(ctx, x, y, w, h, 0xFF0D0D16, Ui.BORDER);
		lock(ctx, x + w / 2 - 4, y + h / 2 - 22, 0xFF7C7C90);
		List<OrderedText> lines = tr.wrapLines(Text.literal(LOCKED), Math.max(40, w - 24));
		int ty = y + h / 2 - 6;
		for (OrderedText l : lines) { ctx.drawTextWithShadow(tr, l, x + (w - tr.getWidth(l)) / 2, ty, Ui.DIM); ty += 10; }
	}

	private static void lock(DrawContext ctx, int x, int y, int c) {
		ctx.fill(x + 2, y, x + 7, y + 1, c);
		ctx.fill(x + 1, y + 1, x + 2, y + 5, c);
		ctx.fill(x + 7, y + 1, x + 8, y + 5, c);
		ctx.fill(x, y + 5, x + 9, y + 11, c);
		ctx.fill(x + 4, y + 7, x + 5, y + 9, 0xFF0D0D16);
	}

	private void drawLeft(DrawContext ctx, TextRenderer tr, int mx, int my) {
		int x0 = lx, w = panelW, x = x0 + 8, iw = w - 16;
		Ui.panel(ctx, x0, top, x0 + w, bottom);
		RaidMenu.State st = menu();
		boolean live = !inRaid && RaidMenu.raidMenuOpen(), queued = !inRaid && RaidMenu.queued();

		ctx.drawTextWithShadow(tr, "Raid", x, top + 8, Ui.GOLD);
		if (st != null && !st.party.isEmpty()) {
			String p = "party " + st.party;
			ctx.drawTextWithShadow(tr, p, x0 + w - 8 - tr.getWidth(p), top + 8, Ui.DIM);
		}
		ctx.drawTextWithShadow(tr, inRaid ? "Play / In raid" : queued ? "Play / In the queue" : "Play / Sectors", x, top + 19, Ui.DIM);

		int actY = bottom - 8 - 20;
		int regY = actY - 4 - 18, fullY = regY - 18;
		drawActions(ctx, tr, mx, my, x, actY, iw, live, queued);
		boolean on = st != null && st.waitFuller;
		optionRow(ctx, tr, mx, my, x, fullY, iw, "Fuller sector", live, RaidMenu::clickFuller);
		toggle(ctx, x + iw - 20, fullY + 4, on, live);
		if (Ui.inside(mx, my, x, fullY, iw, 18)) tip = List.of(Text.literal("Wait for a fuller sector"),
				ItemView.gray("Raids wait for more teams before starting."));
		optionRow(ctx, tr, mx, my, x, regY, iw, "Region", live, RaidMenu::clickRegion);
		String reg = "\u2039 " + (st == null || st.region.isEmpty() ? "-" : st.region) + " \u203A";
		ctx.drawTextWithShadow(tr, reg, x + iw - 4 - tr.getWidth(reg), regY + 5, live ? BLUE_TEXT : Ui.DIM);
		if (Ui.inside(mx, my, x, regY, iw, 18)) tip = List.of(Text.literal("Region"),
				ItemView.gray("Prefer tries that region first, only never leaves it."));

		int detBottom = fullY - 6;
		if (inRaid) {
			listTop = top + 32;
			listBottom = listTop + CARD;
			drawCards(ctx, tr, mx, my, x, iw, false);
			drawRadar(ctx, tr, x, listBottom + 8, iw, detBottom - (listBottom + 8));
			return;
		}
		List<OrderedText> desc;
		List<String> chips = new ArrayList<>();
		if (queued) {
			desc = new ArrayList<>(tr.wrapLines(Text.literal(RaidMenu.queueStatus().isEmpty() ? "Waiting" : RaidMenu.queueStatus()), iw));
			if (!RaidMenu.queueEstimate().isEmpty()) chips.add("est. " + RaidMenu.queueEstimate());
		} else if (st == null) {
			desc = new ArrayList<>(tr.wrapLines(Text.literal(inRaid ? "The raid menu has not been saved yet. Open it once outside a raid." : "Waiting for the server's raid menu..."), iw));
		} else {
			desc = new ArrayList<>(tr.wrapLines(Text.literal(st.description), iw));
			if (!st.sectorsLive.isEmpty()) chips.add(st.sectorsLive + (st.sectorsLive.equals("1") ? " sector" : " sectors"));
			if (!st.takes.isEmpty()) chips.add(st.takes);
		}
		int chipY = detBottom - (chips.isEmpty() ? 0 : 13);
		int maxLines = Math.max(1, (chipY - (chips.isEmpty() ? 0 : 4) - 7 - 6 - (top + 32 + CARD)) / 10);
		if (desc.size() > maxLines) {
			if (st != null && !queued) tipDesc = st.description;
			while (desc.size() > maxLines) desc.remove(desc.size() - 1);
		}
		int descTop = chipY - (chips.isEmpty() ? 0 : 4) - desc.size() * 10;
		int divY = descTop - 7;
		ctx.fill(x, divY, x + iw, divY + 1, CARD_EDGE);
		int dy = descTop;
		for (OrderedText l : desc) { ctx.drawTextWithShadow(tr, l, x, dy, queued ? GREEN_TEXT : Ui.SOFT); dy += 10; }
		if (tipDesc != null && Ui.inside(mx, my, x, descTop, iw, dy - descTop)) tip = List.of(Text.literal(tipDesc));
		tipDesc = null;
		int cx = x;
		for (String c : chips) {
			int cw = tr.getWidth(c) + 8;
			if (cx + cw > x + iw) break;
			Ui.pill(ctx, cx, chipY, cw, 13, CARD_BG, CARD_EDGE);
			ctx.drawTextWithShadow(tr, c, cx + 4, chipY + 3, Ui.SOFT);
			cx += cw + 4;
		}
		if (st != null && !queued && !st.status.isEmpty() && Ui.inside(mx, my, x, chipY, iw, 13))
			tip = List.of(Text.literal(st.status));

		listTop = top + 32;
		listBottom = divY - 6;
		drawCards(ctx, tr, mx, my, x, iw, live && !queued);
	}

	private void drawCards(DrawContext ctx, TextRenderer tr, int mx, int my, int x, int w, boolean live) {
		List<MapCard> cards = cards();
		if (inRaid) cards.removeIf(c -> c.key() == null || !c.key().equals(viewKey));
		int contentH = cards.size() * (CARD + 3) - 3;
		listScroll = Math.max(0, Math.min(listScroll, Math.max(0, contentH - (listBottom - listTop))));
		if (listBottom - listTop < 16) return;
		ctx.enableScissor(x - 1, listTop, x + w + 1, listBottom);
		int y = listTop - listScroll;
		boolean server = menu() != null && !menu().maps.isEmpty();
		for (MapCard c : cards) {
			if (y + CARD > listTop && y < listBottom) {
				boolean sel = c.key() != null && c.key().equals(viewKey);
				boolean can = unlocked(c.key()) && (!inRaid || sel);
				boolean hov = !inRaid && Ui.inside(mx, my, x, y, w, CARD) && my >= listTop && my < listBottom;
				Ui.pill(ctx, x, y, w, CARD, sel ? SEL_BG : hov ? CARD_HOVER : can ? CARD_BG : 0xFF15151F, sel ? SEL_EDGE : CARD_EDGE);
				if (sel) ctx.fill(x + 1, y + 2, x + 3, y + CARD - 2, Ui.GOLD);
				int tx = x + 6, ty = y + 4;
				if (!MapIcons.draw(ctx, c.iconFont(), c.iconGlyph(), tx, ty, 22)) {
					ctx.fill(tx - 1, ty - 1, tx + 23, ty + 23, OUTLINE);
					Identifier tex = can ? MapPictures.texture(c.key()) : null;
					if (tex != null) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, tx, ty, 0f, 0f, 22, 22, 128, 128, 128, 128);
					else ctx.fill(tx, ty, tx + 22, ty + 22, 0xFF15151F);
				}
				if (!can) {
					ctx.fill(tx + 13, ty + 11, tx + 24, ty + 24, 0xFF15151F);
					lock(ctx, tx + 14, ty + 12, 0xFF8A8AA0);
				}
				int nx = tx + 28, nw = w - (nx - x) - 4;
				ctx.drawTextWithShadow(tr, tr.trimToWidth(c.name(), nw), nx, y + 6, sel ? Ui.WHITE : can ? Ui.SOFT : Ui.DIM);
				ctx.drawTextWithShadow(tr, tr.trimToWidth(c.live(), nw), nx, y + 17, inRaid ? Ui.DIM : GREEN_TEXT);
				if (!inRaid && y >= listTop && y + CARD <= listBottom && !sel) {
					if (server) { if (live) button(x, y, w, CARD, () -> { String a = RaidMenu.mapAction(c.name()); if (a != null) RaidMenu.click(a); }); }
					else button(x, y, w, CARD, () -> localKey = c.key());
				}
			}
			y += CARD + 3;
		}
		ctx.disableScissor();
		if (contentH > listBottom - listTop) {
			int bh = Math.max(10, (listBottom - listTop) * (listBottom - listTop) / contentH);
			int by = listTop + (listBottom - listTop - bh) * listScroll / Math.max(1, contentH - (listBottom - listTop));
			ctx.fill(x + w + 2, by, x + w + 3, by + bh, 0x60FFFFFF);
		}
	}

	private void optionRow(DrawContext ctx, TextRenderer tr, int mx, int my, int x, int y, int w, String label, boolean live, Runnable r) {
		boolean hov = live && Ui.inside(mx, my, x, y, w, 18);
		if (hov) ctx.fill(x, y, x + w, y + 18, 0x14FFFFFF);
		ctx.drawTextWithShadow(tr, label, x + 4, y + 5, live ? Ui.SOFT : Ui.DIM);
		if (live) button(x, y, w, 18, r);
	}

	private static void toggle(DrawContext ctx, int x, int y, boolean on, boolean live) {
		int edge = !live ? 0xFF25253A : on ? Ui.GOLD : 0xFF3A3A55;
		Ui.pill(ctx, x, y, 20, 10, on ? 0xFF4A3A12 : 0xFF1B1B2B, edge);
		int kx = on ? x + 12 : x + 2;
		ctx.fill(kx, y + 2, kx + 6, y + 8, !live ? 0xFF3A3A55 : on ? Ui.GOLD : 0xFF7C7C90);
	}

	private void drawActions(DrawContext ctx, TextRenderer tr, int mx, int my, int x, int y, int w, boolean live, boolean queued) {
		boolean hb = Ui.inside(mx, my, x, y, 22, 20);
		Ui.button(ctx, tr, x, y, 22, 20, "\u2190", live ? Ui.Kind.NORMAL : Ui.Kind.OFF, hb);
		if (live) button(x, y, 22, 20, () -> { handover = true; RaidMenu.clickBack(); closing = true; MinecraftClient.getInstance().setScreen(null); });
		if (hb && !inRaid) tip = List.of(Text.literal("Back"), ItemView.gray("To the server's Play menu."));
		int qx = x + 26, qw = w - 26;
		boolean hq = Ui.inside(mx, my, qx, y, qw, 20);
		if (inRaid) {
			Ui.button(ctx, tr, qx, y, qw, 20, "In raid", Ui.Kind.OFF, hq);
		} else if (queued) {
			Ui.button(ctx, tr, qx, y, qw, 20, "Leave queue", Ui.Kind.DANGER, hq);
			button(qx, y, qw, 20, RaidMenu::unqueue);
		} else {
			Ui.button(ctx, tr, qx, y, qw, 20, "Queue", live ? Ui.Kind.GOOD : Ui.Kind.OFF, hq);
			if (live) button(qx, y, qw, 20, RaidMenu::clickQueue);
		}
	}

	private void drawStrip(DrawContext ctx, TextRenderer tr, int mx, int my, boolean open) {
		int y = M + 4;
		String name = viewKey == null ? "" : Minimap.mapName(viewKey);
		ctx.drawTextWithShadow(tr, name, mapX + 1, y + 1, Ui.WHITE);
		double[] f = open ? MapPictures.frame(viewKey) : null;
		if (f != null) {
			String size = (int) f[2] + " \u00D7 " + (int) f[2];
			ctx.drawTextWithShadow(tr, size, mapX + 1 + tr.getWidth(name) + 6, y + 1, Ui.DIM);
		}
		if (!open) return;
		int bx = mapX + side - 2 * 15 + 1;
		double cov = HighResMap.coverage(viewKey);
		boolean ready = HighResMap.ready(viewKey);
		String hd = ready ? "HD" : String.format(Locale.ROOT, "HD %d%%", (int) Math.floor(cov * 100));
		int hw = tr.getWidth(hd) + 10, hx = bx - 4 - hw;
		boolean hh = Ui.inside(mx, my, hx, M, hw, 14);
		Ui.button(ctx, tr, hx, M, hw, 14, hd, !ready ? Ui.Kind.OFF : hiRes ? Ui.Kind.ACTIVE : Ui.Kind.NORMAL, hh);
		if (ready) button(hx, M, hw, 14, () -> hiRes = !hiRes);
		if (hh) tip = ready
				? List.of(Text.literal(hiRes ? "High-res map: on" : "High-res map: off"), ItemView.gray("One pixel per block, recorded while you play."))
				: List.of(Text.literal("High-res map"), ItemView.gray(String.format(Locale.ROOT, "%.0f%% of this map recorded so far.", cov * 100)),
						ItemView.gray("It's recorded from the area around you in raids and unlocks at 95%."));
		String[] labels = { "\u2212", "+" };
		String[] tips = { "Zoom out", "Zoom in" };
		for (int i = 0; i < 2; i++) {
			int x = bx + i * 15;
			boolean h = Ui.inside(mx, my, x, M, 14, 14);
			Ui.button(ctx, tr, x, M, 14, 14, labels[i], Ui.Kind.NORMAL, h);
			int idx = i;
			button(x, M, 14, 14, () -> {
				zoom = Math.max(1, Math.min(12, zoom * (idx == 1 ? 1.5 : 1 / 1.5)));
				clampView(f);
			});
			if (h) tip = List.of(Text.literal(tips[i]));
		}
	}

	private double scale(double width) { return side / (width / zoom); }
	private double sx(double wx, double sc) { return mapX + side / 2.0 + (wx - viewCx) * sc; }
	private double sy(double wz, double sc) { return mapY + side / 2.0 + (wz - viewCz) * sc; }

	private void drawMap(DrawContext ctx, TextRenderer tr, int mx, int my) {
		double[] f = MapPictures.frame(viewKey);
		double W = f[2], minX = f[0] - W / 2, minZ = f[1] - W / 2;
		double sc = scale(W);
		int x0 = mapX, y0 = mapY, S = side;
		ctx.fill(x0 - 1, y0 - 1, x0 + S + 1, y0 + S + 1, Ui.BORDER);
		ctx.fill(x0, y0, x0 + S, y0 + S, 0xFF0D0D16);
		ctx.enableScissor(x0, y0, x0 + S, y0 + S);
		int px = (int) Math.round(sx(minX, sc)), py = (int) Math.round(sy(minZ, sc)), ps = (int) Math.round(W * sc);
		Identifier hi = hiRes && HighResMap.ready(viewKey) ? HighResMap.texture(viewKey) : null;
		int ht = hi == null ? 0 : HighResMap.textureSize(viewKey);
		if (hi != null && ht > 0) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, hi, px, py, 0f, 0f, ps, ps, ht, ht, ht, ht);
		else {
			Identifier tex = MapPictures.texture(viewKey);
			if (tex != null) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, px, py, 0f, 0f, ps, ps, 128, 128, 128, 128);
		}

		double step = 25;
		while (step * sc < 48) step *= 2;
		for (double gx = Math.ceil(minX / step) * step; gx <= minX + W; gx += step) {
			int lxp = (int) Math.round(sx(gx, sc));
			ctx.fill(lxp, y0, lxp + 1, y0 + S, 0x1EFFFFFF);
			ctx.drawTextWithShadow(tr, String.valueOf((int) gx), lxp + 3, y0 + 3, 0x80FFFFFF);
		}
		for (double gz = Math.ceil(minZ / step) * step; gz <= minZ + W; gz += step) {
			int lyp = (int) Math.round(sy(gz, sc));
			ctx.fill(x0, lyp, x0 + S, lyp + 1, 0x1EFFFFFF);
			ctx.drawTextWithShadow(tr, String.valueOf((int) gz), x0 + 3, lyp + 3, 0x80FFFFFF);
		}

		MapInfo info = mapInfo(viewKey);
		for (MapInfo.Label r : info.regions) Ui.centered(ctx, tr, r.name(), (int) sx(r.x(), sc), (int) sy(r.z(), sc) - 4, 0xB0E6E0C8);
		List<MapInfo.Label> exits = new ArrayList<>(info.extracts);
		if (exits.isEmpty()) for (MapPictures.Extract e : MapPictures.extractsOf(viewKey)) exits.add(new MapInfo.Label("Extraction", e.x(), e.z()));
		for (MapInfo.Label e : exits) {
			int ex = (int) Math.round(sx(e.x(), sc)), ey = (int) Math.round(sy(e.z(), sc));
			ctx.fill(ex - 5, ey - 2, ex + 6, ey + 3, OUTLINE);
			ctx.fill(ex - 2, ey - 5, ex + 3, ey + 6, OUTLINE);
			ctx.fill(ex - 4, ey - 1, ex + 5, ey + 2, 0xFF5CE08A);
			ctx.fill(ex - 1, ey - 4, ex + 2, ey + 5, 0xFF5CE08A);
			ctx.drawTextWithShadow(tr, e.name(), ex + 8, ey - 4, GREEN_TEXT);
		}

		Matrix3x2fStack m = ctx.getMatrices();
		boolean in = Ui.inside(mx, my, x0, y0, S, S) && pickFor == null;
		double best = 7 * 7;
		int r = zoom >= 3 ? 4 : 3;
		for (int pass = 0; pass < 2; pass++) {
			for (Mark mk : marks) {
				String type = shownType(mk);
				if (type == null) continue;
				boolean tracked = spotTracked(viewKey, mk);
				if (tracked != (pass == 1)) continue;
				double gx = sx(mk.x(), sc), gy = sy(mk.z(), sc);
				if (gx < x0 - 8 || gy < y0 - 8 || gx > x0 + S + 8 || gy > y0 + S + 8) continue;
				marker(m, ctx, gx, gy, r, 0xFF000000 | PlannerState.colour(type), tracked);
				double d2 = (gx - mx) * (gx - mx) + (gy - my) * (gy - my);
				if (in && d2 <= best) { best = d2; hoverMark = mk; }
			}
		}

		for (var de : DoorTracker.doorsOn(viewKey).entrySet()) {
			if (de.getKey().equals("key/safe")) continue;
			double gx = sx(de.getValue().x(), sc), gy = sy(de.getValue().z(), sc);
			door(ctx, gx, gy, 6, 0xFF000000 | PlannerState.keyColour(de.getKey()), keysHeld.contains(de.getKey()));
			double d2 = (gx - mx) * (gx - mx) + (gy - my) * (gy - my);
			if (in && d2 <= best) { best = d2; hoverDoor = de.getKey(); hoverMark = null; }
		}
		for (PlannerState.Custom cm : PlannerState.customs(viewKey)) {
			if (!cm.shown) continue;
			double gx = sx(cm.x, sc), gy = sy(cm.z, sc);
			if (gx < x0 - 12 || gy < y0 - 12 || gx > x0 + S + 12 || gy > y0 + S + 12) continue;
			StarIcon.marker(ctx, gx, gy, StarIcon.PLANNER, cm.colour, cm.id == rowCustom || cm.id == focusCustom);
			double d2 = (gx - mx) * (gx - mx) + (gy - my) * (gy - my);
			if (in && d2 <= best) { best = d2; hoverCustom = cm.id; hoverDoor = null; hoverMark = null; }
		}
		if (inRaid && client != null && client.player != null && viewKey != null && viewKey.equals(RaidSession.map()))
			Minimap.youIcon(ctx, m, sx(client.player.getX(), sc), sy(client.player.getZ(), sc), client.getWindow().getScaleFactor(), client.player.getYaw());
		ctx.disableScissor();

		Ui.centered(ctx, tr, "N", x0 + S / 2, y0 + 3, Ui.GOLD);
		if (in && !dragging) {
			double wx = viewCx + (mx - (x0 + S / 2.0)) / sc, wz = viewCz + (my - (y0 + S / 2.0)) / sc;
			ctx.drawTextWithShadow(tr, (int) Math.floor(wx) + ", " + (int) Math.floor(wz), x0 + 4, y0 + S - 12, 0xC0FFFFFF);
		}

		PlannerState.Custom hc = hoverCustom < 0 ? null : PlannerState.custom(viewKey, hoverCustom);
		if (hc != null) {
			tip = List.of(Text.literal(hc.name).withColor(0xFF000000 | hc.colour),
					ItemView.gray((int) Math.floor(hc.x) + ", " + (int) Math.floor(hc.z)),
					Text.literal("Right-click to select").formatted(Formatting.GOLD));
		} else if (hoverDoor != null) {
			List<Text> l = new ArrayList<>();
			l.add(Text.literal(ItemView.displayName(hoverDoor)).withColor(0xFF000000 | PlannerState.keyColour(hoverDoor)));
			l.add(ItemView.gray("Locked door"));
			l.add(keysHeld.contains(hoverDoor) ? Text.literal("Key in your inventory").formatted(Formatting.GREEN) : ItemView.gray("You don't have this key"));
			tip = l;
		} else if (hoverMark != null) tip = spotTip(hoverMark);
	}

	private List<Text> spotTip(Mark mk) {
		List<Text> l = new ArrayList<>();
		int n = mk.spots().size();
		SpotView sel = mk.spots().get(selIndex(mk));
		String type = shownType(sel);
		Map<String, Integer> sum = new LinkedHashMap<>();
		int total = 0;
		for (int i = 0; i < sel.types().size(); i++) { sum.merge(sel.types().get(i), sel.counts().get(i), Integer::sum); total += sel.counts().get(i); }
		List<Map.Entry<String, Integer>> types = new ArrayList<>(sum.entrySet());
		types.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
		List<String> checklist = Tracking.items();
		LootStore.useMap(viewKey);
		try {
			for (var e : types) {
				int pct = (int) Math.round(100.0 * e.getValue() / Math.max(1, total));
				l.add(Text.literal(e.getKey() + (types.size() > 1 ? "  " + pct + "%" : "")).withColor(0xFF000000 | PlannerState.colour(e.getKey())));
				for (String item : LootStore.lootOf(e.getKey())) {
					if (!checklist.contains(item)) continue;
					Double ch = LootStore.chance(e.getKey(), item);
					String p = ch == null ? "" : String.format(Locale.ROOT, "  %.1f%%", ch * 100);
					l.add(Text.literal("  " + ItemView.displayName(item) + p).withColor(Ui.chanceColor(ch)));
				}
			}
		} finally {
			LootStore.useMap(null);
		}
		if (n > 1) {
			l.add(Text.literal(""));
			for (SpotView s : mk.spots()) {
				String t = shownType(s);
				boolean tracked = t != null && spotTracked(viewKey, s, t);
				String line = (s == sel ? "\u00BB " : "   ") + coords(s) + (t == null ? "" : "  " + t) + (tracked ? "  (tracked)" : "");
				l.add(s == sel ? Text.literal(line).formatted(Formatting.WHITE) : ItemView.gray(line));
			}
		}
		l.add(ItemView.gray(n > 1 ? "Scroll to switch entry" : coords(sel)));
		if (type != null) {
			PlannerState.Mode m = PlannerState.mode(type);
			if (m == PlannerState.Mode.PICK)
				l.add(Text.literal(spotTracked(viewKey, sel, type) ? "Right-click to stop tracking" : "Right-click to track this container")
						.formatted(Formatting.GOLD));
			else if (m == PlannerState.Mode.SHOW) l.add(Text.literal("Right-click to stop tracking").formatted(Formatting.GOLD));
		}
		return l;
	}

	private static void marker(Matrix3x2fStack m, DrawContext ctx, double gx, double gy, int r, int colour, boolean tracked) {
		if (tracked) diamond(m, ctx, gx, gy, r, 0, WHITE_EDGE);
		diamond(m, ctx, gx, gy, r, 1, OUTLINE);
		diamond(m, ctx, gx, gy, r, 2, colour);
	}

	private static final double[] DIAMOND_GROW = { 3.5, 1.5, 0 };
	private static Identifier diamondsId;
	private static int diamondsScale = -1;

	private static void diamond(Matrix3x2fStack m, DrawContext ctx, double gx, double gy, int r, int layer, int colour) {
		int gs = Math.max(1, (int) Math.round(MinecraftClient.getInstance().getWindow().getScaleFactor()));
		Identifier id = diamonds(gs);
		if (id == null) return;
		int c = diamondCell(gs), idx = (r >= 4 ? 3 : 0) + layer;
		m.pushMatrix();
		m.translate((float) (Math.round(gx * gs) / (double) gs), (float) (Math.round(gy * gs) / (double) gs));
		m.scale(1f / gs, 1f / gs);
		ctx.drawTexture(RenderPipelines.GUI_TEXTURED, id, -c / 2, -c / 2, idx * (float) c, 0f, c, c, c, c, 6 * c, c, colour);
		m.popMatrix();
	}

	private static int diamondCell(int gs) { return 2 * (int) Math.ceil((4 + DIAMOND_GROW[0]) * gs) + 4; }

	private static Identifier diamonds(int gs) {
		if (diamondsId != null && diamondsScale == gs) return diamondsId;
		try {
			MinecraftClient c = MinecraftClient.getInstance();
			int cell = diamondCell(gs);
			NativeImage atlas = new NativeImage(6 * cell, cell, true);
			for (int i = 0; i < 6; i++) {
				double rad = ((i < 3 ? 3 : 4) + DIAMOND_GROW[i % 3]) * gs, mid = cell / 2.0;
				for (int y = 0; y < cell; y++) for (int x = 0; x < cell; x++) {
					int in = 0;
					for (int sy = 0; sy < 4; sy++) for (int sx = 0; sx < 4; sx++) {
						double dx = x + (sx + 0.5) / 4 - mid, dy = y + (sy + 0.5) / 4 - mid;
						if (Math.abs(dx) + Math.abs(dy) <= rad) in++;
					}
					int a = in * 255 / 16;
					atlas.setColorArgb(i * cell + x, y, (a << 24) | 0xFFFFFF);
				}
			}
			Identifier id = Identifier.of("huskui", "planner_diamonds");
			if (diamondsId != null) c.getTextureManager().destroyTexture(diamondsId);
			c.getTextureManager().registerTexture(id, new NativeImageBackedTexture(() -> "huskui planner diamonds", atlas));
			diamondsId = id;
			diamondsScale = gs;
		} catch (Throwable t) {
			System.err.println("[HuskUI] planner markers unavailable: " + t);
		}
		return diamondsId;
	}

	private static void door(DrawContext ctx, double gx, double gy, int edge, int colour, boolean held) {
		int cy = (int) Math.round(gy);
		if (held) triangle(ctx, gx, cy + 1, edge + 3, WHITE_EDGE);
		triangle(ctx, gx, cy, edge, OUTLINE);
		triangle(ctx, gx, cy + edge % 2, 4, colour);
	}

	private static void triangle(DrawContext ctx, double gx, double gy, int h, int colour) {
		int cx = (int) Math.round(gx), top = (int) Math.round(gy) - h;
		for (int row = 0; row < 2 * h; row++) {
			int half = h - row / 2;
			if (half <= 0) break;
			ctx.fill(cx - half, top + row, cx + half + 1, top + row + 1, colour);
		}
	}

	private void drawRight(DrawContext ctx, TextRenderer tr, int mx, int my, boolean open) {
		int x0 = rx, w = panelW, x = x0 + 6, iw = w - 12;
		Ui.panel(ctx, x0, top, x0 + w, bottom);

		List<String> doorKeys = new ArrayList<>();
		if (open) for (String k : DoorTracker.doorsOn(viewKey).keySet()) if (!k.equals("key/safe")) doorKeys.add(k);
		doorKeys.sort((a, b) -> ItemView.displayName(a).compareToIgnoreCase(ItemView.displayName(b)));

		List<PlannerState.Custom> customs = open ? PlannerState.customs(viewKey) : List.of();
		int sy = top + 8, seg = iw / 3;
		Ui.pill(ctx, x, sy, iw, 16, CARD_BG, 0xFF3A3A55);
		String[] labels = { "Containers", "Keys", "Custom" };
		int[] counts = { open ? typeCounts.size() : 0, doorKeys.size(), customs.size() };
		for (int k = 0; k < 3; k++) {
			int bx = x + k * seg, bw = k == 2 ? iw - 2 * seg : seg;
			if (page == k) ctx.fill(bx + (k == 0 ? 1 : 0), sy + 1, bx + bw - (k == 2 ? 1 : 0), sy + 15, 0xFF4A3A12);
			if (k > 0) ctx.fill(bx, sy + 2, bx + 1, sy + 14, 0xFF3A3A55);
			String full = labels[k] + " " + counts[k];
			String lab = tr.getWidth(full) <= bw - 4 ? full : tr.trimToWidth(labels[k], bw - 4);
			Ui.centered(ctx, tr, lab, bx + bw / 2, sy + 4, page == k ? Ui.GOLD : Ui.SOFT);
			int target = k;
			button(bx, sy, bw, 16, () -> { if (page != target) { commitEdit(); page = target; scroll = 0; } });
		}

		int hy = sy + 21;
		ctx.drawTextWithShadow(tr, page == 1 ? "key" : page == 2 ? "marker" : "type", x + 2, hy, Ui.DIM);
		String right = page == 1 ? "in bag" : page == 2 ? "show / hide" : "show / pick / hide";
		ctx.drawTextWithShadow(tr, right, x + iw - 2 - tr.getWidth(right), hy, Ui.DIM);

		int listT = hy + 12, listB = bottom - 6;
		rowCustom = -1;
		if (!open) { drawLocked(ctx, tr, x, listT, iw, listB - listT); return; }
		if (page == 2) { drawCustoms(ctx, tr, mx, my, x0, w, x, iw, listT, listB, customs); return; }
		boolean keysPage = page == 1;
		List<String> rows = keysPage ? doorKeys : new ArrayList<>(typeCounts.keySet());
		if (rows.isEmpty()) {
			String msg = keysPage ? "No doors known on this map yet. Click a locked door in a raid to add it."
					: "No container spots known on this map yet.";
			int ty = listT + 4;
			for (OrderedText l : tr.wrapLines(Text.literal(msg), iw - 4)) { ctx.drawTextWithShadow(tr, l, x + 2, ty, Ui.DIM); ty += 10; }
			return;
		}
		int contentH = rows.size() * ROW;
		scroll = Math.max(0, Math.min(scroll, Math.max(0, contentH - (listB - listT))));
		ctx.enableScissor(x0 + 2, listT, x0 + w - 2, listB);
		int y = listT - scroll, i = 0;
		for (String row : rows) {
			if (y + ROW > listT && y < listB) {
				boolean visibleRow = y >= listT && y + ROW <= listB;
				boolean hov = Ui.inside(mx, my, x, y, iw, ROW) && my >= listT && my < listB && pickFor == null;
				if (hov) ctx.fill(x, y, x + iw, y + ROW, 0x18FFFFFF);
				else if (i % 2 == 0) ctx.fill(x, y, x + iw, y + ROW, 0x0AFFFFFF);
				if (keysPage) keyRow(ctx, tr, mx, my, x, y, iw, row, visibleRow);
				else typeRow(ctx, tr, mx, my, x, y, iw, row, visibleRow);
			}
			y += ROW;
			i++;
		}
		ctx.disableScissor();
		if (contentH > listB - listT) {
			int bh = Math.max(10, (listB - listT) * (listB - listT) / contentH);
			int by = listT + (listB - listT - bh) * scroll / Math.max(1, contentH - (listB - listT));
			ctx.fill(x0 + w - 3, by, x0 + w - 2, by + bh, 0x60FFFFFF);
		}
	}

	private void drawCustoms(DrawContext ctx, TextRenderer tr, int mx, int my, int x0, int w, int x, int iw, int listT, int listB,
			List<PlannerState.Custom> customs) {
		if (customs.isEmpty()) {
			int ty = listT + 4;
			for (OrderedText l : tr.wrapLines(Text.literal("No markers on this map yet. Middle-click a spot on the map to place one."), iw - 4)) {
				ctx.drawTextWithShadow(tr, l, x + 2, ty, Ui.DIM);
				ty += 10;
			}
			if (nameField != null) cancelEdit();
			return;
		}
		int contentH = customs.size() * CUSTOM, listH = listB - listT;
		if (scrollToFocus) {
			scrollToFocus = false;
			for (int i = 0; i < customs.size(); i++) if (customs.get(i).id == focusCustom) scroll = i * CUSTOM - (listH - CUSTOM) / 2;
		}
		scroll = Math.max(0, Math.min(scroll, Math.max(0, contentH - listH)));
		boolean editShown = false;
		ctx.enableScissor(x0 + 2, listT, x0 + w - 2, listB);
		int y = listT - scroll, i = 0;
		for (PlannerState.Custom c : customs) {
			if (y + CUSTOM > listT && y < listB) {
				boolean clickable = y >= listT && y + CUSTOM <= listB && pickFor == null;
				boolean hov = Ui.inside(mx, my, x, y, iw, CUSTOM) && my >= listT && my < listB && pickFor == null;
				if (hov) rowCustom = c.id;
				if (c.id == focusCustom) ctx.fill(x, y, x + iw, y + CUSTOM, 0x30C8A040);
				else if (hov) ctx.fill(x, y, x + iw, y + CUSTOM, 0x18FFFFFF);
				else if (i % 2 == 0) ctx.fill(x, y, x + iw, y + CUSTOM, 0x0AFFFFFF);
				if (customRow(ctx, tr, mx, my, x, y, iw, c, clickable)) editShown = true;
			}
			y += CUSTOM;
			i++;
		}
		ctx.disableScissor();
		if (nameField != null && !editShown) commitEdit();
		if (contentH > listH) {
			int bh = Math.max(10, listH * listH / contentH);
			int by = listT + (listH - bh) * scroll / Math.max(1, contentH - listH);
			ctx.fill(x0 + w - 3, by, x0 + w - 2, by + bh, 0x60FFFFFF);
		}
	}

	private boolean customRow(DrawContext ctx, TextRenderer tr, int mx, int my, int x, int y, int w, PlannerState.Custom c, boolean clickable) {
		long id = c.id;
		int rgb = c.colour;
		boolean hs = Ui.inside(mx, my, x + 2, y + 4, 12, 12);
		StarIcon.marker(ctx, x + 8, y + 10, hs ? 6 : 5, c.shown ? rgb : 0x33333F, hs);
		if (clickable) button(x + 2, y + 4, 12, 12, () -> openPicker("custom:" + id, rgb, y));
		if (hs) tip = List.of(Text.literal("Change colour"));
		int nx = x + 18, nw = w - 18 - 4;
		boolean editingThis = nameField != null && editing == id;
		if (editingThis) {
			nameField.setX(nx);
			nameField.setY(y + 3);
			nameField.setWidth(nw);
			nameField.render(ctx, mx, my, lastDelta);
		} else {
			ctx.drawTextWithShadow(tr, tr.trimToWidth(c.name, nw), nx, y + 5, c.shown ? Ui.WHITE : HIDDEN_TEXT);
			if (Ui.inside(mx, my, nx, y + 2, nw, 12)) tip = List.of(Text.literal(c.name), ItemView.gray("Click to rename"));
			if (clickable) button(nx, y + 2, nw, 12, () -> startEdit(id, c.name, nx, y + 3, nw));
		}
		int segW = 2 * 14, dx = x + w - 15, sx0 = dx - 3 - segW - 1, sy0 = y + CUSTOM - 18;
		String where = (int) Math.floor(c.x) + ", " + (int) Math.floor(c.z);
		int cw = sx0 - 4 - nx;
		ctx.drawTextWithShadow(tr, tr.trimToWidth(where, cw), nx, sy0 + 3, Ui.DIM);
		if (Ui.inside(mx, my, nx, sy0, cw, 14)) tip = List.of(Text.literal("Select marker"));
		if (clickable) button(nx, sy0, cw, 14, () -> focus(id));
		Ui.pill(ctx, sx0, sy0, segW + 1, 14, CARD_BG, 0xFF3A3A55);
		String[] tips = { "Show: drawn on the planner and the minimap", "Hide: not drawn on the planner or the minimap" };
		for (int k = 0; k < 2; k++) {
			int bx = sx0 + k * 14;
			boolean on = (k == 0) == c.shown;
			boolean h = Ui.inside(mx, my, bx, sy0, 14, 14);
			if (on) ctx.fill(bx + 1, sy0 + 1, bx + 14, sy0 + 13, 0xFF4A3A12);
			else if (h) ctx.fill(bx + 1, sy0 + 1, bx + 14, sy0 + 13, 0xFF2A2A40);
			icon(ctx, k == 0 ? 0 : 2, on, bx + 3, sy0 + 2);
			if (k > 0) ctx.fill(bx, sy0 + 2, bx + 1, sy0 + 12, 0xFF3A3A55);
			boolean show = k == 0;
			if (clickable && !on) button(bx, sy0, 14, 14, () -> PlannerState.setCustomShown(viewKey, id, show));
			if (h) tip = List.of(Text.literal(tips[k]));
		}
		boolean hd = Ui.inside(mx, my, dx, sy0, 14, 14);
		Ui.pill(ctx, dx, sy0, 14, 14, hd ? 0xFF5A1E24 : CARD_BG, hd ? 0xFFE05A5A : 0xFF3A3A55);
		Ui.centered(ctx, tr, "x", dx + 7, sy0 + 3, hd ? 0xFFFF8080 : 0xFFC06060);
		if (hd) tip = List.of(Text.literal("Delete this marker"));
		if (clickable) button(dx, sy0, 14, 14, () -> {
			if (editing == id) cancelEdit();
			if (focusCustom == id) focusCustom = -1;
			PlannerState.removeCustom(viewKey, id);
		});
		return editingThis;
	}

	private void startEdit(long id, String name, int x, int y, int w) {
		commitEdit();
		editing = id;
		nameField = new TextFieldWidget(textRenderer, x, y, w, 12, Text.literal("Marker name"));
		nameField.setMaxLength(32);
		nameField.setText(name);
		addSelectableChild(nameField);
		setFocused(nameField);
	}

	private void commitEdit() {
		if (nameField == null) return;
		PlannerState.renameCustom(viewKey, editing, nameField.getText());
		cancelEdit();
	}

	private void cancelEdit() {
		if (nameField != null) remove(nameField);
		nameField = null;
		editing = -1;
		setFocused(null);
	}

	private void placeCustom(int mx, int my) {
		double[] f = MapPictures.frame(viewKey);
		if (f == null) return;
		double sc = scale(f[2]);
		double wx = viewCx + (mx - (mapX + side / 2.0)) / sc, wz = viewCz + (my - (mapY + side / 2.0)) / sc;
		focus(PlannerState.addCustom(viewKey, Math.floor(wx) + 0.5, Math.floor(wz) + 0.5).id);
	}

	private void focus(long id) {
		commitEdit();
		page = 2;
		focusCustom = id;
		scrollToFocus = true;
	}

	@Override
	public boolean keyPressed(KeyInput input) {
		if (nameField != null) {
			int k = input.key();
			if (k == GLFW.GLFW_KEY_ENTER || k == GLFW.GLFW_KEY_KP_ENTER) { commitEdit(); return true; }
			if (k == GLFW.GLFW_KEY_ESCAPE) { cancelEdit(); return true; }
			nameField.keyPressed(input);
			return true;
		}
		return super.keyPressed(input);
	}

	private void typeRow(DrawContext ctx, TextRenderer tr, int mx, int my, int x, int y, int w, String type, boolean clickable) {
		PlannerState.Mode mode = PlannerState.mode(type);
		boolean hidden = mode == PlannerState.Mode.HIDE;
		int rgb = PlannerState.colour(type);
		int swx = x + 8, swy = y + ROW / 2;
		boolean hs = Ui.inside(mx, my, x + 2, y + 5, 12, 12);
		marker(ctx.getMatrices(), ctx, swx, swy, hs ? 4 : 3, hidden ? 0xFF33333F : 0xFF000000 | rgb, mode == PlannerState.Mode.SHOW);
		if (clickable) button(x + 2, y + 5, 12, 12, () -> openPicker(type, rgb, y));
		if (hs) tip = List.of(Text.literal("Change colour"));
		int segW = 3 * 14, cnt = typeCounts.getOrDefault(type, 0);
		String c = String.valueOf(cnt);
		int avail = w - segW - 4 - 18;
		boolean both = tr.getWidth(type) + 6 + tr.getWidth(c) <= avail;
		int nameW = both ? avail - 6 - tr.getWidth(c) : avail;
		ctx.drawTextWithShadow(tr, tr.trimToWidth(type, nameW), x + 18, y + 7, hidden ? HIDDEN_TEXT : mode == PlannerState.Mode.SHOW ? Ui.WHITE : Ui.SOFT);
		if (both) ctx.drawTextWithShadow(tr, c, x + w - segW - 4 - tr.getWidth(c), y + 7, hidden ? HIDDEN_TEXT : Ui.DIM);
		if (Ui.inside(mx, my, x + 18, y, avail, ROW)) tip = List.of(Text.literal(type), ItemView.gray(cnt + (cnt == 1 ? " spot" : " spots") + " on this map"));
		int sx0 = x + w - segW - 1, sy0 = y + 4;
		Ui.pill(ctx, sx0, sy0, segW + 1, 14, CARD_BG, 0xFF3A3A55);
		PlannerState.Mode[] modes = PlannerState.Mode.values();
		String[] tips = { "Track all containers of this type", "Right-click to pick specific containers to track", "Hide all containers of this type" };
		for (int k = 0; k < 3; k++) {
			int bx = sx0 + k * 14;
			boolean on = modes[k] == mode;
			boolean h = Ui.inside(mx, my, bx, sy0, 14, 14);
			if (on) ctx.fill(bx + 1, sy0 + 1, bx + 14, sy0 + 13, 0xFF4A3A12);
			else if (h) ctx.fill(bx + 1, sy0 + 1, bx + 14, sy0 + 13, 0xFF2A2A40);
			icon(ctx, k, on, bx + 3, sy0 + 2);
			if (k > 0) ctx.fill(bx, sy0 + 2, bx + 1, sy0 + 12, 0xFF3A3A55);
			PlannerState.Mode target = modes[k];
			if (clickable && !on) button(bx, sy0, 14, 14, () -> PlannerState.setMode(type, target));
			if (h) tip = List.of(Text.literal(tips[k]));
		}
	}

	private void keyRow(DrawContext ctx, TextRenderer tr, int mx, int my, int x, int y, int w, String key, boolean clickable) {
		boolean held = keysHeld.contains(key);
		int rgb = PlannerState.keyColour(key);
		boolean hs = Ui.inside(mx, my, x + 2, y + 5, 12, 12);
		door(ctx, x + 8, y + ROW / 2.0, hs ? 7 : 6, 0xFF000000 | rgb, held);
		if (clickable) button(x + 2, y + 5, 12, 12, () -> openPicker("key:" + key, rgb, y));
		if (hs) tip = List.of(Text.literal("Change colour"));
		int nameW = w - 18 - (held ? 16 : 4);
		ctx.drawTextWithShadow(tr, tr.trimToWidth(ItemView.displayName(key), nameW), x + 18, y + 7, held ? Ui.WHITE : Ui.SOFT);
		if (held) ctx.drawTextWithShadow(tr, "\u2714", x + w - 12, y + 7, GREEN_TEXT);
	}

	private static final String[] ICON_FILES = { "show", "pick", "hide" };
	private static final int ICON = 9;
	private static final int ICON_OFF = 0xFF8A8AA0, ICON_ON = Ui.GOLD;
	private static int iconsScale = -1;

	private static void icon(DrawContext ctx, int which, boolean on, int x, int y) {
		int n = Math.max(1, (int) Math.round(MinecraftClient.getInstance().getWindow().getScaleFactor())) * ICON;
		Identifier id = icons(n);
		if (id != null) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, id, x, y, which * (float) n, on ? n : 0f, ICON, ICON, n, n, 3 * n, 2 * n);
	}

	private static Identifier icons(int n) {
		if (iconsId != null && iconsScale == n) return iconsId;
		try {
			MinecraftClient c = MinecraftClient.getInstance();
			NativeImage atlas = new NativeImage(3 * n, 2 * n, true);
			for (int i = 0; i < 3; i++) {
				Identifier src = Identifier.of("huskui", "textures/gui/planner/" + ICON_FILES[i] + ".png");
				var res = c.getResourceManager().getResource(src);
				if (res.isEmpty()) continue;
				try (InputStream in = res.get().getInputStream(); NativeImage img = NativeImage.read(in)) {
					int sw = img.getWidth(), sh = img.getHeight();
					for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
						int x0 = x * sw / n, x1 = Math.max(x0 + 1, (x + 1) * sw / n);
						int y0 = y * sh / n, y1 = Math.max(y0 + 1, (y + 1) * sh / n);
						long sum = 0;
						for (int yy = y0; yy < y1; yy++) for (int xx = x0; xx < x1; xx++) sum += img.getColorArgb(xx, yy) >>> 24;
						int a = (int) (sum / ((long) (x1 - x0) * (y1 - y0)));
						atlas.setColorArgb(i * n + x, y, (a << 24) | (ICON_OFF & 0xFFFFFF));
						atlas.setColorArgb(i * n + x, n + y, (a << 24) | (ICON_ON & 0xFFFFFF));
					}
				}
			}
			Identifier id = Identifier.of("huskui", "planner_icons");
			if (iconsId != null) c.getTextureManager().destroyTexture(iconsId);
			c.getTextureManager().registerTexture(id, new NativeImageBackedTexture(() -> "huskui planner icons", atlas));
			iconsId = id;
			iconsScale = n;
		} catch (Throwable t) {
			System.err.println("[HuskUI] planner icons unavailable: " + t);
		}
		return iconsId;
	}

	private static final int PW = 168, PH = 179;

	private void openPicker(String forWhat, int rgb, int rowY) {
		pickFor = forWhat;
		float[] hsv = toHsv(rgb);
		pH = hsv[0]; pS = hsv[1]; pV = hsv[2];
		pickX = Math.max(M, rx - PW - 4);
		pickY = Math.max(M, Math.min(height - M - PH, rowY - 20));
	}

	private void drawPicker(DrawContext ctx, TextRenderer tr, int mx, int my) {
		clicks.clear();
		clickBoxes.clear();
		int x = pickX, y = pickY;
		Ui.panel(ctx, x, y, x + PW, y + PH);
		PlannerState.Custom pc = pickFor.startsWith("custom:") ? PlannerState.custom(viewKey, Long.parseLong(pickFor.substring(7))) : null;
		String who = pickFor.startsWith("key:") ? ItemView.displayName(pickFor.substring(4)) : pc != null ? pc.name : pickFor;
		ctx.drawTextWithShadow(tr, tr.trimToWidth(who, PW - 16), x + 8, y + 8, Ui.GOLD);
		int px0 = x + 8, py0 = y + 20;
		for (int i = 0; i < PlannerState.PALETTE.length; i++) {
			int c = PlannerState.PALETTE[i];
			int sx = px0 + (i % 10) * 15, sy = py0 + (i / 10) * 15;
			boolean h = Ui.inside(mx, my, sx, sy, 12, 12);
			ctx.fill(sx - 1, sy - 1, sx + 13, sy + 13, h ? WHITE_EDGE : OUTLINE);
			ctx.fill(sx, sy, sx + 12, sy + 12, 0xFF000000 | c);
			button(sx, sy, 12, 12, () -> { float[] hsv = toHsv(c); pH = hsv[0]; pS = hsv[1]; pV = hsv[2]; });
		}
		int wx = x + 8, wy = y + 67, D = 80;
		Identifier wheel = wheel();
		if (wheel != null) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, wheel, wx, wy, 0f, 0f, D, D, 128, 128, 128, 128);
		double ang = pH * Math.PI * 2, rad = pS * D / 2.0;
		int kx = (int) Math.round(wx + D / 2.0 + Math.cos(ang) * rad), ky = (int) Math.round(wy + D / 2.0 + Math.sin(ang) * rad);
		ctx.fill(kx - 2, ky - 2, kx + 3, ky + 3, OUTLINE);
		ctx.fill(kx - 1, ky - 1, kx + 2, ky + 2, WHITE_EDGE);
		button(wx, wy, D, D, () -> {});
		int bx = wx + D + 8, bw = 10;
		ctx.fillGradient(bx, wy, bx + bw, wy + D, 0xFF000000 | hsvToRgb(pH, pS, 1f), 0xFF000000);
		int vy = wy + (int) Math.round((1 - pV) * D);
		ctx.fill(bx - 2, vy - 1, bx + bw + 2, vy + 1, WHITE_EDGE);
		button(bx, wy, bw, D, () -> {});
		int rgb = hsvToRgb(pH, pS, pV);
		int pvx = bx + bw + 8, pvw = x + PW - 8 - pvx;
		ctx.fill(pvx - 1, wy - 1, pvx + pvw + 1, wy + 33, OUTLINE);
		ctx.fill(pvx, wy, pvx + pvw, wy + 32, 0xFF000000 | rgb);
		ctx.drawTextWithShadow(tr, String.format(Locale.ROOT, "%06X", rgb), pvx, wy + 37, Ui.SOFT);
		int by = y + PH - 8 - 16, half = (PW - 16 - 4) / 2;
		Ui.button(ctx, tr, x + 8, by, half, 16, "Cancel", Ui.Kind.NORMAL, Ui.inside(mx, my, x + 8, by, half, 16));
		button(x + 8, by, half, 16, () -> pickFor = null);
		Ui.button(ctx, tr, x + 12 + half, by, half, 16, "Done", Ui.Kind.GOOD, Ui.inside(mx, my, x + 12 + half, by, half, 16));
		button(x + 12 + half, by, half, 16, () -> {
			if (pickFor.startsWith("key:")) PlannerState.setKeyColour(pickFor.substring(4), rgb);
			else if (pickFor.startsWith("custom:")) PlannerState.setCustomColour(viewKey, Long.parseLong(pickFor.substring(7)), rgb);
			else PlannerState.setColour(pickFor, rgb);
			pickFor = null;
		});
	}

	private void dragPicker(int mx, int my) {
		int wx = pickX + 8, wy = pickY + 67, D = 80, bx = wx + D + 8;
		double dx = mx - (wx + D / 2.0), dy = my - (wy + D / 2.0);
		if (Math.sqrt(dx * dx + dy * dy) <= D / 2.0 + 3) {
			pS = (float) Math.min(1, Math.sqrt(dx * dx + dy * dy) / (D / 2.0));
			double a = Math.atan2(dy, dx);
			pH = (float) ((a < 0 ? a + Math.PI * 2 : a) / (Math.PI * 2));
		} else if (Ui.inside(mx, my, bx - 3, wy - 3, 16, D + 6)) {
			pV = (float) Math.max(0, Math.min(1, 1 - (my - wy) / (double) D));
		}
	}

	private static Identifier wheel() {
		if (wheelId != null) return wheelId;
		try {
			NativeImage img = new NativeImage(128, 128, true);
			for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) {
				double dx = x - 63.5, dy = y - 63.5, d = Math.sqrt(dx * dx + dy * dy) / 64.0;
				if (d > 1) { img.setColorArgb(x, y, 0); continue; }
				double a = Math.atan2(dy, dx);
				float h = (float) ((a < 0 ? a + Math.PI * 2 : a) / (Math.PI * 2));
				int alpha = d > 0.97 ? (int) (255 * (1 - (d - 0.97) / 0.03)) : 255;
				img.setColorArgb(x, y, (alpha << 24) | hsvToRgb(h, (float) d, 1f));
			}
			NativeImageBackedTexture tex = new NativeImageBackedTexture(() -> "huskui colour wheel", img);
			Identifier id = Identifier.of("huskui", "planner_colour_wheel");
			MinecraftClient.getInstance().getTextureManager().registerTexture(id, tex);
			wheelId = id;
		} catch (Throwable t) {
			System.err.println("[HuskUI] colour wheel unavailable: " + t);
		}
		return wheelId;
	}

	static int hsvToRgb(float h, float s, float v) {
		float r, g, b;
		int i = (int) Math.floor(h * 6) % 6;
		float f = h * 6 - (float) Math.floor(h * 6), p = v * (1 - s), q = v * (1 - f * s), t = v * (1 - (1 - f) * s);
		switch (i) {
			case 0 -> { r = v; g = t; b = p; }
			case 1 -> { r = q; g = v; b = p; }
			case 2 -> { r = p; g = v; b = t; }
			case 3 -> { r = p; g = q; b = v; }
			case 4 -> { r = t; g = p; b = v; }
			default -> { r = v; g = p; b = q; }
		}
		return (Math.round(r * 255) << 16) | (Math.round(g * 255) << 8) | Math.round(b * 255);
	}

	static float[] toHsv(int rgb) {
		float r = ((rgb >> 16) & 255) / 255f, g = ((rgb >> 8) & 255) / 255f, b = (rgb & 255) / 255f;
		float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), d = max - min;
		float h;
		if (d == 0) h = 0;
		else if (max == r) h = ((g - b) / d) % 6;
		else if (max == g) h = (b - r) / d + 2;
		else h = (r - g) / d + 4;
		h /= 6;
		if (h < 0) h += 1;
		return new float[] { h, max == 0 ? 0 : d / max, max };
	}

	private void button(int x, int y, int w, int h, Runnable r) {
		clickBoxes.add(new int[] { x, y, w, h });
		clicks.add(r);
	}

	private void handleMouse(int mx, int my) {
		long win = MinecraftClient.getInstance().getWindow().getHandle();
		boolean left = GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
		boolean right = GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
		boolean middle = GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_MIDDLE) == GLFW.GLFW_PRESS;
		boolean leftPressed = left && !leftWas, rightPressed = right && !rightWas, middlePressed = middle && !middleWas;
		leftWas = left;
		rightWas = right;
		middleWas = middle;

		if (pickFor != null) {
			if (leftPressed) {
				if (!Ui.inside(mx, my, pickX, pickY, PW, PH)) { pickFor = null; return; }
				for (int i = clickBoxes.size() - 1; i >= 0; i--) {
					int[] b = clickBoxes.get(i);
					if (Ui.inside(mx, my, b[0], b[1], b[2], b[3])) { clicks.get(i).run(); break; }
				}
			}
			if (left && pickFor != null) dragPicker(mx, my);
			return;
		}

		if (leftPressed && nameField != null) {
			if (Ui.inside(mx, my, nameField.getX(), nameField.getY(), nameField.getWidth(), nameField.getHeight())) return;
			commitEdit();
		}
		if (middlePressed && viewKey != null && unlocked(viewKey) && Ui.inside(mx, my, mapX, mapY, side, side)) placeCustom(mx, my);
		if (leftPressed) {
			for (int i = clickBoxes.size() - 1; i >= 0; i--) {
				int[] b = clickBoxes.get(i);
				if (Ui.inside(mx, my, b[0], b[1], b[2], b[3])) { clicks.get(i).run(); return; }
			}
			if (Ui.inside(mx, my, mapX, mapY, side, side)) { dragging = true; dragX = mx; dragY = my; }
		}
		if (dragging) {
			if (!left) dragging = false;
			else if (viewKey != null) {
				double[] f = MapPictures.frame(viewKey);
				if (f != null && (mx != dragX || my != dragY)) {
					double sc = scale(f[2]);
					viewCx -= (mx - dragX) / sc;
					viewCz -= (my - dragY) / sc;
					clampView(f);
					dragX = mx;
					dragY = my;
				}
			}
		}
		if (rightPressed && hoverCustom >= 0) focus(hoverCustom);
		else if (rightPressed && hoverMark != null) togglePick(hoverMark);
	}

	private void clampView(double[] f) {
		if (f == null) return;
		double half = f[2] / 2, view = f[2] / zoom / 2;
		double lim = Math.max(0, half - view);
		viewCx = Math.max(f[0] - lim, Math.min(f[0] + lim, viewCx));
		viewCz = Math.max(f[1] - lim, Math.min(f[1] + lim, viewCz));
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		if (pickFor != null) return true;
		if (hoverMark != null && hoverMark.spots().size() > 1 && verticalAmount != 0) {
			markSel.put(hoverMark.spots().get(0).key(), Math.floorMod(selIndex(hoverMark) + (verticalAmount < 0 ? 1 : -1), hoverMark.spots().size()));
			return true;
		}
		int mx = (int) mouseX, my = (int) mouseY;
		if (mx >= rx) { scroll -= (int) Math.signum(verticalAmount) * ROW; return true; }
		if (mx < lx + panelW) { listScroll -= (int) Math.signum(verticalAmount) * (CARD + 3); return true; }
		if (viewKey == null || !Ui.inside(mx, my, mapX, mapY, side, side)) return true;
		double[] f = MapPictures.frame(viewKey);
		if (f == null) return true;
		double before = scale(f[2]);
		double wx = viewCx + (mouseX - (mapX + side / 2.0)) / before, wz = viewCz + (mouseY - (mapY + side / 2.0)) / before;
		zoom = Math.max(1, Math.min(12, zoom * (verticalAmount > 0 ? 1.25 : 0.8)));
		double after = scale(f[2]);
		viewCx = wx - (mouseX - (mapX + side / 2.0)) / after;
		viewCz = wz - (mouseY - (mapY + side / 2.0)) / after;
		clampView(f);
		return true;
	}

	static final class MapInfo {
		record Label(String name, double x, double z) {}
		final List<Label> regions = new ArrayList<>(), extracts = new ArrayList<>();
	}

	private static final Map<String, MapInfo> infos = new HashMap<>();

	static MapInfo mapInfo(String key) {
		return infos.computeIfAbsent(key, k -> {
			MapInfo mi = new MapInfo();
			try (InputStream in = PlannerScreen.class.getResourceAsStream("/assets/huskui/data/maps.json")) {
				if (in == null) return mi;
				JsonObject root = new Gson().fromJson(new String(in.readAllBytes(), StandardCharsets.UTF_8), JsonObject.class);
				JsonObject m = root.getAsJsonObject("maps").getAsJsonObject(k);
				if (m == null) return mi;
				if (m.has("regions")) for (JsonElement el : m.getAsJsonArray("regions")) {
					JsonObject o = el.getAsJsonObject();
					JsonArray c = o.getAsJsonArray("centre");
					mi.regions.add(new MapInfo.Label(o.get("name").getAsString(), c.get(0).getAsDouble(), c.get(2).getAsDouble()));
				}
				if (m.has("extracts")) for (JsonElement el : m.getAsJsonArray("extracts")) {
					JsonObject o = el.getAsJsonObject();
					JsonArray b = o.getAsJsonArray("box");
					mi.extracts.add(new MapInfo.Label(o.get("name").getAsString(),
							(b.get(0).getAsDouble() + b.get(3).getAsDouble()) / 2, (b.get(2).getAsDouble() + b.get(5).getAsDouble()) / 2));
				}
			} catch (Throwable t) {
				System.err.println("[HuskUI] planner: could not read maps.json labels: " + t);
			}
			return mi;
		});
	}
}
