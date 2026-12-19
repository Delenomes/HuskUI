package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.TitleScreen;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;

final class PresetScreen extends Screen {
	private static final String INTRO = "Pick a preset to start with. Every setting can be changed later in the HuskUI settings.";
	private static final String[][] NEWCOMER = {
			{ "Drop rate display", "Percent" },
			{ "Enter Raid Planner upon opening queue menu", "On" },
			{ "Autosearch", "On" } };
	private static final String[][] VETERAN = {
			{ "Hide the catalogue during raids", "On" },
			{ "Enter Raid Planner upon opening queue menu", "On" },
			{ "In-world indicators for empty potential container spots", "Off" },
			{ "Show a warning when tracking leads to an empty spot", "Off" },
			{ "Autosearch", "Off" } };

	private final Screen parent;
	private int x0, y0, pw, ph, cw, cardY, cardH;
	private boolean backdropDrawn;

	PresetScreen(Screen parent) {
		super(Text.literal("HuskUI settings presets"));
		this.parent = parent;
	}

	static void tick(MinecraftClient c) {
		if (Tracking.presetPending() && c.getOverlay() == null && c.currentScreen instanceof TitleScreen t) c.setScreen(new PresetScreen(t));
	}

	@Override
	protected void init() {
		pw = Math.min(width - 20, 460);
		cw = (pw - 32) / 2;
		int intro = textRenderer.wrapLines(Text.literal(INTRO), pw - 24).size();
		cardH = 36 + Math.max(lines(NEWCOMER), lines(VETERAN)) * 10 + 4;
		ph = 24 + intro * 10 + 8 + cardH + 12;
		x0 = (width - pw) / 2;
		y0 = Math.max(8, (height - ph) / 2);
		cardY = y0 + 24 + intro * 10 + 8;
		int ax = x0 + 12, bx = ax + cw + 8;
		addDrawableChild(new StyledButton(ax + 6, cardY + 8, cw - 12, 20, "I'm new to Husk", Ui.Kind.NORMAL, b -> pick(true)));
		addDrawableChild(new StyledButton(bx + 6, cardY + 8, cw - 12, 20, "I have played these games before", Ui.Kind.NORMAL, b -> pick(false)));
	}

	private int lines(String[][] rows) {
		int n = 0;
		for (String[] r : rows) n += textRenderer.wrapLines(row(r), cw - 12).size();
		return n;
	}

	private static Text row(String[] r) {
		int c = "On".equals(r[1]) ? Ui.Kind.GOOD.text : "Off".equals(r[1]) ? Ui.Kind.DANGER.text : Ui.WHITE;
		return Text.literal(r[0] + ": ").withColor(Ui.SOFT).append(Text.literal(r[1]).withColor(c));
	}

	private void pick(boolean newcomer) {
		Tracking.applyPreset(newcomer);
		if (client != null) client.setScreen(parent);
	}

	@Override
	public boolean shouldCloseOnEsc() { return false; }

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
		Ui.panel(ctx, x0, y0, x0 + pw, y0 + ph);
		ctx.drawTextWithShadow(tr, title, x0 + 12, y0 + 10, Ui.GOLD);
		int y = y0 + 24;
		for (OrderedText l : tr.wrapLines(Text.literal(INTRO), pw - 24)) { ctx.drawTextWithShadow(tr, l, x0 + 12, y, Ui.SOFT); y += 10; }
		card(ctx, tr, x0 + 12, NEWCOMER);
		card(ctx, tr, x0 + 12 + cw + 8, VETERAN);
		super.render(ctx, mouseX, mouseY, delta);
	}

	private void card(DrawContext ctx, TextRenderer tr, int x, String[][] rows) {
		Ui.pill(ctx, x, cardY, cw, cardH, 0x90101019, 0xFF25253A);
		int y = cardY + 36;
		for (String[] r : rows) for (OrderedText l : tr.wrapLines(row(r), cw - 12)) { ctx.drawTextWithShadow(tr, l, x + 6, y, Ui.WHITE); y += 10; }
	}
}
