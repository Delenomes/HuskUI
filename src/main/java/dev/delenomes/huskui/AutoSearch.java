package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AutoSearch {
	private static final int DELAY = 20, GIVE_UP = 30;
	private static final int SLOT = 8;
	private static final Pattern PH = Pattern.compile("husk:loot_placeholder\"?\\s*:\\s*\"?([A-Z_]+)");

	private static ScreenHandler handler;
	private static int ticks;
	private static boolean done;

	private AutoSearch() {}

	static void tick(MinecraftClient c) {
		if (!(c.currentScreen instanceof HandledScreen<?> hs) || c.player == null || c.interactionManager == null) { handler = null; return; }
		ScreenHandler h = hs.getScreenHandler();
		if (h != handler) { handler = h; ticks = 0; done = false; }
		if (done || !Tracking.autoSearch() || !Checklist.raidWorld(c)) return;
		if (++ticks < DELAY) return;
		if (ticks > GIVE_UP) { done = true; return; }
		if (h == c.player.playerScreenHandler || h.slots.size() <= SLOT) { done = true; return; }
		Slot s = h.slots.get(SLOT);
		if (s.inventory == c.player.getInventory()) { done = true; return; }
		if (!"SEARCH".equals(placeholder(s.getStack()))) return;
		done = true;
		c.interactionManager.clickSlot(h.syncId, SLOT, 0, SlotActionType.PICKUP, c.player);
	}

	private static String data(ItemStack st) {
		try {
			NbtComponent d = st.get(DataComponentTypes.CUSTOM_DATA);
			return d == null ? null : d.copyNbt().toString();
		} catch (Throwable t) {
			return null;
		}
	}

	private static String placeholder(ItemStack st) {
		String d = data(st);
		if (d == null) return null;
		Matcher m = PH.matcher(d);
		return m.find() ? m.group(1) : null;
	}
}
