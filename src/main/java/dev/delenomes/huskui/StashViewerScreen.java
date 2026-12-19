package dev.delenomes.huskui;

import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class StashViewerScreen extends net.minecraft.client.gui.screen.Screen {
	private static final int SLOT = 18, CARD_W = 9 * SLOT + 8, HEAD = 20, GAP = 6, PAD = 4;
	private static final int TOP = 44;
	private static String query = "";
	private static boolean showDupes = false;
	private static boolean dupesActive() { return showDupes && query.trim().isEmpty(); }
	private static final float HUE0 = (float) Math.random();
	private static final String TO_VIEWER = "HuskUI view";

	private final GenericContainerScreen hub;
	private final List<Card> cards = new ArrayList<>();
	private final List<ButtonWidget> cardButtons = new ArrayList<>();
	private TextFieldWidget search;
	private int scroll, contentH;
	private boolean backdropDrawn;

	private static final class Card {
		StashCache.Storage s;
		int x, y, w, h;
		int matches;
		boolean[] match;
		String[] keys;
		int[] dupe;
		int shown;
	}

	private final java.util.Map<String, List<String>> dupeWhere = new java.util.HashMap<>();
	private int dupeGroups;

	private static final class HitBox extends ButtonWidget {
		HitBox(int x, int y, int w, int h, PressAction onPress) {
			super(x, y, w, h, net.minecraft.text.Text.empty(), onPress, DEFAULT_NARRATION_SUPPLIER);
			setAlpha(0f);
		}
		@Override public void drawIcon(DrawContext ctx, int mouseX, int mouseY, float delta) {}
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
	private int areaTop() { return TOP; }
	private int areaBottom() { return height - 30; }

	@Override
	protected void init() {
		cards.clear();
		cardButtons.clear();
		List<StashCache.Storage> list = live() ? StashCache.readHub(hub.getScreenHandler()) : StashCache.all();
		if (list.isEmpty()) list = StashCache.all();

		int areaW = px1() - px0() - 16;
		int cols = Math.max(1, (areaW + GAP) / (CARD_W + GAP));
		int x0 = (width - (cols * CARD_W + (cols - 1) * GAP)) / 2;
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

		search = new TextFieldWidget(textRenderer, width / 2 - 120, 16, 180, 16, Text.literal("Search"));
		search.setMaxLength(60);
		search.setPlaceholder(Text.literal("Search your stash...").withColor(Ui.DIM));
		search.setText(query);
		search.setChangedListener(q -> { query = q; recount(); });
		addDrawableChild(search);
		addDrawableChild(new StyledButton(width / 2 - 140, 16, 16, 16, "x", Ui.Kind.DANGER, b -> search.setText("")));
		dupesBtn = addDrawableChild(new StyledButton(width / 2 + 64, 15, 76, 18, dupesLabel(),
				showDupes ? Ui.Kind.PURPLE : Ui.Kind.NORMAL, b -> { showDupes = !showDupes; clearAndInit(); }));
		findDupes();
		recount();

		int by = height - 26;
		if (live()) {
			addDrawableChild(new StyledButton(px0() + 8, by, 100, 18, "Server search", Ui.Kind.BLUE, b -> clickHub(13)));
			addDrawableChild(new StyledButton(px0() + 112, by, 100, 18, "Vanilla menu", Ui.Kind.NORMAL, b -> {
				Tracking.setStashViewer(false);
				client.setScreen(hub);
			}));
		}
		addDrawableChild(new StyledButton(px1() - 108, by, 100, 18, "Done", Ui.Kind.NORMAL, b -> close()));

		if (live()) {
			for (Card c : cards) {
				StashCache.Storage s = c.s;
				HitBox b = new HitBox(c.x, 0, c.w, c.h, btn -> open(s));
				cardButtons.add(b);
				addDrawableChild(b);
			}
		}
		layoutButtons();
		hubWasEmpty = live() && StashCache.readHub(hub.getScreenHandler()).isEmpty();
	}

	private boolean hubWasEmpty;
	private StyledButton dupesBtn;

	private static String dupesLabel() {
		if (!showDupes) return "Show dupes";
		return dupesActive() ? "Dupes: On" : "Dupes: paused";
	}

	@Override
	public void tick() {
		super.tick();
		if (dupesBtn != null) dupesBtn.setMessage(Text.literal(dupesLabel()));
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

	private void recount() {
		String q = query.trim().toLowerCase(Locale.ROOT);
		for (Card c : cards) {
			c.matches = 0;
			c.match = null;
			c.shown = 0;
			if (!c.s.seen) continue;
			ItemStack[] stacks = c.s.stacks();
			if (!q.isEmpty()) {
				c.match = new boolean[stacks.length];
				for (int i = 0; i < stacks.length; i++) {
					if (stacks[i] != null && matches(stacks[i], q)) { c.match[i] = true; c.matches++; }
				}
			}
			for (int i = 0; i < stacks.length; i++) if (stacks[i] != null && visible(c, i, !q.isEmpty())) c.shown++;
		}
	}

	private static boolean visible(Card c, int i, boolean searching) {
		if (searching && (c.match == null || i >= c.match.length || !c.match[i])) return false;
		return !dupesActive() || (c.dupe != null && i < c.dupe.length && c.dupe[i] != 0);
	}

	private void findDupes() {
		dupeWhere.clear();
		java.util.Map<String, java.util.Set<Card>> where = new java.util.HashMap<>();
		for (Card c : cards) {
			c.keys = null;
			c.dupe = null;
			if (!c.s.seen) continue;
			ItemStack[] stacks = c.s.stacks();
			c.keys = new String[stacks.length];
			for (int i = 0; i < stacks.length; i++) {
				if (stacks[i] == null) continue;
				c.keys[i] = dupeKey(stacks[i]);
				if (c.keys[i] == null) continue;
				where.computeIfAbsent(c.keys[i], k -> new java.util.LinkedHashSet<>()).add(c);
			}
		}
		List<String> groups = new ArrayList<>();
		for (var e : where.entrySet()) if (e.getValue().size() > 1) groups.add(e.getKey());
		java.util.Collections.sort(groups);
		dupeGroups = groups.size();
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
			if (c.keys == null) continue;
			c.dupe = new int[c.keys.length];
			for (int i = 0; i < c.keys.length; i++) if (c.keys[i] != null) c.dupe[i] = color.getOrDefault(c.keys[i], 0);
		}
	}

	private static final java.util.regex.Pattern HUSK_ID = java.util.regex.Pattern.compile("husk:id\"?\\s*:\\s*\"([^\"]+)\"");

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
		java.util.regex.Matcher m = HUSK_ID.matcher(data);
		if (m.find()) k.append('|').append(m.group(1));
		for (var type : List.of(net.minecraft.component.DataComponentTypes.POTION_CONTENTS,
				net.minecraft.component.DataComponentTypes.STORED_ENCHANTMENTS, net.minecraft.component.DataComponentTypes.ENCHANTMENTS)) {
			Object v = st.get(type);
			if (v != null) k.append('|').append(v);
		}
		if (data.contains("husk:fir")) k.append("|FIR");
		return k.toString();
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
		return org.lwjgl.glfw.GLFW.glfwGetKey(w, org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_SHIFT) == org.lwjgl.glfw.GLFW.GLFW_PRESS
				|| org.lwjgl.glfw.GLFW.glfwGetKey(w, org.lwjgl.glfw.GLFW.GLFW_KEY_RIGHT_SHIFT) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
	}

	private boolean rightWasDown;

	private void rightClickSearch() {
		long w = MinecraftClient.getInstance().getWindow().getHandle();
		boolean down = org.lwjgl.glfw.GLFW.glfwGetMouseButton(w, org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_RIGHT) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
		boolean pressed = down && !rightWasDown;
		rightWasDown = down;
		if (!pressed || hoverCard == null || hoverSlot < 0 || search == null) return;
		ItemStack[] stacks = hoverCard.s.stacks();
		if (hoverSlot >= stacks.length || stacks[hoverSlot] == null) return;
		search.setText(stacks[hoverSlot].getName().getString());
	}

	private Card hoverCard;
	private int hoverSlot = -1;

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
		Ui.panel(ctx, px0(), 6, px1(), height - 4);
		ctx.drawTextWithShadow(tr, "Stash", px0() + 12, 20, Ui.GOLD);
		String q = query.trim().toLowerCase(Locale.ROOT);
		if (!q.isEmpty() || dupesActive()) {
			int total = 0;
			for (Card c : cards) total += q.isEmpty() ? 0 : c.matches;
			String m = dupesActive() ? (dupeGroups == 1 ? "1 item in several storages" : dupeGroups + " items in several storages")
					: total == 1 ? "1 match" : total + " matches";
			if (dupesActive() && !q.isEmpty()) { int shown = 0; for (Card c : cards) shown += c.shown; m = shown + " shown"; }
			ctx.drawTextWithShadow(tr, m, width / 2 + 146, 20, (dupesActive() ? dupeGroups : total) > 0 ? Ui.GOLD : Ui.DIM);
		}
		if (!live()) {
			String note = "Saved view - open your stash to use it";
			ctx.drawTextWithShadow(tr, note, px1() - 12 - tr.getWidth(note), 20, Ui.DIM);
		}
		ctx.fill(px0() + 8, TOP - 6, px1() - 8, TOP - 5, Ui.BORDER);

		ItemStack hovered = null;
		Card hoveredCard = null;
		hoverCard = null;
		hoverSlot = -1;
		ctx.enableScissor(px0() + 2, areaTop(), px1() - 2, areaBottom());
		for (Card c : cards) {
			int y = areaTop() + c.y - scroll;
			if (y > areaBottom() || y + c.h < areaTop()) continue;
			ItemStack h = drawCard(ctx, tr, c, c.x, y, mouseX, mouseY, q);
			if (h != null) hovered = h;
			if (Ui.inside(mouseX, mouseY, c.x, y, c.w, HEAD) && mouseY >= areaTop() && mouseY < areaBottom()) hoveredCard = c;
		}
		ctx.disableScissor();
		if (cards.isEmpty()) Ui.centered(ctx, tr, "No storages seen yet - open your stash in the hideout.", width / 2, areaTop() + 30, Ui.DIM);
		if (contentH > areaBottom() - areaTop()) {
			int track = areaBottom() - areaTop();
			int bar = Math.max(20, track * track / contentH);
			int by = areaTop() + (track - bar) * scroll / Math.max(1, contentH - track);
			ctx.fill(px1() - 6, areaTop(), px1() - 4, areaBottom(), 0x40FFFFFF);
			ctx.fill(px1() - 6, by, px1() - 4, by + bar, 0xC0FFD257);
		}

		super.render(ctx, mouseX, mouseY, delta);
		rightClickSearch();

		if (hovered != null && (mouseY >= areaTop() && mouseY < areaBottom())) {
			List<Text> lines = ItemView.tooltipOf(hovered);
			String hk = dupeKey(hovered);
			List<String> where = hk == null ? null : dupeWhere.get(hk);
			if (where != null) {
				lines.add(Text.empty());
				lines.add(Text.literal("In " + where.size() + " storages: " + String.join(", ", where)).withColor(0xFFD9A0FF));
			}
			ItemView.drawTooltip(client, ctx, lines, mouseX, mouseY);
		} else if (hoveredCard != null) {
			List<Text> lines = new ArrayList<>();
			lines.add(Text.literal(hoveredCard.s.name).withColor(Ui.GOLD));
			for (String l : hoveredCard.s.info) lines.add(ItemView.gray(l));
			lines.add(ItemView.gray(hoveredCard.s.seen ? "Saved " + ago(hoveredCard.s.updated) : "Not opened yet"));
			if (live()) lines.add(Text.literal("Click to open").withColor(0xFF8CC4FF));
			ItemView.drawTooltip(client, ctx, lines, mouseX, mouseY);
		}
	}

	private ItemStack drawCard(DrawContext ctx, TextRenderer tr, Card c, int x, int y, int mx, int my, String q) {
		StashCache.Storage s = c.s;
		boolean searching = !q.isEmpty();
		boolean filtering = searching || dupesActive();
		boolean dimCard = filtering && c.shown == 0;
		boolean hoverHead = live() && Ui.inside(mx, my, x, y, c.w, c.h);

		Ui.pill(ctx, x, y, c.w, c.h, 0xC0141420, hoverHead ? 0xFF8A7440 : Ui.BORDER);
		ctx.drawItem(new ItemStack(s.kind.icon), x + 3, y + 2);
		String usage = usage(s);
		int uw = tr.getWidth(usage);
		String name = tr.trimToWidth(s.name == null ? s.kind.label : s.name, c.w - 26 - uw - 6);
		ctx.drawTextWithShadow(tr, name, x + 22, y + 6, Ui.WHITE);
		ctx.drawTextWithShadow(tr, usage, x + c.w - 5 - uw, y + 6, filtering ? (c.shown > 0 ? Ui.GOLD : Ui.DIM) : Ui.SOFT);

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
			if (filtering) {
				if (!visible(c, i, searching)) ctx.fill(sx + 1, sy + 1, sx + SLOT - 1, sy + SLOT - 1, 0xB0101018);
				else if (dupesActive()) {
					int col = c.dupe[i];
					Ui.border(ctx, sx, sy, SLOT, SLOT, col);
					Ui.border(ctx, sx + 1, sy + 1, SLOT - 2, SLOT - 2, col);
				}
				else Ui.border(ctx, sx, sy, SLOT, SLOT, Ui.GOLD);
			}
			if (Ui.inside(mx, my, sx, sy, SLOT, SLOT)) {
				ctx.fill(sx + 1, sy + 1, sx + SLOT - 1, sy + SLOT - 1, 0x40FFFFFF);
				hovered = st;
				if (my >= areaTop() && my < areaBottom()) { hoverCard = c; hoverSlot = i; }
			}
		}
		if (!s.seen) Ui.centered(ctx, tr, live() ? "Click to load" : "Not opened yet", x + c.w / 2, gy + s.rows * SLOT / 2 - 4, Ui.DIM);
		if (dimCard) ctx.fill(x + 1, y + 1, x + c.w - 1, y + c.h - 1, 0x90080810);
		return hovered;
	}

	private static String usage(StashCache.Storage s) {
		String sets = null, slots = null;
		for (String l : s.info) {
			java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)\\s*/\\s*(\\d+)\\s*(slots used|sets complete)").matcher(l);
			if (!m.find()) continue;
			if (m.group(3).startsWith("sets")) sets = m.group(1) + "/" + m.group(2) + " sets";
			else slots = m.group(1) + "/" + m.group(2);
		}
		if (sets != null && slots != null) return slots + " · " + sets;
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
