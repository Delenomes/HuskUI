package dev.delenomes.huskui;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

public class SettingsScreen extends Screen {
	private static final int ROW = 22, CTRL = 120;
	private int W;
	private static String selected = "Minimap";
	private static final String[] FEATURES = { "Minimap", "Catalogue", "Raid Planner", "Raid History", "Tracker" };
	private static final String MISC = "Miscellaneous";
	private static final int LEFT_W = 150;

	private final Screen parent;
	private final List<Object[]> labels = new ArrayList<>();
	private final List<ClickableWidget> scrollWidgets = new ArrayList<>();
	private int panelTop, panelBottom, viewTop, viewH, contentH, scroll;

	private <T extends ClickableWidget> T add(T w) {
		scrollWidgets.add(w);
		return addDrawableChild(w);
	}

	public SettingsScreen(Screen parent) {
		super(Text.literal("HuskUI Settings"));
		this.parent = parent;
	}

	static final class IntSlider extends SliderWidget {
		private final int min, max;
		private final IntConsumer onChange;

		IntSlider(int x, int y, int w, int h, int min, int max, int value, IntConsumer onChange) {
			super(x, y, w, h, Text.empty(), (value - min) / (double) (max - min));
			this.min = min;
			this.max = max;
			this.onChange = onChange;
			setAlpha(0f);
		}

		private int current() { return min + (int) Math.round(value * (max - min)); }

		@Override
		protected void updateMessage() {}

		@Override
		protected void applyValue() { onChange.accept(current()); }

		void paint(DrawContext ctx, TextRenderer tr) {
			int x = getX(), y = getY(), w = getWidth(), h = getHeight();
			boolean hot = active && isHovered();
			int ty = y + h / 2 - 2;
			ctx.fill(x + 2, ty, x + w - 2, ty + 4, active ? 0xFF11111A : 0xFF15151F);
			Ui.border(ctx, x + 2, ty, w - 4, 4, active ? Ui.SLOT_EDGE : 0xFF25253A);
			int kx = x + 4 + (int) Math.round(value * (w - 12));
			if (kx > x + 3) ctx.fill(x + 3, ty + 1, kx, ty + 3, active ? Ui.GOLD : 0xFF4A4A5A);
			Ui.pill(ctx, kx, y + 2, 5, h - 4, hot ? 0xFF5A4818 : 0xFF1B1B2B, active ? Ui.GOLD : 0xFF3A3A4A);
			String t = Integer.toString(current());
			ctx.drawTextWithShadow(tr, t, x - 6 - tr.getWidth(t), y + (h - 8) / 2, active ? Ui.WHITE : Ui.DIM);
		}
	}

	private static int optionCount(String feature) {
		return switch (feature) { case "Minimap" -> 6; case "Catalogue" -> 2; case "Raid Planner" -> 1; case "Raid History" -> 2; case "Tracker" -> 2; case "Miscellaneous" -> 3; default -> 0; };
	}

	private int px0() { return 10; }
	private int px1() { return width - 10; }
	private int rx0() { return px0() + 10 + LEFT_W + 14; }

