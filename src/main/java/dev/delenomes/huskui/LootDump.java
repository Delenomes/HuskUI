package dev.delenomes.huskui;

import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class LootDump {
	static final int SLOTS = 45, ARMOR = 36, OFFHAND = 40, CRAFT = 41;
	static final int NONE = -2, ANY = -1;
	static final int WHITE = 0xFFF2F2F2;
	private static final int[] COLORS = { 0xFFE8574D, 0xFF4DA6FF, 0xFF5FD07A, 0xFFFFA63D, 0xFFB987FF,
			0xFF4DE0D0, 0xFFFF7FC8, 0xFFC8E05A, 0xFF8C9CFF, 0xFFE0A070 };
	private static final EquipmentSlot[] ARMOR_SLOTS = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET };
	private static final int AWAY_TICKS = 40;

	private static boolean on, picking;
	private static int away;
	private static int built = Integer.MIN_VALUE;
	private static final List<StashCache.Storage> order = new ArrayList<>();
	private static final Map<String, Integer> home = new HashMap<>();
	private static final int[] target = new int[SLOTS];

	private LootDump() {}

	static boolean on() { return on; }

	static void toggle() {
		on = !on;
		away = 0;
		if (on) refresh(MinecraftClient.getInstance());
	}

	static boolean picking() { return picking; }

	static void togglePicking() {
		picking = !picking;
		if (on) refresh(MinecraftClient.getInstance());
	}

	static ItemStack stack(MinecraftClient c, int id) {
		if (c.player == null || id < 0 || id >= SLOTS) return ItemStack.EMPTY;
		if (id < ARMOR) return c.player.getInventory().getStack(id);
		if (id < OFFHAND) return c.player.getEquippedStack(ARMOR_SLOTS[id - ARMOR]);
		if (id == OFFHAND) return c.player.getOffHandStack();
		return c.player.playerScreenHandler.getSlot(1 + id - CRAFT).getStack();
	}

	static int target(int id) { return on && id >= 0 && id < SLOTS ? target[id] : NONE; }

	static int color(StashCache.Storage s) {
		int i = order.indexOf(s);
		return i < 0 ? 0 : COLORS[i % COLORS.length];
	}

	static StashCache.Storage storage(int t) { return t >= 0 && t < order.size() ? order.get(t) : null; }

	static boolean targeted(StashCache.Storage s) {
		if (!on) return false;
		int i = order.indexOf(s);
		if (i < 0) return false;
		for (int t : target) if (t == i) return true;
		return false;
	}

	static void tick(MinecraftClient c) {
		boolean viewer = c.currentScreen instanceof StashViewerScreen;
		if (!viewer) picking = false;
		if (!on) return;
		boolean stash = viewer || c.currentScreen instanceof GenericContainerScreen gs && StashCache.isStashScreen(gs);
		if (stash) away = 0;
		else if (++away > AWAY_TICKS) { on = false; return; }
		refresh(c);
	}

	static void refresh(MinecraftClient c) {
		rebuild();
		for (int id = 0; id < SLOTS; id++) target[id] = match(stack(c, id), id);
	}

	private static int match(ItemStack st, int id) {
		if (st == null || st.isEmpty() || Tracking.dumpIgnored(id)) return NONE;
		String k = StashViewerScreen.dupeKey(st);
		Integer h = k == null ? null : home.get(k);
		return h == null ? ANY : h;
	}

	private static void rebuild() {
		List<StashCache.Storage> all = StashCache.all();
		if (built == StashCache.version() && all.equals(order)) return;
		built = StashCache.version();
		order.clear();
		order.addAll(all);
		home.clear();
		Map<String, int[]> best = new HashMap<>();
		for (int i = 0; i < order.size(); i++) {
			StashCache.Storage s = order.get(i);
			if (!s.seen || s.hubSlot < 0) continue;
			Map<String, Integer> count = new HashMap<>();
			for (ItemStack st : s.stacks()) {
				if (st == null) continue;
				String k = StashViewerScreen.dupeKey(st);
				if (k != null) count.merge(k, st.getCount(), Integer::sum);
			}
			for (Map.Entry<String, Integer> e : count.entrySet()) {
				int[] b = best.get(e.getKey());
				if (b == null || e.getValue() > b[1]) best.put(e.getKey(), new int[] { i, e.getValue() });
			}
		}
		for (Map.Entry<String, int[]> e : best.entrySet()) home.put(e.getKey(), e.getValue()[0]);
	}

	static void register() {
		ItemTooltipCallback.EVENT.register((stack, context, type, lines) -> tooltip(MinecraftClient.getInstance(), stack, lines));
	}

	private static boolean hasSpace(GenericContainerScreenHandler h) {
		for (int i = 0; i < h.getRows() * 9; i++) if (h.getSlot(i).getStack().isEmpty()) return true;
		return false;
	}

	private static void tooltip(MinecraftClient c, ItemStack stack, List<Text> lines) {
		if (!on || c.player == null || !(c.currentScreen instanceof GenericContainerScreen gs)) return;
		GenericContainerScreenHandler h = gs.getScreenHandler();
		StashCache.Storage s = StashCache.active(h);
		if (s == null) return;
		int id = -1;
		for (int i = 0; i < ARMOR && id < 0; i++) if (c.player.getInventory().getStack(i) == stack) id = i;
		if (id < 0) return;
		int t = target[id];
		if (t == NONE) {
			if (Tracking.dumpIgnored(id)) lines.add(ItemView.gray("Ignored in Loot dump"));
			return;
		}
		StashCache.Storage to = storage(t);
		if (to == s) lines.add(Text.literal("Loot dump: " + s.name + " (this storage)").withColor(color(s)));
		else if (to != null) lines.add(Text.literal("Loot dump: " + to.name).withColor(color(to)));
		else if (hasSpace(h)) lines.add(Text.literal("Loot dump: any storage with space").withColor(WHITE));
		else lines.add(ItemView.gray("Loot dump: no space in " + s.name));
	}

	public static void render(Screen screen, DrawContext ctx) {
		MinecraftClient c = MinecraftClient.getInstance();
		if (!on || c.player == null || !(screen instanceof GenericContainerScreen gs)) return;
		GenericContainerScreenHandler h = gs.getScreenHandler();
		StashCache.Storage s = StashCache.active(h);
		if (s == null) return;
		ctx.createNewRootLayer();
		int here = order.indexOf(s);
		int rows = h.getRows();
		boolean space = hasSpace(h);
		int x0 = (gs.width - 176) / 2, y0 = (gs.height - (114 + rows * 18)) / 2;
		for (Slot slot : h.slots) {
			if (slot.inventory != c.player.getInventory()) continue;
			int id = slot.getIndex();
			if (id < 0 || id >= ARMOR) continue;
			int t = target[id];
			if (t >= 0 && t == here) outline(ctx, x0 + slot.x, y0 + slot.y, color(s), true);
			else if (t == ANY && space) outline(ctx, x0 + slot.x, y0 + slot.y, WHITE, false);
		}
	}

	static void outline(DrawContext ctx, int x, int y, int color, boolean thick) {
		Ui.border(ctx, x - 1, y - 1, 18, 18, color);
		if (thick) Ui.border(ctx, x - 2, y - 2, 20, 20, color);
	}
}
