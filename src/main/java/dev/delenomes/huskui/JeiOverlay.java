package dev.delenomes.huskui;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;

import java.util.*;
import java.util.function.Supplier;

public final class JeiOverlay {
	private static final int TITLE_H = 24;
	private enum Mode { CONTAINERS, LOOT, LOOT_OF, CONTAINERS_OF, BLACKLIST, TRACKED }
	private record View(Mode mode, String focus, int page, String query) {}
	private record Entry(boolean container, String key, Supplier<List<Text>> lines) {}

	private static final class SearchField extends TextFieldWidget {
		SearchField(TextRenderer tr, int x, int y, int w, int h, Text msg) { super(tr, x, y, w, h, msg); }

		public boolean keyPressed(KeyInput input) {
			boolean handled = super.keyPressed(input);
			if (handled || !isFocused()) return handled;
			long window = MinecraftClient.getInstance().getWindow().getHandle();
			boolean esc = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_ESCAPE) == GLFW.GLFW_PRESS;
			return !esc;
		}
	}

	private static Mode mode = Mode.CONTAINERS;
	private static String focus;
	private static int page;
	private static String query = "";
	private static final Deque<View> history = new ArrayDeque<>();

	private static List<Entry> entries = new ArrayList<>();
	private static final List<ButtonWidget> cells = new ArrayList<>();
	private static final boolean SHOW_BLACKLIST_UI = false;
	private static final int ROW_SHIFT = SHOW_BLACKLIST_UI ? 0 : 20;

	private static ButtonWidget backBtn, prevBtn, nextBtn, blacklistBtn, trackedBtn, mapBtn;
	private static ButtonWidget containersBtn, lootBtn, blacklistedBtn, setBtn, clearBtn;
	private static SearchField search;
	private static boolean hasPanel;
	private static int px0, py0, px1, py1, gx, gy, cols;

	private JeiOverlay() {}

	public static void register() {
		ScreenEvents.AFTER_INIT.register((client, screen, sw, sh) -> {
			if (!(screen instanceof InventoryScreen)) return;
			if (hiddenNow()) { hasPanel = false; cells.clear(); return; }
			setup(client, screen, sw, sh);
			ScreenEvents.afterRender(screen).register((s, ctx, mx, my, delta) -> tooltipPass(client, ctx, mx, my));
			ScreenMouseEvents.allowMouseScroll(screen).register((s, mx, my, hAmount, vAmount) -> {
				if (!hasPanel || mx < px0 - 4) return true;
				changePage(vAmount > 0 ? -1 : 1);
				return false;
			});
		});
	}

	private static boolean hiddenNow() {
		return !HuskGate.display() || (Tracking.catalogueHideInRaid() && RaidSession.map() != null);
	}

	private static void setup(MinecraftClient client, Screen screen, int w, int h) {
		cells.clear();
		backBtn = prevBtn = nextBtn = blacklistBtn = trackedBtn = mapBtn = null;
		containersBtn = lootBtn = blacklistedBtn = setBtn = clearBtn = null;
		search = null;

		px0 = w / 2 + 111;
		px1 = w - 6;
		py0 = 6 + TITLE_H;
		py1 = h - 6;
		hasPanel = px1 - px0 >= 70;
		if (!hasPanel) return;
		int pw = px1 - px0;

		List<ClickableWidget> list = Screens.getButtons(screen);
		list.add(new DrawLayer((ctx, mx, my) -> paint(client, ctx, mx, my)));

		int bw = (pw - 4) / 3;
		containersBtn = ButtonWidget.builder(Text.literal("Containers"), b -> switchSection(Mode.CONTAINERS)).dimensions(px0, py0, bw, 16).build();
		lootBtn = ButtonWidget.builder(Text.literal("Loot"), b -> switchSection(Mode.LOOT)).dimensions(px0 + bw + 2, py0, bw, 16).build();
		list.add(containersBtn);
		list.add(lootBtn);
		backBtn = ButtonWidget.builder(Text.literal("Back"), b -> back()).dimensions(px0 + 2 * (bw + 2), py0, pw - 2 * (bw + 2), 16).build();
		list.add(backBtn);

		prevBtn = ButtonWidget.builder(Text.literal("<"), b -> changePage(-1)).dimensions(px0, py0 + 20, 20, 16).build();
		nextBtn = ButtonWidget.builder(Text.literal(">"), b -> changePage(1)).dimensions(px1 - 20, py0 + 20, 20, 16).build();
		list.add(prevBtn);
		list.add(nextBtn);

		int hw = (pw - 2) / 2;
		if (SHOW_BLACKLIST_UI) {
			blacklistBtn = ButtonWidget.builder(Text.literal("Blacklist this").formatted(Formatting.RED), b -> blacklistFocused())
					.dimensions(px0, py0 + 40, hw, 16).build();
			list.add(blacklistBtn);
			blacklistedBtn = ButtonWidget.builder(Text.literal("Blacklisted"), b -> setTab(Mode.BLACKLIST))
					.dimensions(px0 + hw + 2, py0 + 40, pw - hw - 2, 16).build();
			list.add(blacklistedBtn);
		}

		int gw = 26, rest = pw - gw - 4, tw = rest / 2;
		trackedBtn = ButtonWidget.builder(Text.literal("Tracked"), b -> setTab(Mode.TRACKED))
				.dimensions(px0, py0 + 60 - ROW_SHIFT, tw, 16).build();
		list.add(trackedBtn);
		mapBtn = ButtonWidget.builder(Text.literal("Map"), b -> cycleMap())
				.dimensions(px0 + tw + 2, py0 + 60 - ROW_SHIFT, rest - tw, 16).build();
		list.add(mapBtn);
		setBtn = ButtonWidget.builder(Text.literal("Set"), b -> MinecraftClient.getInstance().setScreen(new SettingsScreen(screen)))
				.dimensions(px1 - gw, py0 + 60 - ROW_SHIFT, gw, 16).build();
		list.add(setBtn);

		int sx = px0, sWidth = pw - 18;
		search = new SearchField(client.textRenderer, sx, py1 - 16, sWidth, 16, Text.literal("Search"));
		search.setMaxLength(64);
		search.setPlaceholder(Text.literal("Search...").formatted(Formatting.DARK_GRAY));
		search.setText(query);
		search.setChangedListener(t -> { query = t; page = 0; refresh(); });
		list.add(search);
		clearBtn = ButtonWidget.builder(Text.literal("Clear"), b -> setQuery("")).dimensions(px1 - 16, py1 - 16, 16, 16).build();
		list.add(clearBtn);

		for (ButtonWidget b : new ButtonWidget[] { containersBtn, lootBtn, backBtn, prevBtn, nextBtn, blacklistBtn,
				blacklistedBtn, trackedBtn, mapBtn, setBtn, clearBtn }) {
			if (b == null) continue;
			b.setAlpha(0f);
			b.setMessage(Text.empty());
		}

		cols = Math.max(1, (pw - 2) / 18);
		gx = px0 + (pw - cols * 18) / 2;
		gy = py0 + 92 - ROW_SHIFT;
		int rows = Math.max(1, (py1 - 22 - gy) / 18);
		for (int rr = 0; rr < rows; rr++) {
			for (int cc = 0; cc < cols; cc++) {
				final int idx = rr * cols + cc;
				ButtonWidget cell = ButtonWidget.builder(Text.empty(), b -> onCell(idx))
						.dimensions(gx + cc * 18, gy + rr * 18, 18, 18).build();
				cell.setAlpha(0f);
				cells.add(cell);
				list.add(cell);
			}
		}
		refresh();
	}

	private static void cycleMap() {
		if (RaidSession.map() != null) return;
		List<String> maps = new ArrayList<>(LootStore.maps());
		maps.add(0, LootStore.ALL);
		int i = maps.indexOf(LootStore.map());
		LootStore.setViewMap(maps.get((i + 1) % maps.size()));
		page = 0;
		refresh();
	}

	private static boolean containersSide(Mode m) { return m == Mode.CONTAINERS || m == Mode.LOOT_OF; }
	private static boolean lootSide(Mode m) { return m == Mode.LOOT || m == Mode.CONTAINERS_OF; }

	private static void switchSection(Mode m) {
		boolean swap = m == Mode.CONTAINERS ? lootSide(mode) : containersSide(mode);
		if (swap && RaidSession.map() == null) LootStore.setViewMap(LootStore.ALL);
		setTab(m);
	}

	private static void setTab(Mode m) {
		mode = m;
		focus = null;
		page = 0;
		history.clear();
		refresh();
	}

	private static void back() {
		if (history.isEmpty()) return;
		View v = history.pop();
		mode = v.mode();
		focus = v.focus();
		setQuery(v.query());
		page = v.page();
		refresh();
	}

	private static void setQuery(String q) {
		query = q == null ? "" : q;
		if (search != null && !search.getText().equals(query)) search.setText(query);
		page = 0;
		refresh();
	}

	private static void changePage(int d) {
		int pages = pageCount();
		page += d;
		if (page < 0) page = pages - 1;
		if (page >= pages) page = 0;
	}

	private static void onCell(int i) {
		int idx = page * Math.max(1, cells.size()) + i;
		if (idx < 0 || idx >= entries.size()) return;
		Entry e = entries.get(idx);
		if (mode == Mode.BLACKLIST) {
			LootStore.removeBlacklist(e.key());
			ItemView.clearCache();
			refresh();
			return;
		}
		if (shiftDown()) {
			if (e.container()) Tracking.toggleContainer(e.key());
			else Tracking.toggle(e.key());
			if (mode == Mode.TRACKED) refresh();
			return;
		}
		history.push(new View(mode, focus, page, query));
		mode = e.container() ? Mode.LOOT_OF : Mode.CONTAINERS_OF;
		focus = e.key();
		setQuery("");
	}

	private static boolean shiftDown() {
		long window = MinecraftClient.getInstance().getWindow().getHandle();
		return GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
				|| GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
	}

	private static Text containerTrackLine(String name) {
		return Tracking.isTrackedContainer(name)
				? Text.literal("Tracked, whatever it drops. Shift+click to stop").formatted(Formatting.AQUA)
				: ItemView.gray("Shift+click: track this container");
	}

	private static Text trackLine(String key) {
		return Tracking.isTracked(key)
				? Text.literal("Tracked - Shift+click to stop").formatted(Formatting.AQUA)
				: ItemView.gray("Shift+click: track");
	}

	private static int pageCount() {
		int per = Math.max(1, cells.size());
		return Math.max(1, (entries.size() + per - 1) / per);
	}

	private static void clampPage() {
		page = Math.max(0, Math.min(page, pageCount() - 1));
	}

	private static void blacklistFocused() {
		if (mode != Mode.LOOT_OF || focus == null) return;
		LootStore.addBlacklist(focus);
		ItemView.clearCache();
		setTab(Mode.CONTAINERS);
	}

	private static Entry blacklistEntry(String name) {
		return new Entry(true, name, () -> {
			List<Text> l = new ArrayList<>();
			l.add(Text.literal(name).formatted(Formatting.RED));
			l.add(ItemView.gray("Blacklisted - never tracked"));
			l.add(Blacklist.isBuiltin(name)
					? ItemView.gray("Built-in: can't be removed")
					: Text.literal("Click: remove from blacklist").formatted(Formatting.YELLOW));
			return l;
		});
	}

	private static void refresh() {
		List<Entry> out = new ArrayList<>();
		switch (mode) {
			case CONTAINERS -> {
				for (String n : LootStore.containerNames()) out.add(containerTab(n));
			}
			case LOOT -> {
				for (String k : LootStore.allItemKeys()) out.add(lootTab(k));
			}
			case LOOT_OF -> {
				if (focus != null) for (String k : LootStore.lootOf(focus)) out.add(lootInContainer(focus, k));
			}
			case CONTAINERS_OF -> {
				if (focus != null) for (String c : LootStore.containersOf(focus)) out.add(containerForItem(c, focus));
			}
			case BLACKLIST -> {
				for (String n : Blacklist.all()) out.add(blacklistEntry(n));
			}
			case TRACKED -> {
				for (String c : Tracking.containers()) out.add(containerTab(c));
				for (String k : Tracking.items()) out.add(lootTab(k));
			}
		}

		String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
		if (!q.isEmpty()) {
			out.removeIf(e -> {
				if (e.key().toLowerCase(Locale.ROOT).contains(q)) return false;
				if (!e.container() && ItemView.searchName(e.key()).contains(q)) return false;
				if (e.container()) return true;
				String id = LootStore.itemId(e.key());
				if (id != null && id.toLowerCase(Locale.ROOT).contains(q)) return false;
				return !ItemView.loreText(e.key()).contains(q);
			});
		}
		entries = out;
		clampPage();
	}

	private static Entry containerTab(String name) {
		return new Entry(true, name, () -> {
			List<Text> l = new ArrayList<>();
			l.add(Text.literal(name).formatted(Formatting.GOLD));
			l.add(ItemView.gray("Searched " + LootStore.mySearches(name) + " time(s)"));
			if (!LootStore.collectiveKnowsContainer(name)) l.add(Text.literal("New container").formatted(Formatting.GREEN));
			l.add(containerTrackLine(name));
			return l;
		});
	}

	private static Entry containerForItem(String name, String itemKey) {
		return new Entry(true, name, () -> {
			List<Text> l = new ArrayList<>();
			l.add(Text.literal(name).formatted(Formatting.GOLD));
			l.add(ItemView.chanceLine(name, itemKey));
			l.add(containerTrackLine(name));
			return l;
		});
	}

	private static Entry lootTab(String key) {
		return new Entry(false, key, () -> {
			List<Text> l = ItemView.tooltipOf(ItemView.lootStack(key));
			if (!LootStore.collectiveKnowsItem(key)) l.add(ItemView.newItem());
			l.add(trackLine(key));
			List<String> from = LootStore.containersOf(key);
			l.add(Text.empty());
			l.add(Text.literal("Dropped by:").formatted(Formatting.GRAY));
			int shown = Math.min(MAX_LISTED, from.size());
			for (int i = 0; i < shown; i++) l.add(Text.literal(" " + from.get(i)).formatted(Formatting.GOLD));
			if (from.size() > shown) l.add(ItemView.gray(" +" + (from.size() - shown) + " more"));
			return l;
		});
	}

	private static Entry lootInContainer(String container, String key) {
		return new Entry(false, key, () -> {
			List<Text> l = ItemView.tooltipOf(ItemView.lootStack(key));
			l.add(ItemView.chanceLine(container, key));
			l.add(trackLine(key));
			return l;
		});
	}

	private static final int MAX_LISTED = 8;

	private static void tab(DrawContext ctx, TextRenderer tr, ButtonWidget b, String label, Ui.Kind kind, int mx, int my) {
		if (b == null) return;
		Ui.Kind k = b.active ? kind : Ui.Kind.OFF;
		Ui.button(ctx, tr, b.getX(), b.getY(), b.getWidth(), b.getHeight(), label, k,
				Ui.inside(mx, my, b.getX(), b.getY(), b.getWidth(), b.getHeight()));
	}

	private static Entry hoveredEntry;

	private static void tooltipPass(MinecraftClient client, DrawContext ctx, int mx, int my) {
		if (hasPanel && hoveredEntry != null) ItemView.drawTooltip(client, ctx, hoveredEntry.lines().get(), mx, my);
	}

	private static void paint(MinecraftClient client, DrawContext ctx, int mx, int my) {
		hoveredEntry = null;
		if (!hasPanel) return;
		ItemView.beginFrame();
		TextRenderer tr = client.textRenderer;
		int pw = px1 - px0;

		if (backBtn != null) backBtn.active = !history.isEmpty();
		if (blacklistBtn != null) blacklistBtn.active = mode == Mode.LOOT_OF;
		boolean multi = pageCount() > 1;
		if (prevBtn != null) prevBtn.active = multi;
		if (nextBtn != null) nextBtn.active = multi;

		Ui.panel(ctx, px0 - 5, py0 - TITLE_H - 4, px1 + 3, py1 + 4);
		Ui.centered(ctx, tr, "Catalogue", (px0 + px1) / 2, py0 - TITLE_H + 4, Ui.GOLD);
		ctx.fill(px0, py0 - 7, px1, py0 - 6, 0xFF2E2E48);

		tab(ctx, tr, containersBtn, "Containers", mode == Mode.CONTAINERS || mode == Mode.LOOT_OF ? Ui.Kind.ACTIVE : Ui.Kind.BLUE, mx, my);
		tab(ctx, tr, lootBtn, "Loot", mode == Mode.LOOT || mode == Mode.CONTAINERS_OF ? Ui.Kind.ACTIVE : Ui.Kind.PURPLE, mx, my);
		tab(ctx, tr, backBtn, "Back", Ui.Kind.NORMAL, mx, my);
		tab(ctx, tr, prevBtn, "<", Ui.Kind.NORMAL, mx, my);
		tab(ctx, tr, nextBtn, ">", Ui.Kind.NORMAL, mx, my);
		tab(ctx, tr, blacklistBtn, "Blacklist this", Ui.Kind.DANGER, mx, my);
		tab(ctx, tr, blacklistedBtn, "Blacklisted", mode == Mode.BLACKLIST ? Ui.Kind.ACTIVE : Ui.Kind.NORMAL, mx, my);
		tab(ctx, tr, trackedBtn, "Tracked (" + (Tracking.items().size() + Tracking.containers().size()) + ")", mode == Mode.TRACKED ? Ui.Kind.ACTIVE : Ui.Kind.NORMAL, mx, my);
		if (mapBtn != null) mapBtn.active = RaidSession.map() == null;
		tab(ctx, tr, mapBtn, LootStore.ALL.equals(LootStore.map()) ? "All maps" : Minimap.mapName(LootStore.map()), mapBtn != null && mapBtn.active ? Ui.Kind.NORMAL : Ui.Kind.ACTIVE, mx, my);
		tab(ctx, tr, setBtn, "Set", Ui.Kind.NORMAL, mx, my);
		if (clearBtn != null) clearBtn.active = !query.isEmpty();
		tab(ctx, tr, clearBtn, "\u00D7", Ui.Kind.DANGER, mx, my);

		Ui.centered(ctx, tr, (page + 1) + "/" + pageCount(), px0 + pw / 2, py0 + 24, Ui.WHITE);

		String title = switch (mode) {
			case CONTAINERS -> "Containers (" + entries.size() + ")";
			case LOOT -> "Loot (" + entries.size() + ")";
			case LOOT_OF -> "Loot in: " + focus + " (" + entries.size() + ")";
			case CONTAINERS_OF -> "Found in: " + ItemView.displayName(focus) + " (" + entries.size() + ")";
			case BLACKLIST -> "Blacklisted (" + entries.size() + ")";
			case TRACKED -> "Tracked items (" + entries.size() + ")";
		};
		ctx.drawTextWithShadow(tr, tr.trimToWidth(title, pw), px0, py0 + 79 - ROW_SHIFT, Ui.GOLD);
		ctx.fill(px0, py0 + 89 - ROW_SHIFT, px1, py0 + 90 - ROW_SHIFT, 0xFF2E2E48);

		int start = page * Math.max(1, cells.size());
		Entry hovered = null;
		for (int i = 0; i < cells.size(); i++) {
			ButtonWidget b = cells.get(i);
			int x = gx + (i % cols) * 18, y = gy + (i / cols) * 18;
			int idx = start + i;
			boolean has = idx < entries.size();
			b.visible = has;
			b.active = has;
			if (!has) continue;
			Entry e = entries.get(idx);
			boolean hover = mx >= x && mx < x + 18 && my >= y && my < y + 18;

			ctx.fill(x, y, x + 17, y + 17, hover ? 0xFF2A2A40 : Ui.SLOT_BG);
			Ui.border(ctx, x, y, 17, 17, hover ? Ui.GOLD : 0xFF2A2A3E);
			ctx.drawItem(e.container() ? ItemView.gridContainer(e.key()) : ItemView.gridLoot(e.key()), x + 1, y + 1);

			if (e.container() ? Tracking.isTrackedContainer(e.key()) : Tracking.isTracked(e.key())) {
				ctx.fill(x + 1, y + 1, x + 7, y + 7, 0xFF000000);
				ctx.fill(x + 2, y + 2, x + 6, y + 6, Ui.GOLD);
			}
			int chanceCol = 0;
			boolean showChance = false;
			if (mode == Mode.LOOT_OF && focus != null) { chanceCol = Ui.rateColor(focus, e.key()); showChance = true; }
			else if (mode == Mode.CONTAINERS_OF && focus != null) { chanceCol = Ui.rateColor(e.key(), focus); showChance = true; }
			if (showChance) {
				ctx.fill(x + 11, y + 11, x + 16, y + 16, 0xFF000000);
				ctx.fill(x + 12, y + 12, x + 15, y + 15, chanceCol);
			}
			if (hover) hovered = e;
		}
		if (entries.isEmpty()) {
			String msg = query.isBlank() ? "No data yet." : "No matches.";
			ctx.drawTextWithShadow(tr, msg, gx, gy + 4, Ui.DIM);
		}

		hoveredEntry = hovered;
	}
}
