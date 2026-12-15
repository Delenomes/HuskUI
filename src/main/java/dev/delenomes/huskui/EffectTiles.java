package dev.delenomes.huskui;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffectCategory;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class EffectTiles {
	private static final int T = 28, GAP = 2, INV_W = 176, INV_H = 166;
	private static final int EDGE_GOOD = 0xFF52527A, EDGE_BAD = 0xFF8A3A3A, EDGE_HOVER = Ui.GOLD;

	private static Screen screen;
	private static List<Text> tip;

	private EffectTiles() {}

	static void register() {
		ScreenEvents.AFTER_INIT.register((client, s, sw, sh) -> {
			if (!(s instanceof InventoryScreen)) return;
			if (!HuskGate.display()) { screen = null; return; }
			screen = s;
			Screens.getButtons(s).add(new DrawLayer((ctx, mx, my) -> render(client, s, ctx, mx, my)));
			ScreenEvents.afterRender(s).register((x, ctx, mx, my, delta) -> {
				if (tip != null) ItemView.drawTooltip(client, ctx, tip, mx, my);
			});
			ScreenEvents.remove(s).register(x -> { if (screen == x) screen = null; });
		});
	}

	public static boolean replaces() {
		MinecraftClient c = MinecraftClient.getInstance();
		return screen != null && c.currentScreen == screen;
	}

	private static void render(MinecraftClient client, Screen s, DrawContext ctx, int mx, int my) {
		tip = null;
		if (client.player == null) return;
		List<StatusEffectInstance> effects = new ArrayList<>(client.player.getStatusEffects());
		if (effects.isEmpty()) return;
		Collections.sort(effects);

		TextRenderer tr = client.textRenderer;
		int invX = CommandPanel.inventoryLeft(s), invTop = (s.height - INV_H) / 2;
		int perRow = Math.max(1, (Math.max(INV_W, s.width - 20) + GAP) / (T + GAP));
		int rows = (effects.size() + perRow - 1) / perRow;
		int centre = invX + INV_W / 2;

		for (int r = 0; r < rows; r++) {
			int from = r * perRow, to = Math.min(effects.size(), from + perRow), n = to - from;
			int rowW = n * T + (n - 1) * GAP;
			int x = Math.max(2, Math.min(centre - rowW / 2, s.width - 2 - rowW));
			int y = Math.max(2, invTop - 3 - T - (rows - 1 - r) * (T + GAP));
			for (int i = from; i < to; i++, x += T + GAP) {
				StatusEffectInstance e = effects.get(i);
				boolean hover = Ui.inside(mx, my, x, y, T, T);
				boolean bad = e.getEffectType().value().getCategory() == StatusEffectCategory.HARMFUL;
				Ui.pill(ctx, x, y, T, T, hover ? 0xFF1B1B2B : 0xFF0D0D16, hover ? EDGE_HOVER : bad ? EDGE_BAD : EDGE_GOOD);
				Identifier sprite = sprite(e.getEffectType());
				if (sprite != null) ctx.drawGuiTexture(RenderPipelines.GUI_TEXTURED, sprite, x + (T - 18) / 2, y + 2, 18, 18);
				String time = shortTime(e);
				boolean ending = !e.isInfinite() && e.getDuration() < 200;
				ctx.drawTextWithShadow(tr, time, x + (T - tr.getWidth(time)) / 2 + 1, y + 19, ending ? 0xFFFF5555 : Ui.WHITE);
				if (hover) tip = tooltip(e);
			}
		}
	}

	private static Identifier sprite(RegistryEntry<StatusEffect> type) {
		return type.getKey().map(RegistryKey::getValue).map(id -> id.withPrefixedPath("mob_effect/")).orElse(null);
	}

	private static String shortTime(StatusEffectInstance e) {
		if (e.isInfinite()) return "\u221E";
		int s = Math.max(0, e.getDuration() / 20);
		if (s >= 3600) return (s / 3600) + "h" + String.format("%02d", (s % 3600) / 60);
		return (s / 60) + ":" + String.format("%02d", s % 60);
	}

	private static List<Text> tooltip(StatusEffectInstance e) {
		List<Text> l = new ArrayList<>();
		MutableText name = Text.translatable(e.getEffectType().value().getTranslationKey()).copy();
		int amp = e.getAmplifier();
		if (amp >= 1 && amp <= 9) name.append(" ").append(Text.translatable("enchantment.level." + (amp + 1)));
		else if (amp > 9) name.append(" " + (amp + 1));
		boolean bad = e.getEffectType().value().getCategory() == StatusEffectCategory.HARMFUL;
		l.add(name.formatted(bad ? Formatting.RED : Formatting.WHITE));
		l.add(ItemView.gray(e.isInfinite() ? "Infinite" : longTime(e.getDuration() / 20)));
		return l;
	}

	private static String longTime(int s) {
		if (s >= 3600) return String.format("%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
		return String.format("%d:%02d", s / 60, s % 60);
	}
}
