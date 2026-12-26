package dev.delenomes.huskui;

import com.google.gson.JsonObject;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class HistoryScreen extends Screen {
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yy HH:mm");
	private static final int LEFT_W = 214, ROW_H = 32, ROW_GAP = 2, DROP_H = 24, RAID_H = 34;

	private static final int PANEL_TOP = 0xE8161625, PANEL_BOTTOM = 0xE80B0B14, BORDER = 0xFF39395A;
	private static final int GOLD = 0xFFFFD257, WHITE = 0xFFFFFFFF, SOFT = 0xFFB8B8C8, DIM = 0xFF7C7C90;
	private static final int CARD = 0x70000000, HOVER = 0x28FFFFFF, SELECT = 0x40FFD257;
	private static final int SLOT_BG = 0xFF11111A, SLOT_EDGE = 0xFF3C3C55;
	private static final Identifier FLASHBACK_ICON = Identifier.of("flashback", "icon_pixelated.png");

	private static boolean sessionOnly = false;
	private static String openRaid;
	private static int selectedIndex = 0;

	private List<RaidSession.Raid> raids = new ArrayList<>();
	private List<LootStore.Search> records = new ArrayList<>();
	private Set<String> withReplay = Set.of();
	private int raidScroll = 0, listScroll = 0, dropScroll = 0;

	public HistoryScreen() {
		super(Text.literal("Search History"));
	}

	private int px0() { return 10; }
	private int px1() { return width - 10; }
	private int py0() { return 8; }
	private int py1() { return height - 8; }
	private int listTop() { return 50; }
	private int listBottom() { return py1() - 34; }
	private int rx0() { return px0() + 10 + LEFT_W + 10; }
	private int rx1() { return px1() - 10; }
	private int tabY() { return 14; }
	private int tabW() { return 82; }
	private int tab2X() { return px1() - 10 - tabW(); }
	private int tab1X() { return tab2X() - 4 - tabW(); }

	private int rows() { return Math.max(1, (listBottom() - listTop()) / (ROW_H + ROW_GAP)); }
	private int raidRows() { return Math.max(1, (listBottom() - listTop()) / (RAID_H + ROW_GAP)); }

	@Override
	protected void init() {
		int rightEdge = px1() - 10, leftEdge = px0() + 10;
		raids = LootStore.raids(sessionOnly);
		if (openRaid != null && raids.stream().noneMatch(r -> r.id.equals(openRaid))) openRaid = null;
		withReplay = FlashbackLink.installed() ? ReplayLinks.available(raids.stream().map(r -> r.id).toList()) : Set.of();

		if (openRaid == null) {
			int rows = raidRows();
			raidScroll = Math.max(0, Math.min(raidScroll, Math.max(0, raids.size() - rows)));
			for (int i = 0; i < rows; i++) {
				int idx = raidScroll + i;
				if (idx >= raids.size()) break;
				String id = raids.get(idx).id;
				addDrawableChild(ButtonWidget.builder(Text.empty(), b -> openRaid(id))
						.dimensions(px0() + 10, listTop() + i * (RAID_H + ROW_GAP), px1() - px0() - 20, RAID_H).build());
			}
		} else {
			records = LootStore.searchesOf(openRaid);
			if (selectedIndex >= records.size()) selectedIndex = 0;
			int rows = rows();
			listScroll = Math.max(0, Math.min(listScroll, Math.max(0, records.size() - rows)));
			for (int i = 0; i < rows; i++) {
				int idx = listScroll + i;
				if (idx >= records.size()) break;
				addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
					selectedIndex = idx;
					dropScroll = 0;
					clearAndInit();
				}).dimensions(px0() + 10, listTop() + i * (ROW_H + ROW_GAP), LEFT_W, ROW_H).build());
			}
			addDrawableChild(new StyledButton(px0() + 10, py1() - 27, 80, 20, "< Raids", Ui.Kind.NORMAL, b -> {
				openRaid = null;
				clearAndInit();
			}));
			leftEdge = px0() + 10 + 80 + 4;
			if (withReplay.contains(openRaid)) {
				StyledButton watch = addDrawableChild(new StyledButton(rightEdge - 100, py1() - 27, 100, 20, "Watch Replay", Ui.Kind.NORMAL, b -> watchReplay()));
				if (RaidSession.current() != null) {
					watch.active = false;
					watch.setTooltip(Tooltip.of(Text.literal("You can't watch replays during a raid.")));
				}
				rightEdge -= 104;
			}
			if (RaidTrace.has(openRaid)) {
				addDrawableChild(new StyledButton(rightEdge - 100, py1() - 27, 100, 20, "Raid Overview", Ui.Kind.NORMAL, b -> openOverview()));
				rightEdge -= 104;
			}
		}

		addDrawableChild(ButtonWidget.builder(Text.empty(), b -> setMode(false))
				.dimensions(tab1X(), tabY(), tabW(), 18).build());
		addDrawableChild(ButtonWidget.builder(Text.empty(), b -> setMode(true))
				.dimensions(tab2X(), tabY(), tabW(), 18).build());

		int doneW = Math.max(40, Math.min(120, rightEdge - leftEdge));
		int doneX = Math.max(leftEdge, Math.min(rightEdge - doneW, width / 2 - doneW / 2));
		addDrawableChild(new StyledButton(doneX, py1() - 27, doneW, 20, "Done", Ui.Kind.NORMAL, b -> close()));
	}

	private void openOverview() {
		JsonObject data = RaidTrace.load(openRaid);
		if (data != null && client != null) client.setScreen(new RaidOverviewScreen(this, data));
	}

	private void watchReplay() {
		String id = openRaid;
		if (client == null || id == null) return;
		client.setScreen(new ConfirmScreen(yes -> {
			if (!yes || !FlashbackLink.watch(client, id)) client.setScreen(this);
		}, Text.literal("Watch replay?"), Text.literal("You'll leave the server while the replay plays. HuskUI will reconnect you when you exit the replay.")));
	}

	private void openRaid(String id) {
		openRaid = id;
		selectedIndex = 0;
		listScroll = 0;
		dropScroll = 0;
		clearAndInit();
	}

	private void setMode(boolean session) {
		if (sessionOnly == session) return;
		sessionOnly = session;
		openRaid = null;
		selectedIndex = 0;
		raidScroll = listScroll = dropScroll = 0;
		clearAndInit();
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		int dir = (int) -Math.signum(verticalAmount);
		if (openRaid == null) {
			raidScroll = Math.max(0, raidScroll + dir * 2);
			clearAndInit();
		} else if (mouseX < rx0() - 5) {
			listScroll = Math.max(0, listScroll + dir * 2);
			clearAndInit();
		} else {
			dropScroll = Math.max(0, dropScroll + dir * 2);
		}
		return true;
	}

	@Override
	public void close() {
		LootStore.useMap(null);
		super.close();
	}

	private static void border(DrawContext ctx, int x, int y, int w, int h, int color) {
		ctx.fill(x, y, x + w, y + 1, color);
		ctx.fill(x, y + h - 1, x + w, y + h, color);
		ctx.fill(x, y + 1, x + 1, y + h - 1, color);
		ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
	}

	private void panel(DrawContext ctx, int x0, int y0, int x1, int y1) {
		ctx.fillGradient(x0, y0, x1, y1, PANEL_TOP, PANEL_BOTTOM);
		border(ctx, x0, y0, x1 - x0, y1 - y0, BORDER);
	}

	private void slot(DrawContext ctx, int x, int y, int size) {
		ctx.fill(x, y, x + size, y + size, SLOT_BG);
		border(ctx, x, y, size, size, SLOT_EDGE);
	}

	private void pill(DrawContext ctx, int x, int y, int w, int h, int bg, int edge) {
		ctx.fill(x, y + 1, x + w, y + h - 1, bg);
		ctx.fill(x + 1, y, x + w - 1, y + h, bg);
		ctx.fill(x, y + 2, x + 1, y + h - 2, edge);
		ctx.fill(x + w - 1, y + 2, x + w, y + h - 2, edge);
	}

	private void centered(DrawContext ctx, String s, int cx, int y, int color) {
		ctx.drawTextWithShadow(textRenderer, s, cx - textRenderer.getWidth(s) / 2, y, color);
	}

	private void drawRight(DrawContext ctx, String s, int right, int y, int color) {
		ctx.drawTextWithShadow(textRenderer, s, right - textRenderer.getWidth(s), y, color);
	}

	private boolean inside(int mx, int my, int x0, int y0, int x1, int y1) {
		return mx >= x0 && mx < x1 && my >= y0 && my < y1;
	}

	private static String duration(RaidSession.Raid r) {
		long end = r.end > 0 ? r.end : (RaidSession.current() != null && RaidSession.current().id.equals(r.id) ? System.currentTimeMillis() : 0);
		if (end <= 0 || end < r.start) return "?";
		long s = (end - r.start) / 1000;
		return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format("%d:%02d", s / 60, s % 60);
	}

	private static int items(LootStore.Search s) {
		int n = 0;
		for (LootStore.Drop d : s.drops) n += d.amount;
		return n;
	}

	private static Rarity.Info best(List<LootStore.Search> list) {
		Rarity.Info b = Rarity.NONE;
		for (LootStore.Search s : list) for (LootStore.Drop d : s.drops) {
			Rarity.Info r = Rarity.of(d.key);
			if (r.rank() > b.rank()) b = r;
		}
		return b;
	}

	private static ItemStack icon(LootStore.Search s) {
		if (s.corpse) return ItemView.corpseHead(s.corpseName, s.corpseSkin);
		return ItemView.containerStack(s.container);
	}

	private void badge(DrawContext ctx, int right, int y, int n, Rarity.Info r) {
		String t = String.valueOf(n);
		int bw = Math.max(18, textRenderer.getWidth(t) + 10);
		int bx = right - bw;
		if (n <= 0) {
			pill(ctx, bx, y, bw, 14, 0xFF2A2A34, 0xFF4A4A5A);
			centered(ctx, "0", bx + bw / 2, y + 3, DIM);
			return;
		}
		if (r.rank() > 0) {
			int c = r.color() & 0xFFFFFF;
			ctx.fill(bx - 3, y - 1, bx + bw + 3, y + 15, 0x30000000 | c);
			ctx.fill(bx - 2, y - 2, bx + bw + 2, y + 16, 0x30000000 | c);
			ctx.fill(bx - 1, y - 1, bx + bw + 1, y + 15, 0x50000000 | c);
			pill(ctx, bx, y, bw, 14, 0xFF14141E, 0xFF000000 | c);
			centered(ctx, t, bx + bw / 2, y + 3, 0xFF000000 | c);
		} else {
			pill(ctx, bx, y, bw, 14, 0xFF1F3A26, 0xFF3F8F55);
			centered(ctx, t, bx + bw / 2, y + 3, 0xFF8CF0A4);
		}
	}

	@Override
	public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
		super.render(ctx, mouseX, mouseY, delta);

		panel(ctx, px0(), py0(), px1(), py1());
		ctx.fill(px0() + 1, py0() + 1, px1() - 1, py0() + 3, 0xFFB8892A);

		tab(ctx, tab1X(), "All time", !sessionOnly, mouseX, mouseY);
		tab(ctx, tab2X(), "This session", sessionOnly, mouseX, mouseY);
		ctx.fill(px0() + 8, 44, px1() - 8, 45, BORDER);

		if (openRaid == null) renderRaids(ctx, mouseX, mouseY);
		else renderRaid(ctx, mouseX, mouseY);
		for (var child : children()) if (child instanceof StyledButton sb) sb.render(ctx, mouseX, mouseY, delta);
	}

	private void tab(DrawContext ctx, int x, String label, boolean active, int mx, int my) {
		boolean hover = inside(mx, my, x, tabY(), x + tabW(), tabY() + 18);
		int bg = active ? 0xFF4A3A12 : hover ? 0xFF2A2A40 : 0xFF1A1A2A;
		int edge = active ? GOLD : BORDER;
		pill(ctx, x, tabY(), tabW(), 18, bg, edge);
		centered(ctx, label, x + tabW() / 2, tabY() + 5, active ? GOLD : SOFT);
	}

	private void renderRaids(DrawContext ctx, int mx, int my) {
		ctx.drawTextWithShadow(textRenderer, "Search History", px0() + 12, 14, GOLD);
		int searches = 0, total = 0;
		for (RaidSession.Raid r : raids) for (LootStore.Search s : LootStore.searchesOf(r.id)) { searches++; total += items(s); }
		ctx.drawTextWithShadow(textRenderer, raids.size() + (raids.size() == 1 ? " raid" : " raids") + "  \u00B7  " + searches
				+ (searches == 1 ? " search" : " searches") + "  \u00B7  " + total + (total == 1 ? " item" : " items"), px0() + 12, 28, SOFT);

		if (raids.isEmpty()) {
			centered(ctx, sessionOnly ? "No raids this session yet." : "No raids recorded yet.", width / 2, height / 2 - 12, SOFT);
			centered(ctx, "Search containers during a raid - each raid will show up here.", width / 2, height / 2 + 2, DIM);
			return;
		}

		int rows = raidRows(), x0 = px0() + 10, x1 = px1() - 10;
		for (int i = 0; i < rows; i++) {
			int idx = raidScroll + i;
			if (idx >= raids.size()) break;
			RaidSession.Raid r = raids.get(idx);
			List<LootStore.Search> ss = LootStore.searchesOf(r.id);
			int y = listTop() + i * (RAID_H + ROW_GAP);
			boolean hover = inside(mx, my, x0, y, x1, y + RAID_H);
			ctx.fill(x0, y, x1, y + RAID_H, 0xFF14141F);
			if (hover) ctx.fill(x0, y, x1, y + RAID_H, HOVER);
			border(ctx, x0, y, x1 - x0, RAID_H, hover ? GOLD : 0xFF25253A);

			slot(ctx, x0 + 8, y + 8, 18);
			if (!MapStyles.drawIcon(ctx, textRenderer, r.map, x0 + 9, y + 9)) ctx.drawItem(new ItemStack(Items.FILLED_MAP), x0 + 9, y + 9);

			int n = 0;
			for (LootStore.Search s : ss) n += items(s);
			badge(ctx, x1 - 8, y + 10, n, best(ss));

			String out; int oc;
			switch (r.outcome) {
				case RaidSession.EXTRACTED -> { out = "Extracted"; oc = 0xFF6BE675; }
				case RaidSession.DIED -> { out = "Died"; oc = 0xFFFF6B6B; }
				case RaidSession.DISCONNECTED -> { out = "Disconnected"; oc = 0xFF9A9AAE; }
				default -> {
					boolean now = RaidSession.current() != null && RaidSession.current().id.equals(r.id);
					out = now ? "In progress" : "Unknown"; oc = now ? GOLD : 0xFF9A9AAE;
				}
			}
			int ow = textRenderer.getWidth(out) + 10;
			int badgeW = Math.max(18, textRenderer.getWidth(String.valueOf(n)) + 10);
			int ox = x1 - 8 - badgeW - 10 - ow;
			pill(ctx, ox, y + 10, ow, 14, 0xFF14141E, oc);
			centered(ctx, out, ox + ow / 2, y + 13, oc);

			int tx = x0 + 34;
			boolean replay = withReplay.contains(r.id);
			int limit = (replay ? ox - 18 : ox) - tx - 8;
			if (replay) ctx.drawTexture(RenderPipelines.GUI_TEXTURED, FLASHBACK_ICON, ox - 16, y + 11, 0f, 0f, 12, 12, 16, 16, 16, 16);
			String title = textRenderer.trimToWidth(Minimap.mapName(r.map), limit);
			MapStyles.drawName(ctx, textRenderer, r.map, title, tx, y + 7, WHITE);
			String line = DATE.format(Instant.ofEpochMilli(r.start).atZone(ZoneId.systemDefault())) + "  \u00B7  " + duration(r)
					+ "  \u00B7  " + ss.size() + (ss.size() == 1 ? " container" : " containers");
			ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(line, limit), tx, y + 20, DIM);
		}

		if (raids.size() > rows) scrollbar(ctx, x1 + 3, listTop(), rows * (RAID_H + ROW_GAP) - ROW_GAP, rows, raids.size(), raidScroll);
	}

	private void scrollbar(DrawContext ctx, int x, int y, int h, int rows, int total, int scroll) {
		ctx.fill(x, y, x + 3, y + h, 0xFF1A1A2A);
		int thumbH = Math.max(14, h * rows / total);
		int range = total - rows;
		int thumbY = y + (range == 0 ? 0 : (h - thumbH) * scroll / range);
		ctx.fill(x, thumbY, x + 3, thumbY + thumbH, 0xFF8A7A44);
	}

	private void renderRaid(DrawContext ctx, int mx, int my) {
		RaidSession.Raid r = raids.stream().filter(x -> x.id.equals(openRaid)).findFirst().orElse(null);
		if (r == null) return;
		MapStyles.drawName(ctx, textRenderer, r.map, Minimap.mapName(r.map), px0() + 12, 14, GOLD);
		int total = 0;
		for (LootStore.Search s : records) total += items(s);
		ctx.drawTextWithShadow(textRenderer, DATE.format(Instant.ofEpochMilli(r.start).atZone(ZoneId.systemDefault())) + "  \u00B7  "
				+ duration(r) + "  \u00B7  " + records.size() + (records.size() == 1 ? " container" : " containers") + "  \u00B7  "
				+ total + (total == 1 ? " item" : " items"), px0() + 12, 28, SOFT);

		if (records.isEmpty()) {
			centered(ctx, "Nothing was searched in this raid.", width / 2, height / 2 - 6, SOFT);
			return;
		}
		LootStore.useMap(r.map);
		try {
			renderList(ctx, mx, my);
			renderDetail(ctx, mx, my);
		} finally {
			LootStore.useMap(null);
		}
	}

	private void renderList(DrawContext ctx, int mx, int my) {
		int rows = rows();
		int x0 = px0() + 10;
		for (int i = 0; i < rows; i++) {
			int idx = listScroll + i;
			if (idx >= records.size()) break;
			LootStore.Search s = records.get(idx);
			int y = listTop() + i * (ROW_H + ROW_GAP);
			boolean sel = idx == selectedIndex, hover = inside(mx, my, x0, y, x0 + LEFT_W, y + ROW_H);

			ctx.fill(x0, y, x0 + LEFT_W, y + ROW_H, sel ? 0xFF1E1A10 : 0xFF14141F);
			if (sel) ctx.fill(x0, y, x0 + LEFT_W, y + ROW_H, SELECT);
			else if (hover) ctx.fill(x0, y, x0 + LEFT_W, y + ROW_H, HOVER);
			border(ctx, x0, y, LEFT_W, ROW_H, sel ? GOLD : 0xFF25253A);
			if (sel) ctx.fill(x0, y, x0 + 3, y + ROW_H, GOLD);

			slot(ctx, x0 + 8, y + 7, 18);
			ctx.drawItem(icon(s), x0 + 9, y + 8);

			int n = items(s);
			int bw = Math.max(18, textRenderer.getWidth(String.valueOf(n)) + 10);
			int bx = x0 + LEFT_W - bw - 6;
			badge(ctx, x0 + LEFT_W - 6, y + 7, n, best(List.of(s)));

			int textX = x0 + 32;
			ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(s.container, bx - textX - 6),
					textX, y + 6, sel ? GOLD : WHITE);
			String sub = (s.corpse ? "Player corpse  \u00B7  " : "") + "+" + clock(s.time - startOf(s));
			ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(sub, bx - textX - 6), textX, y + 18, DIM);
		}

		if (records.size() > rows) scrollbar(ctx, x0 + LEFT_W + 3, listTop(), rows * (ROW_H + ROW_GAP) - ROW_GAP, rows, records.size(), listScroll);
	}

	private long startOf(LootStore.Search s) {
		for (RaidSession.Raid r : raids) if (r.id.equals(s.raid)) return r.start;
		return s.time;
	}

	private static String clock(long ms) {
		long s = Math.max(0, ms / 1000);
		return String.format("%d:%02d", s / 60, s % 60);
	}

	private void renderDetail(DrawContext ctx, int mx, int my) {
		LootStore.Search s = records.get(selectedIndex);
		int x0 = rx0(), x1 = rx1(), y0 = listTop(), y1 = listBottom();
		ctx.fill(x0, y0, x1, y1, CARD);
		border(ctx, x0, y0, x1 - x0, y1 - y0, 0xFF25253A);

		slot(ctx, x0 + 8, y0 + 8, 26);
		ctx.drawItem(icon(s), x0 + 13, y0 + 13);
		ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(s.container, x1 - x0 - 56), x0 + 42, y0 + 9, GOLD);
		int n = items(s);
		String facts = DATE.format(Instant.ofEpochMilli(s.time).atZone(ZoneId.systemDefault()))
				+ "  \u00B7  " + n + (n == 1 ? " item" : " items")
				+ (s.corpse ? "  \u00B7  player corpse" : "  \u00B7  searched " + LootStore.mySearches(s.container) + "x on this map");
		ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(facts, x1 - x0 - 50), x0 + 42, y0 + 22, SOFT);
		ctx.fill(x0 + 6, y0 + 40, x1 - 6, y0 + 41, 0xFF2E2E48);

		int listY = y0 + 46;
		int visible = Math.max(1, (y1 - 6 - listY) / DROP_H);
		dropScroll = Math.max(0, Math.min(dropScroll, Math.max(0, s.drops.size() - visible)));

		if (s.drops.isEmpty()) {
			centered(ctx, "Nothing dropped from this search.", (x0 + x1) / 2, listY + 20, DIM);
			return;
		}

		List<Text> tip = null;
		for (int i = 0; i < visible; i++) {
			int idx = dropScroll + i;
			if (idx >= s.drops.size()) break;
			LootStore.Drop d = s.drops.get(idx);
			int y = listY + i * DROP_H;
			boolean hover = inside(mx, my, x0 + 6, y, x1 - 10, y + DROP_H - 2);
			Rarity.Info rar = Rarity.of(d.key);
			int col = s.corpse ? (rar.rank() > 0 ? rar.color() : DIM) : Ui.rateColor(s.container, d.key);

			ctx.fill(x0 + 6, y, x1 - 10, y + DROP_H - 2, hover ? 0x40FFFFFF : (i % 2 == 0 ? 0x22FFFFFF : 0x10FFFFFF));
			ctx.fill(x0 + 6, y, x0 + 8, y + DROP_H - 2, rar.rank() > 0 ? rar.color() : col);

			ItemStack stack = ItemView.lootStack(d.key);
			slot(ctx, x0 + 12, y + 1, 20);
			ctx.drawItem(stack, x0 + 14, y + 3);

			int cx = x1 - 14;
			if (!s.corpse) {
				String chip = ItemView.rateChip(s.container, d.key);
				int cw = textRenderer.getWidth(chip) + 10;
				cx = x1 - 14 - cw;
				pill(ctx, cx, y + 4, cw, 14, 0xFF14141E, col);
				centered(ctx, chip, cx + cw / 2, y + 7, col);
			}

			String amount = d.value != ItemGroups.NONE ? ItemGroups.money(d.value)
					: d.amount > 1 ? "x" + d.amount : "";
			int amountW = amount.isEmpty() ? 0 : textRenderer.getWidth(amount) + 8;
			if (!amount.isEmpty()) drawRight(ctx, amount, cx - 6, y + 7, SOFT);
			ctx.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(ItemView.displayName(d.key), cx - amountW - 44 - x0),
					x0 + 38, y + 7, WHITE);

			if (hover) {
				tip = ItemView.tooltipOf(stack);
				if (!s.corpse) tip.add(ItemView.chanceLine(s.container, d.key));
			}
		}

		if (s.drops.size() > visible) scrollbar(ctx, x1 - 6, listY, visible * DROP_H - 2, visible, s.drops.size(), dropScroll);
		if (tip != null) ItemView.drawTooltip(client, ctx, tip, mx, my);
	}
}
