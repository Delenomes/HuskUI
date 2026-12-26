package dev.delenomes.huskui;

import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import org.joml.Matrix3x2fStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class StashViewerScreen extends net.minecraft.client.gui.screen.Screen {
	private static final int SLOT = 18, CARD_W = 9 * SLOT + 8, HEAD = 20, GAP = 6, PAD = 4;
	private static final int TOP = 34, RW = 180;
	private static final long[] PRICE_STEPS = { 0, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000, 25000, 50000, 100000 };
	private static final String[] RARITY_LABEL = { "Com", "Unc", "Rare", "Epic", "Leg", "Exo" };
	private static final String[] RARITY_NAME = { "Common", "Uncommon", "Rare", "Epic", "Legendary", "Exotic" };
	private static final int[] RARITY_COLOR = { 0xFFB7B7B7, 0xFF5FD07A, 0xFF4DA6FF, 0xFFB987FF, 0xFFFFE599, 0xFFFF4A2A };
	private static final Pattern RARITY_TAG = Pattern.compile("\\[(Common|Uncommon|Rare|Epic|Legendary|Exotic|Mythic)\\]", Pattern.CASE_INSENSITIVE);
	private static final Pattern SELLS = Pattern.compile("Sells for \\$([\\d,]+)");
	private static final Pattern USAGE = Pattern.compile("(\\d+)\\s*/\\s*(\\d+)\\s*(slots used|sets complete)");
	private static final Pattern HUSK_ID = Pattern.compile("husk:id\"?\\s*:\\s*\"([^\"]+)\"");
	private static final float HUE0 = (float) Math.random();
	private static final String TO_VIEWER = "HuskUI view";
	private static final int C_RESET = 0, C_DUPES = 1, C_ITEM = 2, C_STACK = 3, C_RARITY = 4, C_TYPE = C_RARITY + RARITY_LABEL.length;
	private static final int TRACK_X = 10, TRACK_W = 160, TYPE_COLOR = 0xFF8CC4FF;
	private static final int HL_FULL = 96, HL_COMPACT = 76, INV_FULL = 108, INV_COMPACT = 100;

	private static String query = "";
	private static boolean showDupes = false;
	private static final boolean[] rarity = new boolean[RARITY_LABEL.length];
	private static int priceLo = 0, priceHi = PRICE_STEPS.length - 1;
	private static boolean stackPrice;
	private static boolean[] types = new boolean[0];

	private final GenericContainerScreen hub;
	private final List<Card> cards = new ArrayList<>();
	private final List<ButtonWidget> cardButtons = new ArrayList<>();
	private final java.util.Map<String, List<String>> dupeWhere = new java.util.HashMap<>();
	private final ItemStack[] inv = new ItemStack[LootDump.SLOTS];
	private final boolean[] invLit = new boolean[LootDump.SLOTS];
	private TextFieldWidget search;
	private int scroll, contentH;
	private boolean backdropDrawn;
	private boolean hubWasEmpty;
	private int lit;
	private Card hoverCard;
	private int hoverSlot = -1, hoverInv = -1;
	private boolean rightWasDown, leftWasDown;
	private int drag = -1;
	private int sLeft, sRight, sepX, cols = 1, colX, colTop, colHL;
	private float cs = 1f;
	private int lmx, lmy, ctlHover = -1;

	private static final class Card {
		StashCache.Storage s;
		int x, y, w, h;
		String[] keys;
		int[] dupe, rank, type;
		long[] price;
		boolean[] lit;
		int shown;
	}

	private static final class Chip extends ButtonWidget {
		private final int color;
		private final BooleanSupplier selected;

		Chip(int x, int y, int w, int h, String label, int color, BooleanSupplier selected, PressAction onPress) {
			super(x, y, w, h, net.minecraft.text.Text.literal(label), onPress, DEFAULT_NARRATION_SUPPLIER);
			this.color = color;
			this.selected = selected;
			setAlpha(0f);
		}

		@Override
		public void drawIcon(DrawContext ctx, int mouseX, int mouseY, float delta) {
			drawChip(ctx, MinecraftClient.getInstance().textRenderer, getX(), getY(), getWidth(), getHeight(),
					getMessage().getString(), color, selected.getAsBoolean(), isHovered());
		}
	}

	private static void drawChip(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h, String label, int color, boolean on, boolean hover) {
		int bg = on ? 0x60000000 | (color & 0xFFFFFF) : hover ? 0xFF2A2A40 : 0xFF1B1B2B;
		Ui.pill(ctx, x, y, w, h, bg, on ? color : 0xFF3A3A55);
		String t = tr.trimToWidth(label, w - 4);
		Ui.centered(ctx, tr, t, x + w / 2, y + (h - 8) / 2 + 1, on ? Ui.WHITE : color);
	}

	StashViewerScreen(GenericContainerScreen hub) {
		super(Text.literal("Stash"));
		this.hub = hub;
	}

	static void tick(MinecraftClient c) {
		if (c.player == null || !HuskGate.display()) return;
		if (!(c.currentScreen instanceof GenericContainerScreen gs) || !StashCache.isHub(gs)) return;
		if (Tracking.stashViewer()) toViewer(c, gs);
		else addSwitch(c, gs);
	}

	private static void toViewer(MinecraftClient c, GenericContainerScreen gs) {
		StashCache.noteHub(gs.getScreenHandler().syncId);
		c.setScreen(new StashViewerScreen(gs));
	}

	private static void addSwitch(MinecraftClient c, GenericContainerScreen gs) {
		List<ClickableWidget> buttons = Screens.getButtons(gs);
		for (ClickableWidget w : buttons) if (w instanceof StyledButton && TO_VIEWER.equals(w.getMessage().getString())) return;
		int panelH = 114 + gs.getScreenHandler().getRows() * 18;
		int x0 = (gs.width - 176) / 2, y0 = (gs.height - panelH) / 2;
		int bx = y0 >= 22 ? x0 + 176 - 84 : x0 + 176 + 4, by = y0 >= 22 ? y0 - 22 : y0;
		buttons.add(new StyledButton(bx, by, 84, 18, TO_VIEWER, Ui.Kind.NORMAL, b -> {
			Tracking.setStashViewer(true);
			toViewer(c, gs);
		}));
	}

	private boolean live() {
		MinecraftClient c = MinecraftClient.getInstance();
		return hub != null && c.player != null && c.player.currentScreenHandler == hub.getScreenHandler();
	}

	private int px0() { return 8; }
	private int px1() { return width - 8; }
	private int sx0() { return sLeft; }
	private int sx1() { return sRight; }
	private int areaTop() { return TOP; }
	private int areaBottom() { return height - 28; }
	private boolean compact() { return areaBottom() - (areaTop() - 2) < HL_FULL + 4 + INV_FULL; }
	private int hlH() { return compact() ? HL_COMPACT : HL_FULL; }
	private int invH() { return compact() ? INV_COMPACT : INV_FULL; }
	private int priceY() { return compact() ? 33 : 52; }
	private int trackY() { return compact() ? 46 : 66; }
	private static int typeCount() { return ItemTypes.groups().size(); }

	private int[] ctl(int id) {
		boolean c = compact();
		if (id == C_RESET) return c ? new int[] { 48, 2, 34, 13 } : new int[] { 140, 4, 34, 12 };
		if (id == C_DUPES) return c ? new int[] { 6, 2, 40, 13 } : new int[] { 6, 18, 56, 13 };
		if (id == C_ITEM) return new int[] { 100, c ? 2 : 18, 36, 13 };
		if (id == C_STACK) return new int[] { 138, c ? 2 : 18, 36, 13 };
		if (id < C_TYPE) return new int[] { 6 + (id - C_RARITY) * 28, c ? 17 : 35, 26, 13 };
		int n = Math.max(1, typeCount()), gap = n > 1 ? Math.max(2, (166 - n * 18) / (n - 1)) : 0;
		int x0 = 6 + (166 - (n * 18 + (n - 1) * gap)) / 2;
		return new int[] { x0 + (id - C_TYPE) * (18 + gap), c ? 55 : 74, 18, 18 };
	}
	private int invPad() { return compact() ? 3 : 5; }
	private int invGap() { return compact() ? 2 : 4; }
	private int hlTop() { return Math.max(0, (colHL - hlH() - 4 - invH()) / 3); }
	private int invTop() { return colHL - hlTop() - invH(); }

	private void layout() {
		int gui = Math.max(1, (int) Math.round(MinecraftClient.getInstance().getWindow().getScaleFactor()));
		int availH = areaBottom() - (areaTop() - 2), need = hlH() + 4 + invH();
		int inner0 = px0() + 6, inner1 = px1() - 8;
		cols = Math.max(1, (inner1 - inner0 - RW - 12 + GAP) / (CARD_W + GAP));
		int storW = cols * CARD_W + (cols - 1) * GAP;
		int freeW = inner1 - inner0 - storW - 12;
		float s = 1f;
		for (int k = gui + 1; RW * (k / (float) gui) <= freeW && need * (k / (float) gui) <= availH; k++) s = k / (float) gui;
		cs = s;
		colX = inner1 - Math.round(RW * s);
		colTop = areaTop() - 2;
		colHL = (int) Math.floor(availH / s);
		sepX = colX - 7;
		sLeft = inner0 + Math.max(0, (sepX - 4 - inner0 - storW) / 2);
		sRight = sLeft + storW;
	}

	@Override
	protected void init() {
		if (types.length != typeCount()) types = new boolean[typeCount()];
		cards.clear();
		cardButtons.clear();
		List<StashCache.Storage> list = live() ? StashCache.readHub(hub.getScreenHandler()) : StashCache.all();
		if (list.isEmpty()) list = StashCache.all();

		layout();
		int x0 = sx0();
		int[] colY = new int[cols];
		for (StashCache.Storage s : list) {
			Card c = new Card();
			c.s = s;
			c.w = CARD_W;
			c.h = HEAD + s.rows * SLOT + PAD + 2;
			int col = 0;
			for (int i = 1; i < cols; i++) if (colY[i] < colY[col]) col = i;
			c.x = x0 + col * (CARD_W + GAP);
			c.y = colY[col];
			colY[col] += c.h + GAP;
			cards.add(c);
		}
		contentH = 0;
		for (int y : colY) contentH = Math.max(contentH, y);
		scroll = Math.max(0, Math.min(scroll, Math.max(0, contentH - (areaBottom() - areaTop()))));

		int sw = 160, sx = Math.max(px0() + 66, (sx0() + sx1()) / 2 - sw / 2);
		search = new TextFieldWidget(textRenderer, sx, 11, sw, 16, Text.literal("Search"));
		search.setMaxLength(60);
		search.setPlaceholder(Text.literal("Search your stash...").withColor(Ui.DIM));
		search.setText(query);
		search.setChangedListener(q -> { query = q; recount(); });
		addDrawableChild(search);
		addDrawableChild(new StyledButton(sx - 20, 11, 16, 16, "x", Ui.Kind.DANGER, b -> search.setText("")));

		prepare();
		findDupes();
		recount();

		int by = height - 24;
		if (live()) {
			addDrawableChild(new StyledButton(px0() + 8, by, 100, 18, "Server search", Ui.Kind.BLUE, b -> clickHub(13)));
			addDrawableChild(new StyledButton(px0() + 112, by, 100, 18, "Vanilla menu", Ui.Kind.NORMAL, b -> {
				Tracking.setStashViewer(false);
				client.setScreen(hub);
			}));
		}
		addDrawableChild(new StyledButton(px1() - 8 - 60, 11, 60, 16, "Done", Ui.Kind.NORMAL, b -> close()));
		if (live()) {
			int dy = colTop + Math.round((colHL - hlTop()) * cs) + 4, dx = colX + Math.round(RW * cs) / 2 - 52;
			ButtonWidget dumpBtn = addDrawableChild(new Chip(dx, dy, 84, 18, "Loot dump", 0xFF8CF0A4, LootDump::on, b -> LootDump.toggle()));
			ButtonWidget ignoreBtn = addDrawableChild(new Chip(dx + 86, dy, 18, 18, "x", 0xFFFF8A94, LootDump::picking, b -> LootDump.togglePicking()));
			ignoreBtn.setTooltip(Tooltip.of(Text.literal("Pick slots to ignore in Loot Dump mode")));
			dumpBtn.setTooltip(Tooltip.of(Text.literal("Outline which inventory items go in which storage")));
			for (Card c : cards) {
				StashCache.Storage s = c.s;
				ClickZone b = new ClickZone(c.x, 0, c.w, c.h, btn -> open(s));
				cardButtons.add(b);
				addDrawableChild(b);
			}
		}
		layoutButtons();
		hubWasEmpty = live() && StashCache.readHub(hub.getScreenHandler()).isEmpty();
	}

	@Override
	public void tick() {
		super.tick();
		refreshInv();
		if (!live()) return;
		boolean empty = StashCache.readHub(hub.getScreenHandler()).isEmpty();
		if (hubWasEmpty && !empty) clearAndInit();
	}

	private void layoutButtons() {
		for (int i = 0; i < cardButtons.size(); i++) {
			Card c = cards.get(i);
			ButtonWidget b = cardButtons.get(i);
			int y = areaTop() + c.y - scroll;
			int top = Math.max(y, areaTop()), bottom = Math.min(y + c.h, areaBottom());
			boolean in = bottom - top >= 4;
			b.setY(top);
			b.setHeight(Math.max(1, bottom - top));
			b.visible = in;
			b.active = in;
		}
	}

	private static boolean rarityActive() {
		for (boolean b : rarity) if (b) return true;
		return false;
	}

	private static boolean priceActive() { return priceLo > 0 || priceHi < PRICE_STEPS.length - 1; }

	private static boolean typeActive() {
		for (boolean b : types) if (b) return true;
		return false;
	}

	private static boolean filtering() { return !query.trim().isEmpty() || showDupes || rarityActive() || priceActive() || typeActive(); }

	private static boolean passes(ItemStack st, int rank, long unit, boolean dupe, int type, String q) {
		if (showDupes && !dupe) return false;
		if (typeActive() && (type < 0 || type >= types.length || !types[type])) return false;
		if (rarityActive() && (rank < 1 || !rarity[Math.min(rank, rarity.length) - 1])) return false;
		if (priceActive()) {
			if (unit < 0) return false;
			long v = stackPrice ? unit * st.getCount() : unit;
			long lo = PRICE_STEPS[priceLo];
			if (v < lo) return false;
			if (priceHi < PRICE_STEPS.length - 1 && v > PRICE_STEPS[priceHi]) return false;
		}
		return q.isEmpty() || matches(st, q);
	}

	private void prepare() {
		for (Card c : cards) {
			c.keys = null;
			c.rank = null;
			c.type = null;
			c.price = null;
			if (!c.s.seen) continue;
			ItemStack[] stacks = c.s.stacks();
			c.keys = new String[stacks.length];
			c.rank = new int[stacks.length];
			c.type = new int[stacks.length];
			c.price = new long[stacks.length];
			for (int i = 0; i < stacks.length; i++) {
				if (stacks[i] == null) continue;
				c.keys[i] = dupeKey(stacks[i]);
				c.rank[i] = rankOf(stacks[i]);
				c.type[i] = ItemTypes.typeOf(stacks[i]);
				c.price[i] = priceOf(stacks[i]);
			}
		}
	}

	private void recount() {
		String q = query.trim().toLowerCase(Locale.ROOT);
		lit = 0;
		for (Card c : cards) {
			c.shown = 0;
			c.lit = null;
			if (!c.s.seen) continue;
			ItemStack[] stacks = c.s.stacks();
			c.lit = new boolean[stacks.length];
			for (int i = 0; i < stacks.length; i++) {
				if (stacks[i] == null) continue;
				c.lit[i] = passes(stacks[i], c.rank[i], c.price[i], c.dupe != null && c.dupe[i] != 0, c.type[i], q);
				if (c.lit[i]) c.shown++;
			}
			lit += c.shown;
		}
		refreshInv();
	}

	private void refreshInv() {
		MinecraftClient c = MinecraftClient.getInstance();
		String q = query.trim().toLowerCase(Locale.ROOT);
		boolean f = filtering();
		for (int id = 0; id < LootDump.SLOTS; id++) {
			ItemStack st = LootDump.stack(c, id);
			inv[id] = st == null || st.isEmpty() ? null : st;
			invLit[id] = inv[id] != null && f && passes(inv[id], rankOf(inv[id]), priceOf(inv[id]), dupeWhere.containsKey(String.valueOf(dupeKey(inv[id]))), ItemTypes.typeOf(inv[id]), q);
		}
	}

	private void findDupes() {
		dupeWhere.clear();
		java.util.Map<String, java.util.Set<Card>> where = new java.util.HashMap<>();
		for (Card c : cards) {
			if (c.keys == null) continue;
			for (String k : c.keys) if (k != null) where.computeIfAbsent(k, x -> new java.util.LinkedHashSet<>()).add(c);
		}
		List<String> groups = new ArrayList<>();
		for (var e : where.entrySet()) if (e.getValue().size() > 1) groups.add(e.getKey());
		java.util.Collections.sort(groups);
		java.util.Map<String, Integer> color = new java.util.HashMap<>();
		for (int g = 0; g < groups.size(); g++) {
			float hue = (HUE0 + g * 0.618034f) % 1f;
			float sat = g % 3 == 1 ? 0.55f : 0.85f, val = g % 2 == 1 ? 0.85f : 1f;
			color.put(groups.get(g), 0xFF000000 | hsv(hue, sat, val));
			List<String> names = new ArrayList<>();
			for (Card c : where.get(groups.get(g))) names.add(c.s.name);
			dupeWhere.put(groups.get(g), names);
		}
		for (Card c : cards) {
			c.dupe = null;
			if (c.keys == null) continue;
			c.dupe = new int[c.keys.length];
			for (int i = 0; i < c.keys.length; i++) if (c.keys[i] != null) c.dupe[i] = color.getOrDefault(c.keys[i], 0);
		}
	}

	static boolean isGear(ItemStack st) {
		if (st.isOf(net.minecraft.item.Items.ENCHANTED_BOOK)) return true;
		if (st.contains(net.minecraft.component.DataComponentTypes.MAX_DAMAGE)) return true;
		var lore = st.get(net.minecraft.component.DataComponentTypes.LORE);
		if (lore != null) for (Text t : lore.lines()) {
			String l = t.getString();
			if (l.contains("[Weapon]") || l.contains("[Tool]")) return true;
		}
		return false;
	}

	static String dupeKey(ItemStack st) {
		if (isGear(st)) return null;
		StringBuilder k = new StringBuilder(net.minecraft.registry.Registries.ITEM.getId(st.getItem()).toString());
		String data = "";
		try {
			var d = st.get(net.minecraft.component.DataComponentTypes.CUSTOM_DATA);
			if (d != null) data = d.copyNbt().toString();
		} catch (Throwable ignored) {}
		Matcher m = HUSK_ID.matcher(data);
		if (m.find()) k.append('|').append(m.group(1));
		for (var type : List.of(net.minecraft.component.DataComponentTypes.POTION_CONTENTS,
				net.minecraft.component.DataComponentTypes.STORED_ENCHANTMENTS, net.minecraft.component.DataComponentTypes.ENCHANTMENTS)) {
			Object v = st.get(type);
			if (v != null) k.append('|').append(v);
		}
		if (data.contains("husk:fir")) k.append("|FIR");
		return k.toString();
	}

	static int rankOf(ItemStack st) {
		var lore = st.get(net.minecraft.component.DataComponentTypes.LORE);
		if (lore == null) return 0;
		for (Text t : lore.lines()) {
			Matcher m = RARITY_TAG.matcher(t.getString());
			if (!m.find()) continue;
			String r = m.group(1).toLowerCase(Locale.ROOT);
			return switch (r) {
				case "common" -> 1;
				case "uncommon" -> 2;
				case "rare" -> 3;
				case "epic" -> 4;
				case "legendary" -> 5;
				default -> 6;
			};
		}
		return 0;
	}

	static long priceOf(ItemStack st) {
		var lore = st.get(net.minecraft.component.DataComponentTypes.LORE);
		if (lore != null) for (Text t : lore.lines()) {
			Matcher m = SELLS.matcher(t.getString());
			if (m.find()) {
				try { return Long.parseLong(m.group(1).replace(",", "")); } catch (NumberFormatException ignored) {}
			}
		}
		long note = ItemGroups.valueOf(st, null);
		return note == ItemGroups.NONE ? -1 : note;
	}

	private static int hsv(float h, float s, float v) {
		float r, g, b;
		int i = (int) (h * 6) % 6;
		float f = h * 6 - (int) (h * 6), p = v * (1 - s), q = v * (1 - f * s), t = v * (1 - (1 - f) * s);
		switch (i) {
			case 0 -> { r = v; g = t; b = p; }
			case 1 -> { r = q; g = v; b = p; }
			case 2 -> { r = p; g = v; b = t; }
			case 3 -> { r = p; g = q; b = v; }
			case 4 -> { r = t; g = p; b = v; }
			default -> { r = v; g = p; b = q; }
		}
		return ((int) (r * 255) << 16) | ((int) (g * 255) << 8) | (int) (b * 255);
	}

	private static boolean matches(ItemStack st, String q) {
		for (Text t : ItemView.tooltipOf(st)) if (t.getString().toLowerCase(Locale.ROOT).contains(q)) return true;
		return false;
	}

	private void open(StashCache.Storage s) {
		if (!live() || s.hubSlot < 0) return;
		if (hoverCard != null && hoverCard.s == s && hoverSlot >= 0 && s.seen) {
			ItemStack[] stacks = s.stacks();
			if (hoverSlot < stacks.length && stacks[hoverSlot] != null) StashCache.requestPickup(s.id, hoverSlot, stacks[hoverSlot], shiftDown());
		}
		clickHub(s.hubSlot);
	}

	private static boolean shiftDown() {
		long w = MinecraftClient.getInstance().getWindow().getHandle();
		return GLFW.glfwGetKey(w, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(w, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
	}

	private void pollMouse(int mx, int my) {
		long w = MinecraftClient.getInstance().getWindow().getHandle();
		boolean right = GLFW.glfwGetMouseButton(w, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
		boolean left = GLFW.glfwGetMouseButton(w, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
		boolean rightPressed = right && !rightWasDown, leftPressed = left && !leftWasDown;
		rightWasDown = right;
		leftWasDown = left;

		if (rightPressed && search != null) {
			ItemStack st = null;
			if (hoverCard != null && hoverSlot >= 0) {
				ItemStack[] stacks = hoverCard.s.stacks();
				if (hoverSlot < stacks.length) st = stacks[hoverSlot];
			} else if (hoverInv >= 0) st = inv[hoverInv];
			if (st != null) search.setText(st.getName().getString());
		}

		if (leftPressed && LootDump.picking() && hoverInv >= 0) {
			Tracking.toggleDumpIgnored(hoverInv);
			if (LootDump.on()) LootDump.refresh(MinecraftClient.getInstance());
		}
		if (leftPressed && ctlHover >= 0) pressControl(ctlHover);

		int last = PRICE_STEPS.length - 1;
		if (leftPressed && Ui.inside(lmx, lmy - hlTop(), TRACK_X - 5, trackY() - 6, TRACK_W + 10, 14)) {
			int pos = stepAt(lmx, TRACK_X, TRACK_W);
			drag = pos <= priceLo ? 0 : pos >= priceHi ? 1 : pos - priceLo <= priceHi - pos ? 0 : 1;
		}
		if (!left) drag = -1;
		if (drag >= 0) {
			int pos = stepAt(lmx, TRACK_X, TRACK_W);
			int lo = priceLo, hi = priceHi;
			if (drag == 0) priceLo = Math.max(0, Math.min(pos, priceHi - 1));
			else priceHi = Math.min(last, Math.max(pos, priceLo + 1));
			if (lo != priceLo || hi != priceHi) recount();
		}
	}

	private void pressControl(int id) {
		switch (id) {
			case C_RESET -> {
				showDupes = false;
				java.util.Arrays.fill(rarity, false);
				java.util.Arrays.fill(types, false);
				priceLo = 0;
				priceHi = PRICE_STEPS.length - 1;
			}
			case C_DUPES -> showDupes = !showDupes;
			case C_ITEM -> stackPrice = false;
			case C_STACK -> stackPrice = true;
			default -> {
				if (id < C_TYPE) rarity[id - C_RARITY] = !rarity[id - C_RARITY];
				else types[id - C_TYPE] = !types[id - C_TYPE];
			}
		}
		recount();
	}

	private int controlAt(int x, int y) {
		if (!Ui.inside(x, y, 0, 0, RW, hlH())) return -1;
		for (int i = 0; i < C_TYPE + types.length; i++) {
			int[] r = ctl(i);
			if (Ui.inside(x, y, r[0], r[1], r[2], r[3])) return i;
		}
		return -1;
	}

	private static int stepAt(int mx, int tx, int tw) {
		int last = PRICE_STEPS.length - 1;
		return Math.max(0, Math.min(last, Math.round((mx - tx) * (float) last / tw)));
	}

	private void clickHub(int slot) {
		MinecraftClient c = MinecraftClient.getInstance();
		if (!live() || c.interactionManager == null) return;
		ScreenHandler h = hub.getScreenHandler();
		if (slot < 0 || slot >= h.slots.size()) return;
		c.interactionManager.clickSlot(h.syncId, slot, 0, SlotActionType.PICKUP, c.player);
	}

	@Override
	public void close() {
		if (live() && client != null && client.player != null) client.player.closeHandledScreen();
		else super.close();
	}

	@Override
	public boolean shouldPause() { return false; }

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		int max = Math.max(0, contentH - (areaBottom() - areaTop()));
		int ns = Math.max(0, Math.min(max, scroll - (int) Math.signum(verticalAmount) * 30));
		if (ns != scroll) { scroll = ns; layoutButtons(); }
		return true;
	}

	@Override
	public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
		if (backdropDrawn) return;
		backdropDrawn = true;
		ctx.fillGradient(0, 0, width, height, 0xC0101018, 0xD0080810);
	}

	@Override
	public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
		TextRenderer tr = textRenderer;
		backdropDrawn = false;
		renderBackground(ctx, mouseX, mouseY, delta);
		Ui.panel(ctx, px0(), 4, px1(), height - 4);
		ctx.drawTextWithShadow(tr, "Stash", px0() + 12, 15, Ui.GOLD);
		if (!live()) {
			String note = "Saved view";
			ctx.drawTextWithShadow(tr, note, px1() - 8 - 60 - 8 - tr.getWidth(note), 15, Ui.DIM);
		}
		ctx.fill(px0() + 8, TOP - 4, px1() - 8, TOP - 3, Ui.BORDER);
		String q = query.trim().toLowerCase(Locale.ROOT);
		boolean f = filtering();

		hoverCard = null;
		hoverSlot = -1;
		lmx = (int) Math.floor((mouseX - colX) / cs);
		lmy = (int) Math.floor((mouseY - colTop) / cs);
		hoverInv = invSlotAt(lmx, lmy);
		ctlHover = controlAt(lmx, lmy - hlTop());
		int hoverTarget = hoverInv >= 0 ? LootDump.target(hoverInv) : LootDump.NONE;
		ItemStack hovered = null;
		Card hoveredCard = null;
		ctx.enableScissor(sx0() - 4, areaTop(), sx1() + 6, areaBottom());
		for (Card c : cards) {
			int y = areaTop() + c.y - scroll;
			if (y > areaBottom() || y + c.h < areaTop()) continue;
			ItemStack h = drawCard(ctx, tr, c, c.x, y, mouseX, mouseY, f, hoverTarget);
			if (h != null) hovered = h;
			if (Ui.inside(mouseX, mouseY, c.x, y, c.w, HEAD) && mouseY >= areaTop() && mouseY < areaBottom()) hoveredCard = c;
		}
		ctx.disableScissor();
		if (cards.isEmpty()) Ui.centered(ctx, tr, "No storages seen yet - open your stash in the hideout.", (sx0() + sx1()) / 2, areaTop() + 30, Ui.DIM);
		ctx.fill(sepX, areaTop(), sepX + 2, areaBottom(), 0x40FFFFFF);
		if (contentH > areaBottom() - areaTop()) {
			int track = areaBottom() - areaTop();
			int bar = Math.max(20, track * track / contentH);
			int by = areaTop() + (track - bar) * scroll / Math.max(1, contentH - track);
			ctx.fill(sepX, by, sepX + 2, by + bar, 0xC0FFD257);
		}

		Matrix3x2fStack m = ctx.getMatrices();
		m.pushMatrix();
		m.translate(colX, colTop);
		m.scale(cs, cs);
		m.pushMatrix();
		m.translate(0, hlTop());
		drawHighlightPanel(ctx, tr, f);
		m.popMatrix();
		ItemStack invHovered = drawInventory(ctx, tr, lmx, lmy, f);
		m.popMatrix();

		super.render(ctx, mouseX, mouseY, delta);
		pollMouse(mouseX, mouseY);

		if (hovered != null && mouseY >= areaTop() && mouseY < areaBottom()) {
			List<Text> lines = ItemView.tooltipOf(hovered);
			List<String> where = dupeWhere.get(String.valueOf(dupeKey(hovered)));
			if (where != null) {
				lines.add(Text.empty());
				lines.add(Text.literal("In " + where.size() + " storages: " + String.join(", ", where)).withColor(0xFFD9A0FF));
			}
			ItemView.drawTooltip(client, ctx, lines, mouseX, mouseY);
		} else if (invHovered != null || hoverInv >= 0 && LootDump.picking()) {
			List<Text> lines = invHovered != null ? ItemView.tooltipOf(invHovered) : new ArrayList<>();
			dumpLines(lines, hoverInv);
			if (!lines.isEmpty()) ItemView.drawTooltip(client, ctx, lines, mouseX, mouseY);
		} else if (ctlHover >= C_TYPE) {
			ItemView.drawTooltip(client, ctx, List.of(Text.literal(ItemTypes.groups().get(ctlHover - C_TYPE).name()).withColor(TYPE_COLOR)), mouseX, mouseY);
		} else if (ctlHover >= C_RARITY) {
			ItemView.drawTooltip(client, ctx, List.of(Text.literal(RARITY_NAME[ctlHover - C_RARITY]).withColor(RARITY_COLOR[ctlHover - C_RARITY])), mouseX, mouseY);
		} else if (hoveredCard != null) {
			List<Text> lines = new ArrayList<>();
			lines.add(Text.literal(hoveredCard.s.name).withColor(Ui.GOLD));
			for (String l : hoveredCard.s.info) lines.add(ItemView.gray(l));
			lines.add(ItemView.gray(hoveredCard.s.seen ? "Saved " + ago(hoveredCard.s.updated) : "Not opened yet"));
			if (live()) lines.add(Text.literal("Click to open").withColor(0xFF8CC4FF));
			ItemView.drawTooltip(client, ctx, lines, mouseX, mouseY);
		}
	}

	private void dumpLines(List<Text> lines, int id) {
		boolean ignored = Tracking.dumpIgnored(id);
		if (LootDump.picking()) {
			if (!lines.isEmpty()) lines.add(Text.empty());
			lines.add(Text.literal(ignored ? "Ignored in Loot dump - click to include" : "Click to ignore in Loot dump").withColor(0xFFFF8A94));
			return;
		}
		if (!LootDump.on() || inv[id] == null) return;
		lines.add(Text.empty());
		int t = LootDump.target(id);
		if (ignored) lines.add(ItemView.gray("Ignored in Loot dump"));
		else if (t == LootDump.ANY) lines.add(Text.literal("Loot dump: any storage with space").withColor(Ui.WHITE));
		else if (t >= 0) {
			StashCache.Storage s = LootDump.storage(t);
			if (s != null) lines.add(Text.literal("Loot dump: " + s.name).withColor(LootDump.color(s)));
		}
	}

	private void drawHighlightPanel(DrawContext ctx, TextRenderer tr, boolean f) {
		Ui.pill(ctx, 0, 0, RW, hlH(), 0xC0141420, Ui.BORDER);
		String title = f ? "Highlight \u00B7 " + lit + (lit == 1 ? " item" : " items") : "Highlight";
		if (!compact()) ctx.drawTextWithShadow(tr, tr.trimToWidth(title, 128), 6, 6, Ui.GOLD);
		for (int i = 0; i < C_TYPE + types.length; i++) {
			int[] r = ctl(i);
			boolean hover = ctlHover == i;
			if (i >= C_TYPE) {
				boolean on = types[i - C_TYPE];
				Ui.pill(ctx, r[0], r[1], r[2], r[3], on ? 0x60000000 | (TYPE_COLOR & 0xFFFFFF) : hover ? 0xFF2A2A40 : 0xFF1B1B2B, on ? TYPE_COLOR : 0xFF3A3A55);
				ctx.drawItem(ItemTypes.groups().get(i - C_TYPE).icon(), r[0] + (r[2] - 16) / 2, r[1] + 1);
				continue;
			}
			switch (i) {
				case C_RESET -> Ui.button(ctx, tr, r[0], r[1], r[2], r[3], "Reset", Ui.Kind.NORMAL, hover);
				case C_DUPES -> drawChip(ctx, tr, r[0], r[1], r[2], r[3], "Dupes", 0xFFD9A0FF, showDupes, hover);
				case C_ITEM -> drawChip(ctx, tr, r[0], r[1], r[2], r[3], "Item", Ui.GOLD, !stackPrice, hover);
				case C_STACK -> drawChip(ctx, tr, r[0], r[1], r[2], r[3], "Stack", Ui.GOLD, stackPrice, hover);
				default -> drawChip(ctx, tr, r[0], r[1], r[2], r[3], RARITY_LABEL[i - C_RARITY], RARITY_COLOR[i - C_RARITY], rarity[i - C_RARITY], hover);
			}
		}

		int last = PRICE_STEPS.length - 1;
		String range = !priceActive() ? "any" : priceLo == 0 ? "up to " + money(PRICE_STEPS[priceHi])
				: priceHi == last ? money(PRICE_STEPS[priceLo]) + "+" : money(PRICE_STEPS[priceLo]) + " \u2013 " + money(PRICE_STEPS[priceHi]);
		String price = "Goblin price: " + range + (stackPrice ? " per stack" : " per item");
		if (tr.getWidth(price) > RW - 12) price = tr.trimToWidth("Goblin price: " + range, RW - 12);
		ctx.drawTextWithShadow(tr, price, 6, priceY(), priceActive() ? Ui.WHITE : Ui.SOFT);
		int tx = TRACK_X, tw = TRACK_W, ty = trackY();
		ctx.fill(tx, ty, tx + tw, ty + 2, 0xFF3A3A55);
		int xl = tx + priceLo * tw / last, xh = tx + priceHi * tw / last;
		ctx.fill(xl, ty, xh, ty + 2, priceActive() ? Ui.GOLD : 0xFF8A7440);
		for (int hxp : new int[] { xl, xh }) Ui.pill(ctx, hxp - 2, ty - 4, 5, 10, 0xFF2A2A40, Ui.GOLD);
	}

	private static String money(long v) {
		if (v >= 1000) return "$" + (v % 1000 == 0 ? String.valueOf(v / 1000) : String.valueOf(v / 100 / 10.0)) + "k";
		return "$" + v;
	}

	private int invX(int id) {
		int hx = 6;
		if (id >= LootDump.CRAFT) return hx + 72 + 3 + 18 + 3 + (id - LootDump.CRAFT) * SLOT;
		if (id == LootDump.OFFHAND) return hx + 72 + 3;
		if (id >= LootDump.ARMOR) return hx + (id - LootDump.ARMOR) * SLOT;
		if (id >= 9) return hx + 3 + (id - 9) % 9 * SLOT;
		return hx + 3 + id * SLOT;
	}

	private int invY(int id) {
		int top = invTop() + invPad(), gap = invGap();
		if (id >= LootDump.ARMOR) return top;
		if (id >= 9) return top + SLOT + gap + (id - 9) / 9 * SLOT;
		return top + SLOT + gap + 3 * SLOT + gap;
	}

	private int invSlotAt(int mx, int my) {
		if (!Ui.inside(mx, my, 0, invTop(), RW, invH())) return -1;
		for (int id = 0; id < LootDump.SLOTS; id++) if (Ui.inside(mx, my, invX(id), invY(id), SLOT, SLOT)) return id;
		return -1;
	}

	private ItemStack drawInventory(DrawContext ctx, TextRenderer tr, int mx, int my, boolean f) {
		Ui.pill(ctx, 0, invTop(), RW, invH(), 0xC0141420, LootDump.picking() ? 0xFFFF8A94 : Ui.BORDER);
		boolean dump = LootDump.on(), picking = LootDump.picking();
		ItemStack hovered = null;
		for (int id = 0; id < LootDump.SLOTS; id++) {
			int sx = invX(id), sy = invY(id);
			Ui.slot(ctx, sx, sy, SLOT);
			ItemStack st = inv[id];
			if (st != null) {
				ctx.drawItem(st, sx + 1, sy + 1);
				ctx.drawStackOverlay(tr, st, sx + 1, sy + 1);
				if (f && !invLit[id]) ctx.fill(sx + 1, sy + 1, sx + SLOT - 1, sy + SLOT - 1, 0xB0101018);
			}
			boolean ignored = Tracking.dumpIgnored(id);
			if (ignored && (dump || picking)) {
				ctx.fill(sx + 1, sy + 1, sx + SLOT - 1, sy + SLOT - 1, picking ? 0x70B04050 : 0x40B04050);
				if (picking) Ui.border(ctx, sx, sy, SLOT, SLOT, 0xFFB04050);
			} else if (dump && st != null) {
				int t = LootDump.target(id);
				if (t >= 0) {
					StashCache.Storage s = LootDump.storage(t);
					if (s != null) LootDump.outline(ctx, sx + 1, sy + 1, LootDump.color(s), true);
				} else if (t == LootDump.ANY) LootDump.outline(ctx, sx + 1, sy + 1, LootDump.WHITE, false);
			}
			if (Ui.inside(mx, my, sx, sy, SLOT, SLOT)) {
				ctx.fill(sx + 1, sy + 1, sx + SLOT - 1, sy + SLOT - 1, 0x40FFFFFF);
				hovered = st;
			}
		}
		return hovered;
	}

	private ItemStack drawCard(DrawContext ctx, TextRenderer tr, Card c, int x, int y, int mx, int my, boolean f, int hoverTarget) {
		StashCache.Storage s = c.s;
		boolean dimCard = f && c.shown == 0;
		boolean hoverHead = live() && Ui.inside(mx, my, x, y, c.w, c.h);
		int dumpColor = LootDump.targeted(s) ? LootDump.color(s) : 0;
		boolean focus = dumpColor != 0 && hoverTarget >= 0 && LootDump.storage(hoverTarget) == s;

		Ui.pill(ctx, x, y, c.w, c.h, 0xC0141420, dumpColor != 0 ? dumpColor : hoverHead ? 0xFF8A7440 : Ui.BORDER);
		ctx.drawItem(new ItemStack(s.kind.icon), x + 3, y + 2);
		String usage = usage(s);
		int uw = tr.getWidth(usage);
		String name = tr.trimToWidth(s.name == null ? s.kind.label : s.name, c.w - 26 - uw - 6);
		ctx.drawTextWithShadow(tr, name, x + 22, y + 6, dumpColor != 0 ? dumpColor : Ui.WHITE);
		ctx.drawTextWithShadow(tr, usage, x + c.w - 5 - uw, y + 6, f ? (c.shown > 0 ? Ui.GOLD : Ui.DIM) : Ui.SOFT);

		int gx = x + 4, gy = y + HEAD;
		ItemStack[] stacks = s.seen ? s.stacks() : new ItemStack[s.rows * 9];
		ItemStack hovered = null;
		for (int i = 0; i < s.rows * 9; i++) {
			int sx = gx + (i % 9) * SLOT, sy = gy + (i / 9) * SLOT;
			if (s.blocked.contains(i)) { ctx.fill(sx + 1, sy + 1, sx + SLOT - 1, sy + SLOT - 1, 0x60000000); continue; }
			Ui.slot(ctx, sx, sy, SLOT);
			ItemStack st = i < stacks.length ? stacks[i] : null;
			if (st == null) continue;
			ctx.drawItem(st, sx + 1, sy + 1);
			ctx.drawStackOverlay(tr, st, sx + 1, sy + 1);
			if (f) {
				boolean on = c.lit != null && i < c.lit.length && c.lit[i];
				if (!on) ctx.fill(sx + 1, sy + 1, sx + SLOT - 1, sy + SLOT - 1, 0xB0101018);
				else if (showDupes && c.dupe != null && c.dupe[i] != 0) {
					Ui.border(ctx, sx, sy, SLOT, SLOT, c.dupe[i]);
					Ui.border(ctx, sx + 1, sy + 1, SLOT - 2, SLOT - 2, c.dupe[i]);
				} else Ui.border(ctx, sx, sy, SLOT, SLOT, Ui.GOLD);
			}
			if (Ui.inside(mx, my, sx, sy, SLOT, SLOT)) {
				ctx.fill(sx + 1, sy + 1, sx + SLOT - 1, sy + SLOT - 1, 0x40FFFFFF);
				hovered = st;
				if (my >= areaTop() && my < areaBottom()) { hoverCard = c; hoverSlot = i; }
			}
		}
		if (!s.seen) Ui.centered(ctx, tr, live() ? "Click to load" : "Not opened yet", x + c.w / 2, gy + s.rows * SLOT / 2 - 4, Ui.DIM);
		if (dimCard) ctx.fill(x + 1, y + 1, x + c.w - 1, y + c.h - 1, 0x90080810);
		if (dumpColor != 0) {
			Ui.border(ctx, x - 1, y - 1, c.w + 2, c.h + 2, dumpColor);
			if (focus) {
				Ui.border(ctx, x - 2, y - 2, c.w + 4, c.h + 4, dumpColor);
				Ui.border(ctx, x - 3, y - 3, c.w + 6, c.h + 6, dumpColor);
			}
		}
		return hovered;
	}

	private static String usage(StashCache.Storage s) {
		String sets = null, slots = null;
		for (String l : s.info) {
			Matcher m = USAGE.matcher(l);
			if (!m.find()) continue;
			if (m.group(3).startsWith("sets")) sets = m.group(1) + "/" + m.group(2) + " sets";
			else slots = m.group(1) + "/" + m.group(2);
		}
		if (sets != null && slots != null) return slots + " \u00B7 " + sets;
		if (slots != null) return slots;
		return s.seen ? s.used() + "/" + s.capacity() : "?";
	}

	private static String ago(long t) {
		if (t <= 0) return "a while ago";
		long s = (System.currentTimeMillis() - t) / 1000;
		if (s < 60) return "just now";
		if (s < 3600) return (s / 60) + " min ago";
		if (s < 86400) return (s / 3600) + " h ago";
		return (s / 86400) + " days ago";
	}
}