	@Override
	protected void init() {
		labels.clear();
		scrollWidgets.clear();
		if (selected == null || optionCount(selected) == 0) selected = FEATURES[0];
		int x = rx0();
		W = Math.max(120, px1() - 10 - x);
		contentH = optionCount(selected) * ROW;
		panelTop = 8;
		panelBottom = height - 8;
		viewTop = 52;
		viewH = Math.max(ROW, height - 16 - viewTop);
		scroll = Math.max(0, Math.min(scroll, Math.max(0, contentH - viewH)));

		int lx = px0() + 10, ly = 44;
		int by = height - 8 - 10 - 20;
		int step = Math.max(16, Math.min(30, (by - 48 - 10 - ly) / FEATURES.length));
		for (String f : FEATURES) {
			boolean sel = f.equals(selected);
			addDrawableChild(new StyledButton(lx, ly, LEFT_W, step - 4, f, sel ? Ui.Kind.ACTIVE : Ui.Kind.NORMAL, b -> {
				selected = f;
				scroll = 0;
				clearAndInit();
			}));
			ly += step;
		}
		boolean misc = MISC.equals(selected);
		addDrawableChild(new StyledButton(lx, by - 48, LEFT_W, 20, MISC, misc ? Ui.Kind.ACTIVE : Ui.Kind.NORMAL, b -> {
			selected = MISC;
			scroll = 0;
			clearAndInit();
		}));
		addDrawableChild(new StyledButton(lx, by, LEFT_W, 20, "Done", Ui.Kind.NORMAL, b -> close()));
		addDrawableChild(new StyledButton(lx, by - 24, LEFT_W, 20, "Developer options...", Ui.Kind.NORMAL, b -> client.setScreen(new DevOptionsScreen(this))));

		options(selected, x, viewTop - scroll);
		for (ClickableWidget w : scrollWidgets) {
			boolean in = w.getY() >= viewTop && w.getY() + w.getHeight() <= viewTop + viewH;
			w.visible = in;
			if (!in) w.active = false;
		}
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		int max = Math.max(0, contentH - viewH);
		if (max == 0) return false;
		int ns = Math.max(0, Math.min(max, scroll - (int) Math.signum(verticalAmount) * ROW));
		if (ns != scroll) { scroll = ns; clearAndInit(); }
		return true;
	}

	private int options(String feature, int x, int y) {
		switch (feature) {
			case "Minimap" -> {
				y = toggle(x, y, "Render minimap", Tracking::minimap, Tracking::setMinimap);
				y = toggle(x, y, "Mark tracked containers", Tracking::minimapContainers, Tracking::setMinimapContainers);
				y = toggle(x, y, "Mark extraction points", Tracking::minimapExtracts, Tracking::setMinimapExtracts);
				y = toggle(x, y, "Mark doors for keys you carry", Tracking::minimapDoors, Tracking::setMinimapDoors);
				y = choice(x, y, "Minimap position", Tracking.minimapLeft() ? "Top left" : "Top right",
						() -> Tracking.setMinimapLeft(!Tracking.minimapLeft()));
				y = slider(x, y, "Minimap size (%)", 50, 150, Tracking.minimapSize(), Tracking::setMinimapSize, true);
			}
			case "Catalogue" -> {
				String rate = switch (Tracking.rateDisplay()) { case "percent" -> "Percent"; case "weight" -> "Weight"; default -> "Weight + percent"; };
				y = choice(x, y, "Drop rate display", rate, Tracking::cycleRateDisplay);
				y = toggle(x, y, "Hide the catalogue during raids", Tracking::catalogueHideInRaid, Tracking::setCatalogueHideInRaid);
			}
			case "Raid Planner" -> {
				y = toggle(x, y, "Enter Raid Planner upon opening queue menu", Tracking::plannerOnQueueMenu, Tracking::setPlannerOnQueueMenu);
			}
			case "Raid History" -> {
				y = toggle(x, y, "Record raid overviews", Tracking::raidOverview, Tracking::setRaidOverview);
				if (FlashbackLink.installed()) y = toggle(x, y, "Record raids with Flashback", Tracking::flashbackRaids, Tracking::setFlashbackRaids);
				else y = unavailable(x, y, "Record raids with Flashback", "Not installed");
			}
			case "Tracker" -> {
				y = toggle(x, y, "In-world indicators for empty potential container spots", Tracking::spotIndicators, Tracking::setSpotIndicators);
				y = toggle(x, y, "Show a warning when tracking leads to an empty spot", Tracking::emptySpotWarning, Tracking::setEmptySpotWarning);
			}
			case "Miscellaneous" -> {
				y = toggle(x, y, "Return to Hideout when put in spectator", Tracking::autoSpawn, Tracking::setAutoSpawn);
				y = toggle(x, y, "Autosearch", Tracking::autoSearch, Tracking::setAutoSearch);
				y = toggle(x, y, "Tell me when a new HuskUI version is out", Tracking::updateNotice, Tracking::setUpdateNotice);
			}
			default -> {}
		}
		return y;
	}

