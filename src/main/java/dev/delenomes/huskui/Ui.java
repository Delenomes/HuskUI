package dev.delenomes.huskui;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;

final class Ui {
	static final int PANEL_TOP = 0xE0161625, PANEL_BOTTOM = 0xE00B0B14, BORDER = 0xFF39395A;
	static final int GOLD = 0xFFFFD257, WHITE = 0xFFFFFFFF, SOFT = 0xFFB8B8C8, DIM = 0xFF7C7C90;
	static final int SLOT_BG = 0xFF11111A, SLOT_EDGE = 0xFF3C3C55;

	enum Kind {
		NORMAL(0xFF1B1B2B, 0xFF3A3A55, SOFT, 0xFF2A2A40),
		ACTIVE(0xFF4A3A12, GOLD, GOLD, 0xFF5A4818),
		DANGER(0xFF3A1A1E, 0xFFB04050, 0xFFFF8A94, 0xFF4A2228),
		GOOD(0xFF1F3A26, 0xFF3F8F55, 0xFF8CF0A4, 0xFF28482F),
		BLUE(0xFF182638, 0xFF3F6FA8, 0xFF8CC4FF, 0xFF20344C),
		PURPLE(0xFF2A1B38, 0xFF8A4FB8, 0xFFD9A0FF, 0xFF38244A),
		OFF(0xFF15151F, 0xFF25253A, DIM, 0xFF15151F);

		final int bg, edge, text, hover;
		Kind(int bg, int edge, int text, int hover) { this.bg = bg; this.edge = edge; this.text = text; this.hover = hover; }
	}

	private Ui() {}

	static void border(DrawContext ctx, int x, int y, int w, int h, int color) {
		ctx.fill(x, y, x + w, y + 1, color);
		ctx.fill(x, y + h - 1, x + w, y + h, color);
		ctx.fill(x, y + 1, x + 1, y + h - 1, color);
		ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
	}

	static void panel(DrawContext ctx, int x0, int y0, int x1, int y1) {
		ctx.fillGradient(x0, y0, x1, y1, PANEL_TOP, PANEL_BOTTOM);
		border(ctx, x0, y0, x1 - x0, y1 - y0, BORDER);
		ctx.fill(x0 + 1, y0 + 1, x1 - 1, y0 + 3, 0xFFB8892A);
	}

	static void pill(DrawContext ctx, int x, int y, int w, int h, int bg, int edge) {
		ctx.fill(x, y + 1, x + w, y + h - 1, bg);
		ctx.fill(x + 1, y, x + w - 1, y + h, bg);
		ctx.fill(x, y + 2, x + 1, y + h - 2, edge);
		ctx.fill(x + w - 1, y + 2, x + w, y + h - 2, edge);
		ctx.fill(x + 2, y, x + w - 2, y + 1, edge);
		ctx.fill(x + 2, y + h - 1, x + w - 2, y + h, edge);
	}

	static void slot(DrawContext ctx, int x, int y, int size) {
		frame(ctx, x, y, size, size, SLOT_BG, SLOT_EDGE);
	}

	static void frame(DrawContext ctx, int x, int y, int w, int h, int bg, int edge) {
		ctx.fill(x, y, x + w, y + h, edge);
		ctx.fill(x + 1, y + 1, x + w - 1, y + h - 1, bg);
	}

	static void centered(DrawContext ctx, TextRenderer tr, String s, int cx, int y, int color) {
		ctx.drawTextWithShadow(tr, s, cx - tr.getWidth(s) / 2, y, color);
	}

	static void button(DrawContext ctx, TextRenderer tr, int x, int y, int w, int h, String label, Kind kind, boolean hover) {
		pill(ctx, x, y, w, h, hover && kind != Kind.OFF ? kind.hover : kind.bg, kind.edge);
		String t = tr.trimToWidth(label, w - 6);
		centered(ctx, tr, t, x + w / 2, y + (h - 8) / 2, kind.text);
	}

	static boolean inside(int mx, int my, int x, int y, int w, int h) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}

	static int rateColor(String container, String itemKey) {
		if (LootStore.isCalculating(container, itemKey)) return 0xFF8A8AA0;
		return chanceColor(LootStore.chance(container, itemKey));
	}

	static int chanceColor(Double ch) {
		if (ch == null) return 0xFF55E07A;
		if (ch >= 0.10) return 0xFF6BE675;
		if (ch >= 0.03) return 0xFFE6E36B;
		if (ch >= 0.01) return 0xFFF2A04B;
		return 0xFFE26BFF;
	}
}
