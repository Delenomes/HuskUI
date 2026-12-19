package dev.delenomes.huskui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class RaidOverviewScreen extends Screen {
	private static final int M = 8, G = 8, STRIP = 18, ROW = 24, LEG = 14, STAT = 11;
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yy HH:mm");
	private static final int ORANGE = 0xFFFF9440, RED = 0xFFFF5E6E, GREEN = 0xFF5CE08A, BODY = 0xFFC9A0FF, PATH = 0xFFF2E6C0, PLAIN = 0xFFB8B8C8;
	private static final int SEL_BG = 0xFF2A2410, SEL_EDGE = 0xFF6B5A2A, OFF = 0xFF4A4A5A;
	private static final double ICON = 3.5, BIG = 4.5, DOT = 1.3, GAP = 24, SPACING = 5;
	private static final long MERGE = 8000;
	private static final int L_PATH = 0, L_SEARCH = 1, L_BODY = 2, L_DOOR = 3, L_HIT = 4, L_KILL = 5, L_HURT = 6, L_END = 7;
	private static final String[] LAYERS = { "Path", "Containers searched", "Bodies looted", "Doors unlocked", "Hits on players", "Kills", "Damage taken", "Start and end" };
	private static final int[] LAYER_GLYPH = { Glyphs.CIRCLE, Glyphs.DIAMOND, Glyphs.SQUARE, Glyphs.TRIANGLE, Glyphs.CIRCLE, Glyphs.CROSS, Glyphs.CIRCLE, Glyphs.RING };
	private static final int[] LAYER_COLOUR = { PATH, PLAIN, BODY, Ui.GOLD, ORANGE, Ui.GOLD, RED, Ui.WHITE };
	private static final int[] LAYER_PASS = { 0, 0, 0, 0, 2, 3, 1, 4 };
	private static final boolean[] hidden = new boolean[8];

	private static final class Row {
		final int layer;
		final long t;
		final double x, z;
		final List<JsonObject> parts = new ArrayList<>();
		final List<Text> tip = new ArrayList<>();
		int glyph = Glyphs.CIRCLE, colour = Ui.WHITE, rightColour = Ui.SOFT;
		double lx = Double.NaN, lz = Double.NaN;
		long lastT;
		String title = "", sub = "", right = "";
		boolean big;

		Row(int layer, long t, double x, double z) {
			this.layer = layer;
			this.t = t;
			this.x = x;
			this.z = z;
			this.lastT = t;
		}
	}

	private final Screen parent;
	private final String raidId, map, outcome;
	private final long start, end;
	private final double[][] path;
	private final List<Row> rows = new ArrayList<>();
	private final int[] counts = new int[8];
	private final double[] frame, bounds;
	private final boolean pictured;
	private int items;
	private long value;
	private double taken, healed, distance;

	private int side, leftW, rightW, lx, mapX, mapY, rx, top, bottom, listT, listB;
	private double zoom = 1, viewCx, viewCz;
	private boolean viewSet, leftWas = true, dragging, scrollToSelected, backdropDrawn;
	private double dragX, dragY;
	private int listScroll;
	private Row selected, hover, mapHover;
	private List<Text> tip;
	private final List<Runnable> clicks = new ArrayList<>();
	private final List<int[]> clickBoxes = new ArrayList<>();

	RaidOverviewScreen(Screen parent, JsonObject data) {
		super(Text.literal("Raid Overview"));
		this.parent = parent;
		raidId = str(data, "raid");
		map = str(data, "map");
		outcome = str(data, "outcome");
		start = num(data, "start");
		end = num(data, "end");
		path = readPath(data);
		healed = dbl(data, "healed");
		LootStore.useMap(map);
		try {
			build(data);
		} finally {
			LootStore.useMap(null);
		}
		bounds = computeBounds();
		double[] f = map == null || !MapPictures.has(map) ? null : MapPictures.frame(map);
		pictured = f != null;
		frame = f != null ? f : fallbackFrame(bounds);
	}

	@Override
	protected void init() {
		long win = MinecraftClient.getInstance().getWindow().getHandle();
		leftWas = GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
	}

	@Override
	public boolean shouldPause() { return false; }

	@Override
	public void close() {
		if (client != null) client.setScreen(parent);
	}

	private static double[][] readPath(JsonObject d) {
		JsonArray a = d.has("path") && d.get("path").isJsonArray() ? d.getAsJsonArray("path") : new JsonArray();
		List<double[]> out = new ArrayList<>();
		for (JsonElement e : a) {
			if (!e.isJsonArray() || e.getAsJsonArray().size() < 3) continue;
			JsonArray q = e.getAsJsonArray();
			out.add(new double[] { q.get(0).getAsDouble(), q.get(1).getAsDouble(), q.get(2).getAsDouble() });
		}
		return out.toArray(new double[0][]);
	}

	private void build(JsonObject d) {
		List<JsonObject> evs = new ArrayList<>();
		if (d.has("events") && d.get("events").isJsonArray())
			for (JsonElement e : d.getAsJsonArray("events")) if (e.isJsonObject() && e.getAsJsonObject().has("t")) evs.add(e.getAsJsonObject());
		evs.sort(Comparator.comparingLong(o -> num(o, "t")));
		if (path.length > 0) {
			Row r = new Row(L_END, 0, path[0][1], path[0][2]);
			r.glyph = Glyphs.RING;
			r.big = true;
			r.title = "Raid started";
			r.sub = Minimap.mapName(map);
			rows.add(r);
		}
		Map<String, Row> open = new HashMap<>();
		for (JsonObject o : evs) {
			String type = str(o, "type");
			if (type == null) continue;
			long t = num(o, "t");
			double x = dbl(o, "x"), z = dbl(o, "z");
			if (RaidTrace.HIT.equals(type) || RaidTrace.HURT.equals(type)) {
				boolean hit = RaidTrace.HIT.equals(type);
				String who = hit ? str(o, "target") : str(o, "source") != null ? str(o, "source") : str(o, "kind");
				String key = type + "|" + (who == null ? "" : who.toLowerCase(Locale.ROOT));
				Row r = open.get(key);
				if (r == null || t - r.lastT > MERGE) {
					r = new Row(hit ? L_HIT : L_HURT, t, x, z);
					open.put(key, r);
					rows.add(r);
				}
				r.parts.add(o);
				r.lastT = t;
				continue;
			}
			int layer = switch (type) {
				case RaidTrace.SEARCH -> o.has("corpse") ? L_BODY : L_SEARCH;
				case RaidTrace.DOOR -> L_DOOR;
				case RaidTrace.KILL -> L_KILL;
				case RaidTrace.DEATH, RaidTrace.EXTRACT, RaidTrace.LEAVE -> L_END;
				default -> -1;
			};
			if (layer < 0) continue;
			Row r = new Row(layer, t, x, z);
			r.parts.add(o);
			rows.add(r);
		}
		rows.sort(Comparator.comparingLong(r -> r.t));
		for (Row r : rows) {
			describe(r);
			counts[r.layer]++;
		}
		for (int i = 1; i < path.length; i++) {
			double dd = Math.hypot(path[i][1] - path[i - 1][1], path[i][2] - path[i - 1][2]);
			if (dd <= GAP) distance += dd;
		}
		if (path.length > 1) counts[L_PATH] = 1;
	}

	private void describe(Row r) {
		JsonObject o = r.parts.isEmpty() ? null : r.parts.get(0);
		List<Text> extra = new ArrayList<>();
		switch (r.layer) {
			case L_SEARCH, L_BODY -> search(r, o, extra);
			case L_DOOR -> {
				String key = str(o, "key");
				r.glyph = Glyphs.TRIANGLE;
				r.colour = key != null ? 0xFF000000 | PlannerState.keyColour(key) : Ui.GOLD;
				r.title = "Unlocked a door";
				r.sub = str(o, "name") != null ? str(o, "name") : key != null ? ItemView.displayName(key) : "";
			}
			case L_HIT, L_HURT -> strikes(r, extra);
			case L_KILL -> {
				r.glyph = Glyphs.CROSS;
				r.colour = Ui.GOLD;
				r.big = true;
				r.title = "Killed " + nz(str(o, "target"));
				r.sub = nz(str(o, "weapon"));
				link(r, o, "tx", "tz");
				if (!Double.isNaN(r.lx)) extra.add(ItemView.gray("Distance " + metres(Math.hypot(r.lx - r.x, r.lz - r.z))));
			}
			default -> {
				String type = o == null ? null : str(o, "type");
				if (RaidTrace.DEATH.equals(type)) {
					r.glyph = Glyphs.CROSS;
					r.colour = RED;
					r.big = true;
					r.title = "Died";
					String killer = str(o, "killer"), w = str(o, "weapon");
					r.sub = killer == null ? "" : "Put down by " + killer + (w != null ? " with " + w : "");
				} else if (RaidTrace.EXTRACT.equals(type)) {
					r.glyph = Glyphs.PLUS;
					r.colour = GREEN;
					r.big = true;
					r.title = "Extracted";
				} else if (RaidTrace.LEAVE.equals(type)) {
					r.glyph = Glyphs.RING;
					r.colour = Ui.DIM;
					r.big = true;
					r.title = "Disconnected";
				}
			}
		}
		r.tip.add(Text.literal(r.title).withColor(r.colour));
		if (!r.sub.isEmpty()) r.tip.add(ItemView.gray(r.sub));
		r.tip.addAll(extra);
		r.tip.add(ItemView.gray("At " + clock(r.t)));
	}

	private void search(Row r, JsonObject o, List<Text> extra) {
		boolean corpse = r.layer == L_BODY;
		String name = nz(str(o, "name"));
		r.glyph = corpse ? Glyphs.SQUARE : Glyphs.DIAMOND;
		r.title = (corpse ? "Looted " : "Searched ") + (corpse ? name : ContainerAliases.resolve(name));
		JsonArray list = o.has("items") && o.get("items").isJsonArray() ? o.getAsJsonArray("items") : null;
		int n = 0, shown = 0;
		long v = 0;
		Rarity.Info best = Rarity.NONE;
		Map<String, long[]> byKey = new LinkedHashMap<>();
		if (list != null) for (JsonElement e : list) {
			if (!e.isJsonArray() || e.getAsJsonArray().size() < 2) continue;
			JsonArray a = e.getAsJsonArray();
			long[] sum = byKey.computeIfAbsent(a.get(0).getAsString(), k -> new long[] { 0, ItemGroups.NONE });
			sum[0] += a.get(1).getAsInt();
			if (a.size() > 2) sum[1] = (sum[1] == ItemGroups.NONE ? 0 : sum[1]) + a.get(2).getAsLong();
		}
		for (Map.Entry<String, long[]> e : byKey.entrySet()) {
			String key = e.getKey();
			long amt = e.getValue()[0], val = e.getValue()[1];
			n += (int) amt;
			if (val != ItemGroups.NONE) v += val;
			Rarity.Info ri = Rarity.of(key);
			if (ri.rank() > best.rank()) best = ri;
			if (shown++ < 12) {
				String line = "  " + ItemView.displayName(key) + (val != ItemGroups.NONE ? "  " + ItemGroups.money(val) : amt > 1 ? " x" + amt : "");
				extra.add(Text.literal(line).withColor(ri.rank() > 0 ? 0xFF000000 | ri.color() : Ui.SOFT));
			}
		}
		if (shown > 12) extra.add(ItemView.gray("  and " + (shown - 12) + " more"));
		r.colour = corpse ? BODY : best.rank() > 0 ? 0xFF000000 | best.color() : PLAIN;
		r.sub = list == null ? "" : n == 0 ? "Nothing taken" : n + (n == 1 ? " item taken" : " items taken") + (v > 0 ? "  \u00b7  " + ItemGroups.money(v) : "");
		items += n;
		value += v;
	}

	private void strikes(Row r, List<Text> extra) {
		boolean hit = r.layer == L_HIT;
		JsonObject first = r.parts.get(0);
		Set<String> weapons = new LinkedHashSet<>();
		String head = null;
		double sum = 0;
		for (JsonObject p : r.parts) {
			double a = dbl(p, "amount");
			sum += a;
			String w = str(p, "weapon"), h = str(p, "head");
			if (w != null) weapons.add(w);
			if (h != null && (head == null || headRank(h) > headRank(head))) head = h;
			if (r.parts.size() > 1)
				extra.add(ItemView.gray(clock(num(p, "t")) + (w != null ? "  " + w : "") + (a > 0 ? "  \u2212" + hearts(a) : "") + (h != null ? "  " + headLabel(h) : "")));
		}
		r.glyph = Glyphs.CIRCLE;
		r.colour = r.rightColour = hit ? ORANGE : RED;
		String source = str(first, "source");
		boolean saved = !hit && source == null && sum == 0 && "deflected".equals(head);
		if (hit) r.title = "Hit " + nz(str(first, "target"));
		else if (saved) r.title = "Headshot deflected";
		else if (source != null) r.title = "Hurt by " + source;
		else r.title = envLabel(str(first, "kind"));
		List<String> bits = new ArrayList<>();
		if (!weapons.isEmpty()) bits.add(String.join(", ", weapons));
		if (r.parts.size() > 1) bits.add(r.parts.size() + " hits");
		if (saved) bits.add("Your helmet stopped it");
		else if (head != null) bits.add(headLabel(head));
		r.sub = String.join("  \u00b7  ", bits);
		r.right = sum > 0 ? "\u2212" + hearts(sum) : "";
		if (hit) link(r, first, "tx", "tz");
		else { taken += sum; link(r, first, "sx", "sz"); }
		if (!Double.isNaN(r.lx)) extra.add(ItemView.gray("Distance " + metres(Math.hypot(r.lx - r.x, r.lz - r.z))));
	}

	private static void link(Row r, JsonObject o, String kx, String kz) {
		if (o != null && o.has(kx) && o.has(kz)) { r.lx = dbl(o, kx); r.lz = dbl(o, kz); }
	}

	private static int headRank(String h) {
		return switch (h) { case "full" -> 3; case "cushioned" -> 2; default -> 1; };
	}

	private static String headLabel(String h) {
		return switch (h) { case "full" -> "Headshot"; case "cushioned" -> "Headshot cushioned"; case "deflected" -> "Headshot deflected"; default -> h; };
	}

	private static String envLabel(String kind) {
		if (kind == null) return "Damage";
		return switch (kind) {
			case "fall" -> "Fall damage";
			case "lava" -> "Lava";
			case "in_fire", "on_fire", "campfire", "hot_floor" -> "Fire";
			case "drown" -> "Drowning";
			case "starve" -> "Starving";
			case "explosion", "player_explosion" -> "Explosion";
			case "magic", "indirect_magic" -> "Magic";
			case "wither" -> "Wither";
			case "freeze" -> "Freezing";
			case "in_wall" -> "Suffocation";
			case "cactus" -> "Cactus";
			case "out_of_world" -> "The void";
			case "generic", "generic_kill" -> "Damage";
			default -> {
				StringBuilder sb = new StringBuilder();
				for (String w : kind.split("_")) {
					if (w.isEmpty()) continue;
					sb.append(sb.isEmpty() ? Character.toUpperCase(w.charAt(0)) + w.substring(1) : " " + w);
				}
				yield sb.toString();
			}
		};
	}

	private double[] computeBounds() {
		double minX = Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
		for (double[] p : path) { minX = Math.min(minX, p[1]); maxX = Math.max(maxX, p[1]); minZ = Math.min(minZ, p[2]); maxZ = Math.max(maxZ, p[2]); }
		for (Row r : rows) { minX = Math.min(minX, r.x); maxX = Math.max(maxX, r.x); minZ = Math.min(minZ, r.z); maxZ = Math.max(maxZ, r.z); }
		return minX > maxX ? null : new double[] { minX, minZ, maxX, maxZ };
	}

	private static double[] fallbackFrame(double[] b) {
		if (b == null) return new double[] { 0, 0, 256 };
		double ext = Math.max(b[2] - b[0], b[3] - b[1]);
		return new double[] { (b[0] + b[2]) / 2, (b[1] + b[3]) / 2, Math.max(96, ext * 1.3 + 48) };
	}

	private void layout() {
		top = M;
		bottom = height - M;
		int avail = width - 2 * M - 2 * G;
		leftW = Math.max(150, Math.min(230, (int) (avail * 0.26)));
		rightW = Math.max(130, Math.min(170, (int) (avail * 0.22)));
		side = Math.max(80, Math.min(height - M - STRIP - 4 - M, avail - leftW - rightW));
		int total = leftW + side + rightW + 2 * G;
		lx = Math.max(M, (width - total) / 2);
		mapX = lx + leftW + G;
		mapY = M + STRIP + 4;
		rx = mapX + side + G;
		listT = top + 22;
		listB = bottom - 6;
	}

	private void fit() {
		double W = frame[2];
		if (bounds != null) {
			double ext = Math.max(bounds[2] - bounds[0], bounds[3] - bounds[1]) * 1.3 + 24;
			zoom = Math.max(1, Math.min(12, W / ext));
			viewCx = (bounds[0] + bounds[2]) / 2;
			viewCz = (bounds[1] + bounds[3]) / 2;
		} else {
			zoom = 1;
			viewCx = frame[0];
			viewCz = frame[1];
		}
		clampView();
	}

	private void clampView() {
		double half = frame[2] / 2, view = frame[2] / zoom / 2;
		double lim = Math.max(0, half - view);
		viewCx = Math.max(frame[0] - lim, Math.min(frame[0] + lim, viewCx));
		viewCz = Math.max(frame[1] - lim, Math.min(frame[1] + lim, viewCz));
	}

	private double scale() { return side / (frame[2] / zoom); }
	private double sx(double wx, double sc) { return mapX + side / 2.0 + (wx - viewCx) * sc; }
	private double sy(double wz, double sc) { return mapY + side / 2.0 + (wz - viewCz) * sc; }

	private List<Row> shown() {
		List<Row> out = new ArrayList<>();
		for (Row r : rows) if (!hidden[r.layer]) out.add(r);
		return out;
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
		tip = null;
		layout();
		if (!viewSet) { fit(); viewSet = true; }
		TextRenderer tr = textRenderer;
		List<Row> shown = shown();
		Row listHover = null;
		if (Ui.inside(mouseX, mouseY, lx + 6, listT, leftW - 12, listB - listT)) {
			int i = (mouseY - listT + listScroll) / ROW;
			if (i >= 0 && i < shown.size()) listHover = shown.get(i);
		}
		drawStrip(ctx, tr, mouseX, mouseY);
		drawMap(ctx, tr, mouseX, mouseY, shown, listHover);
		drawLeft(ctx, tr, mouseX, mouseY, shown);
		drawRight(ctx, tr, mouseX, mouseY);
		if (tip != null) ItemView.drawTooltip(client, ctx, tip, mouseX, mouseY);
		handleMouse(mouseX, mouseY);
	}

	private String duration() {
		long e = end > 0 ? end : live() ? System.currentTimeMillis() : 0;
		if (e <= 0 || e < start) return "?";
		long s = (e - start) / 1000;
		return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
	}

	private boolean live() {
		return outcome == null && RaidSession.current() != null && RaidSession.current().id.equals(raidId);
	}

	private void drawStrip(DrawContext ctx, TextRenderer tr, int mx, int my) {
		int y = M + 5;
		int bx = mapX + side - 2 * 15 + 1;
		int nw = MapStyles.drawName(ctx, tr, map, Minimap.mapName(map), mapX + 1, y, Ui.WHITE);
		String when = DATE.format(Instant.ofEpochMilli(start).atZone(ZoneId.systemDefault())) + "  \u00b7  " + duration();
		ctx.drawTextWithShadow(tr, tr.trimToWidth(when, Math.max(0, bx - 8 - (mapX + nw + 9))), mapX + 1 + nw + 8, y, Ui.DIM);
		String[] labels = { "\u2212", "+" };
		String[] tips = { "Zoom out", "Zoom in" };
		for (int i = 0; i < 2; i++) {
			int x = bx + i * 15;
			boolean h = Ui.inside(mx, my, x, M, 14, 14);
			Ui.button(ctx, tr, x, M, 14, 14, labels[i], Ui.Kind.NORMAL, h);
			int idx = i;
			button(x, M, 14, 14, () -> {
				zoom = Math.max(1, Math.min(12, zoom * (idx == 1 ? 1.5 : 1 / 1.5)));
				clampView();
			});
			if (h) tip = List.of(Text.literal(tips[i]));
		}
	}

	private void drawMap(DrawContext ctx, TextRenderer tr, int mx, int my, List<Row> shown, Row listHover) {
		double W = frame[2], minX = frame[0] - W / 2, minZ = frame[1] - W / 2, sc = scale();
		int x0 = mapX, y0 = mapY, S = side;
		ctx.fill(x0 - 1, y0 - 1, x0 + S + 1, y0 + S + 1, Ui.BORDER);
		ctx.fill(x0, y0, x0 + S, y0 + S, 0xFF0D0D16);
		ctx.enableScissor(x0, y0, x0 + S, y0 + S);
		if (pictured) {
			int px = (int) Math.round(sx(minX, sc)), py = (int) Math.round(sy(minZ, sc)), ps = (int) Math.round(W * sc);
			Identifier hi = HighResMap.ready(map) ? HighResMap.texture(map) : null;
			int ht = hi == null ? 0 : HighResMap.textureSize(map);
			if (hi != null && ht > 0) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, hi, px, py, 0f, 0f, ps, ps, ht, ht, ht, ht);
			else {
				Identifier tex = MapPictures.texture(map);
				if (tex != null) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, tex, px, py, 0f, 0f, ps, ps, 128, 128, 128, 128);
			}
			ctx.fill(x0, y0, x0 + S, y0 + S, 0x40000000);
		}
		double step = 25;
		while (step * sc < 48) step *= 2;
		for (double gx = Math.ceil(minX / step) * step; gx <= minX + W; gx += step) {
			int lxp = (int) Math.round(sx(gx, sc));
			ctx.fill(lxp, y0, lxp + 1, y0 + S, 0x14FFFFFF);
		}
		for (double gz = Math.ceil(minZ / step) * step; gz <= minZ + W; gz += step) {
			int lyp = (int) Math.round(sy(gz, sc));
			ctx.fill(x0, lyp, x0 + S, lyp + 1, 0x14FFFFFF);
		}
		if (pictured) {
			PlannerScreen.MapInfo info = PlannerScreen.mapInfo(map);
			for (PlannerScreen.MapInfo.Label r : info.regions) Ui.centered(ctx, tr, r.name(), (int) sx(r.x(), sc), (int) sy(r.z(), sc) - 4, 0x80E6E0C8);
			for (PlannerScreen.MapInfo.Label e : info.extracts) {
				double ex = sx(e.x(), sc), ey = sy(e.z(), sc);
				Glyphs.draw(ctx, Glyphs.PLUS, ex, ey, 3, Glyphs.FILL, 0x905CE08A);
				ctx.drawTextWithShadow(tr, e.name(), (int) ex + 6, (int) ey - 4, 0x908CF0A4);
			}
		}

		boolean in = Ui.inside(mx, my, x0, y0, S, S);
		mapHover = null;
		if (in && !dragging) {
			double best = 7 * 7;
			for (Row r : shown) {
				double d2 = Math.pow(sx(r.x, sc) - mx, 2) + Math.pow(sy(r.z, sc) - my, 2);
				if (d2 <= best) { best = d2; mapHover = r; }
			}
		}
		hover = listHover != null ? listHover : mapHover;
		Row focus = hover != null ? hover : selected;
		if (focus != null && hidden[focus.layer]) focus = null;
		if (!hidden[L_PATH]) drawPath(ctx, sc, focus == null ? -1 : focus.lastT);
		if (focus != null && !Double.isNaN(focus.lx)) drawLink(ctx, focus, sc);
		for (int pass = 0; pass <= 4; pass++) {
			for (Row r : shown) {
				if (r == focus || LAYER_PASS[r.layer] != pass) continue;
				icon(ctx, r, sc, false);
			}
		}
		if (focus != null) icon(ctx, focus, sc, true);
		ctx.disableScissor();

		Ui.centered(ctx, tr, "N", x0 + S / 2, y0 + 3, Ui.GOLD);
		if (mapHover != null) tip = mapHover.tip;
		else if (in && !dragging) {
			double wx = viewCx + (mx - (x0 + S / 2.0)) / sc, wz = viewCz + (my - (y0 + S / 2.0)) / sc;
			ctx.drawTextWithShadow(tr, (int) Math.floor(wx) + ", " + (int) Math.floor(wz), x0 + 4, y0 + S - 12, 0xC0FFFFFF);
		}
		if (rows.isEmpty() && path.length == 0) Ui.centered(ctx, tr, "Nothing was recorded for this raid.", x0 + S / 2, y0 + S / 2 - 4, Ui.SOFT);
	}

	private void icon(DrawContext ctx, Row r, double sc, boolean focus) {
		double gx = sx(r.x, sc), gy = sy(r.z, sc);
		if (gx < mapX - 10 || gy < mapY - 10 || gx > mapX + side + 10 || gy > mapY + side + 10) return;
		Glyphs.marker(ctx, r.glyph, gx, gy, r.big ? BIG : ICON, r.colour, focus);
	}

	private void drawPath(DrawContext ctx, double sc, long focusT) {
		int x0 = mapX - 3, y0 = mapY - 3, x1 = mapX + side + 3, y1 = mapY + side + 3;
		double next = 0;
		for (int i = 1; i < path.length; i++) {
			double[] a = path[i - 1], b = path[i];
			if (Math.hypot(b[1] - a[1], b[2] - a[2]) > GAP) { next = 0; continue; }
			double ax = sx(a[1], sc), ay = sy(a[2], sc), bx = sx(b[1], sc), by = sy(b[2], sc);
			double len = Math.hypot(bx - ax, by - ay);
			if (Math.max(ax, bx) < x0 || Math.min(ax, bx) > x1 || Math.max(ay, by) < y0 || Math.min(ay, by) > y1) {
				next = next > len ? next - len : SPACING - ((len - next) % SPACING);
				continue;
			}
			double pos = next;
			while (pos <= len) {
				double f = len == 0 ? 0 : pos / len;
				double px = ax + (bx - ax) * f, py = ay + (by - ay) * f;
				if (px >= x0 && py >= y0 && px <= x1 && py <= y1) {
					boolean dim = focusT >= 0 && a[0] + (b[0] - a[0]) * f > focusT;
					Glyphs.draw(ctx, Glyphs.CIRCLE, px, py, DOT, Glyphs.OUTLINE, dim ? 0x30000000 : 0xA0000000);
					Glyphs.draw(ctx, Glyphs.CIRCLE, px, py, DOT, Glyphs.FILL, (dim ? 0x50000000 : 0xFF000000) | (PATH & 0xFFFFFF));
				}
				pos += SPACING;
			}
			next = pos - len;
		}
	}

	private void drawLink(DrawContext ctx, Row r, double sc) {
		double ax = sx(r.x, sc), ay = sy(r.z, sc), bx = sx(r.lx, sc), by = sy(r.lz, sc);
		double len = Math.hypot(bx - ax, by - ay);
		for (double pos = 3; pos < len - 3; pos += 3) {
			double f = pos / len;
			Glyphs.draw(ctx, Glyphs.CIRCLE, ax + (bx - ax) * f, ay + (by - ay) * f, 0.8, Glyphs.FILL, r.colour);
		}
		Glyphs.marker(ctx, Glyphs.RING, bx, by, 3, r.colour, false);
	}

	private void drawLeft(DrawContext ctx, TextRenderer tr, int mx, int my, List<Row> shown) {
		int x0 = lx, w = leftW, x = x0 + 6, iw = w - 12;
		Ui.panel(ctx, x0, top, x0 + w, bottom);
		ctx.drawTextWithShadow(tr, "Timeline", x + 2, top + 8, Ui.GOLD);
		String c = shown.size() + (shown.size() == 1 ? " event" : " events");
		ctx.drawTextWithShadow(tr, c, x + iw - 2 - tr.getWidth(c), top + 8, Ui.DIM);
		if (shown.isEmpty()) {
			ctx.drawTextWithShadow(tr, "Nothing to show.", x + 2, listT + 4, Ui.DIM);
			return;
		}
		int contentH = shown.size() * ROW, viewH = listB - listT;
		if (scrollToSelected && selected != null) {
			int idx = shown.indexOf(selected);
			if (idx >= 0 && (idx * ROW < listScroll || (idx + 1) * ROW > listScroll + viewH)) listScroll = idx * ROW - (viewH - ROW) / 2;
		}
		scrollToSelected = false;
		listScroll = Math.max(0, Math.min(listScroll, Math.max(0, contentH - viewH)));
		ctx.enableScissor(x0 + 2, listT, x0 + w - 2, listB);
		int y = listT - listScroll;
		for (int i = 0; i < shown.size(); i++, y += ROW) {
			if (y + ROW <= listT || y >= listB) continue;
			Row r = shown.get(i);
			boolean sel = r == selected;
			if (sel) Ui.pill(ctx, x, y, iw, ROW - 1, SEL_BG, SEL_EDGE);
			else if (r == hover) ctx.fill(x, y, x + iw, y + ROW - 1, 0x18FFFFFF);
			else if (i % 2 == 0) ctx.fill(x, y, x + iw, y + ROW - 1, 0x0AFFFFFF);
			String time = clock(r.t);
			ctx.drawTextWithShadow(tr, time, x + 30 - tr.getWidth(time), y + 8, Ui.DIM);
			Glyphs.marker(ctx, r.glyph, x + 40, y + 11.5, ICON, r.colour, false);
			int tx = x + 50, tw = x + iw - 4 - tx;
			int rw = r.right.isEmpty() ? 0 : tr.getWidth(r.right) + 6;
			ctx.drawTextWithShadow(tr, tr.trimToWidth(r.title, Math.max(0, tw - rw)), tx, y + 3, sel ? Ui.GOLD : Ui.WHITE);
			if (!r.sub.isEmpty()) ctx.drawTextWithShadow(tr, tr.trimToWidth(r.sub, tw), tx, y + 13, Ui.DIM);
			if (rw > 0) ctx.drawTextWithShadow(tr, r.right, x + iw - 4 - tr.getWidth(r.right), y + 3, r.rightColour);
			if (y >= listT && y + ROW <= listB) button(x, y, iw, ROW, () -> selected = selected == r ? null : r);
		}
		ctx.disableScissor();
		if (contentH > viewH) {
			int bh = Math.max(10, viewH * viewH / contentH);
			int by = listT + (viewH - bh) * listScroll / Math.max(1, contentH - viewH);
			ctx.fill(x0 + w - 3, by, x0 + w - 2, by + bh, 0x60FFFFFF);
		}
		if (hover != null && hover != mapHover) tip = hover.tip;
	}

	private void drawRight(DrawContext ctx, TextRenderer tr, int mx, int my) {
		int x0 = rx, w = rightW, x = x0 + 6, iw = w - 12;
		Ui.panel(ctx, x0, top, x0 + w, bottom);
		String out;
		int oc;
		if (RaidSession.EXTRACTED.equals(outcome)) { out = "Extracted"; oc = GREEN; }
		else if (RaidSession.DIED.equals(outcome)) { out = "Died"; oc = RED; }
		else if (RaidSession.DISCONNECTED.equals(outcome)) { out = "Disconnected"; oc = 0xFF9A9AAE; }
		else if (live()) { out = "In progress"; oc = Ui.GOLD; }
		else { out = "Unknown"; oc = 0xFF9A9AAE; }
		ctx.drawTextWithShadow(tr, out, x + 2, top + 8, oc);
		String dur = duration();
		ctx.drawTextWithShadow(tr, dur, x + iw - 2 - tr.getWidth(dur), top + 8, Ui.DIM);

		int backY = bottom - 6 - 18;
		int y = top + 24;
		y = stat(ctx, tr, x, y, iw, "Containers", String.valueOf(counts[L_SEARCH]));
		if (counts[L_BODY] > 0) y = stat(ctx, tr, x, y, iw, "Bodies looted", String.valueOf(counts[L_BODY]));
		y = stat(ctx, tr, x, y, iw, "Items taken", String.valueOf(items));
		if (value > 0) y = stat(ctx, tr, x, y, iw, "Money taken", ItemGroups.money(value));
		y = stat(ctx, tr, x, y, iw, "Kills", String.valueOf(counts[L_KILL]));
		y = stat(ctx, tr, x, y, iw, "Damage taken", hearts(taken));
		y = stat(ctx, tr, x, y, iw, "Health healed", hearts(healed));
		y = stat(ctx, tr, x, y, iw, "Distance", metres(distance));
		ctx.fill(x, y + 3, x + iw, y + 4, 0xFF2A2A40);
		y += 9;
		ctx.drawTextWithShadow(tr, "Legend", x + 2, y, Ui.GOLD);
		y += 12;
		for (int l = 0; l < LAYERS.length; l++) {
			if (counts[l] == 0) continue;
			if (y + LEG > backY - 4) break;
			boolean off = hidden[l], hov = Ui.inside(mx, my, x, y, iw, LEG);
			if (hov) ctx.fill(x, y, x + iw, y + LEG, 0x18FFFFFF);
			int col = off ? OFF : LAYER_COLOUR[l];
			if (l == L_PATH) for (int k = 0; k < 3; k++) {
				Glyphs.draw(ctx, Glyphs.CIRCLE, x + 3 + k * 4, y + 7, DOT, Glyphs.OUTLINE, 0xA0000000);
				Glyphs.draw(ctx, Glyphs.CIRCLE, x + 3 + k * 4, y + 7, DOT, Glyphs.FILL, col);
			}
			else Glyphs.marker(ctx, LAYER_GLYPH[l], x + 7, y + 7, ICON, col, false);
			String count = l == L_PATH ? metres(distance) : String.valueOf(counts[l]);
			int cw = tr.getWidth(count);
			ctx.drawTextWithShadow(tr, tr.trimToWidth(LAYERS[l], iw - 20 - cw - 4), x + 17, y + 3, off ? Ui.DIM : Ui.SOFT);
			ctx.drawTextWithShadow(tr, count, x + iw - 2 - cw, y + 3, Ui.DIM);
			int layer = l;
			button(x, y, iw, LEG, () -> hidden[layer] = !hidden[layer]);
			if (hov) tip = List.of(Text.literal(LAYERS[l]), ItemView.gray(off ? "Click to show it again" : "Click to hide it"));
			y += LEG;
		}
		boolean hb = Ui.inside(mx, my, x, backY, iw, 18);
		Ui.button(ctx, tr, x, backY, iw, 18, "Back", Ui.Kind.NORMAL, hb);
		button(x, backY, iw, 18, this::close);
	}

	private int stat(DrawContext ctx, TextRenderer tr, int x, int y, int w, String label, String value) {
		ctx.drawTextWithShadow(tr, label, x + 2, y, Ui.DIM);
		ctx.drawTextWithShadow(tr, value, x + w - 2 - tr.getWidth(value), y, Ui.WHITE);
		return y + STAT;
	}

	private void button(int x, int y, int w, int h, Runnable r) {
		clickBoxes.add(new int[] { x, y, w, h });
		clicks.add(r);
	}

	private void handleMouse(int mx, int my) {
		long win = MinecraftClient.getInstance().getWindow().getHandle();
		boolean left = GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
		boolean pressed = left && !leftWas;
		leftWas = left;
		if (pressed) {
			for (int i = clickBoxes.size() - 1; i >= 0; i--) {
				int[] b = clickBoxes.get(i);
				if (Ui.inside(mx, my, b[0], b[1], b[2], b[3])) { clicks.get(i).run(); return; }
			}
			if (Ui.inside(mx, my, mapX, mapY, side, side)) {
				if (mapHover != null) {
					selected = selected == mapHover ? null : mapHover;
					scrollToSelected = true;
					return;
				}
				dragging = true;
				dragX = mx;
				dragY = my;
			}
		}
		if (dragging) {
			if (!left) dragging = false;
			else if (mx != dragX || my != dragY) {
				double sc = scale();
				viewCx -= (mx - dragX) / sc;
				viewCz -= (my - dragY) / sc;
				clampView();
				dragX = mx;
				dragY = my;
			}
		}
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		int mx = (int) mouseX, my = (int) mouseY;
		if (mx < lx + leftW) { listScroll -= (int) Math.signum(verticalAmount) * ROW; return true; }
		if (!Ui.inside(mx, my, mapX, mapY, side, side)) return true;
		double before = scale();
		double wx = viewCx + (mouseX - (mapX + side / 2.0)) / before, wz = viewCz + (mouseY - (mapY + side / 2.0)) / before;
		zoom = Math.max(1, Math.min(12, zoom * (verticalAmount > 0 ? 1.25 : 0.8)));
		double after = scale();
		viewCx = wx - (mouseX - (mapX + side / 2.0)) / after;
		viewCz = wz - (mouseY - (mapY + side / 2.0)) / after;
		clampView();
		return true;
	}

	private static String clock(long ms) {
		long s = Math.max(0, ms / 1000);
		return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
	}

	private static String hearts(double health) {
		double h = Math.round(health / 2 * 10) / 10.0;
		String s = h == Math.rint(h) ? String.valueOf((long) h) : String.format(Locale.ROOT, "%.1f", h);
		return s + "\u2665";
	}

	private static String metres(double d) {
		return d >= 1000 ? String.format(Locale.ROOT, "%.1f km", d / 1000) : Math.round(d) + " m";
	}

	private static String nz(String s) { return s == null ? "" : s; }

	private static String str(JsonObject o, String k) {
		return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
	}

	private static long num(JsonObject o, String k) {
		try {
			return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsLong() : 0;
		} catch (Throwable t) {
			return 0;
		}
	}

	private static double dbl(JsonObject o, String k) {
		try {
			return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsDouble() : 0;
		} catch (Throwable t) {
			return 0;
		}
	}
}