	private int toggle(int x, int y, String label, BooleanSupplier get, java.util.function.Consumer<Boolean> set) {
		boolean on = get.getAsBoolean();
		labels.add(new Object[] { label, x + 10, y + 7 });
		add(new StyledButton(x + W - CTRL - 6, y + 1, CTRL, ROW - 2, on ? "Enabled" : "Disabled", on ? Ui.Kind.GOOD : Ui.Kind.DANGER, b -> {
			set.accept(!get.getAsBoolean());
			clearAndInit();
		}));
		return y + ROW;
	}

	private int unavailable(int x, int y, String label, String value) {
		labels.add(new Object[] { label, x + 10, y + 7, false });
		StyledButton b = add(new StyledButton(x + W - CTRL - 6, y + 1, CTRL, ROW - 2, value, Ui.Kind.OFF, w -> {}));
		b.active = false;
		return y + ROW;
	}

	private int choice(int x, int y, String label, String value, Runnable next) {
		labels.add(new Object[] { label, x + 10, y + 7 });
		add(new StyledButton(x + W - CTRL - 6, y + 1, CTRL, ROW - 2, value, Ui.Kind.NORMAL, b -> {
			next.run();
			clearAndInit();
		}));
		return y + ROW;
	}

	private int slider(int x, int y, String label, int min, int max, int value, IntConsumer set, boolean enabled) {
		labels.add(new Object[] { label, x + 10, y + 7, enabled });
		IntSlider s = new IntSlider(x + W - CTRL - 6, y + 1, CTRL, ROW - 2, min, max, value, set);
		s.active = enabled;
		add(s);
		return y + ROW;
	}

	private boolean backdropDrawn;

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
		Ui.panel(ctx, px0(), panelTop, px1(), panelBottom);
		ctx.drawTextWithShadow(tr, "HuskUI Settings", px0() + 12, 18, Ui.GOLD);
		ctx.drawTextWithShadow(tr, "Features", px0() + 12, 32, Ui.DIM);
		int x = rx0();
		ctx.fill(x - 8, 30, x - 7, panelBottom - 6, 0xFF2E2E48);
		int sepY = height - 8 - 10 - 20 - 48 - 5;
		ctx.fill(px0() + 10, sepY, px0() + 10 + LEFT_W, sepY + 1, 0xFF2E2E48);
		ctx.drawTextWithShadow(tr, selected, x, 32, Ui.WHITE);
		ctx.fill(x, 44, x + W, 45, 0xFF2E2E48);
		for (Object[] l : labels) {
			int ry = (Integer) l[2] - 7;
			if (ry < viewTop || ry + ROW > viewTop + viewH) continue;
			Ui.pill(ctx, x, ry, W, ROW - 1, 0x90101019, 0xFF25253A);
			boolean on = l.length < 4 || (Boolean) l[3];
			ctx.drawTextWithShadow(tr, (String) l[0], (Integer) l[1], (Integer) l[2], on ? Ui.WHITE : Ui.DIM);
		}
		if (contentH > viewH) {
			int bh = Math.max(12, viewH * viewH / contentH);
			int by = viewTop + (viewH - bh) * scroll / Math.max(1, contentH - viewH);
			ctx.fill(px1() - 8, viewTop, px1() - 6, viewTop + viewH, 0xFF15151F);
			ctx.fill(px1() - 8, by, px1() - 6, by + bh, Ui.GOLD);
		}
		super.render(ctx, mouseX, mouseY, delta);
		for (ClickableWidget w : scrollWidgets) if (w instanceof IntSlider sl && sl.visible) sl.paint(ctx, tr);
	}

	@Override
	public void close() {
		if (client != null) client.setScreen(parent);
	}
}
