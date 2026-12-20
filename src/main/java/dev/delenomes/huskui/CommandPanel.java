package dev.delenomes.huskui;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

final class CommandPanel {
	private record Btn(Commands.Entry entry, ButtonWidget widget, int page, int group, int row, int col) {}

	private static int page = 0;
	private static int animFrom = 0, animTo = 0;
	private static long animStart;
	private static final long ANIM_MS = 280;

	private static final int[][] TINTS = {
			{ 0xFF3A1A1E, 0xFFB04050, 0xFF4A2228 },
			{ 0xFF1A2A3A, 0xFF4A80B0, 0xFF223648 },
			{ 0xFF2E2A14, 0xFFB8982A, 0xFF3C3619 },
	};
	private static final long COOLDOWN_MS = 1000;
	private static final int ICON = 16, GAP = 3, SIDE = 3, SPARE = 6;
	private static final String[] WIDTH_LABELS = { "Workbench" };

	private static final class Panel {
		final List<Btn> buttons = new ArrayList<>();
		ButtonWidget toggle;
		List<Text> tip;
		boolean leftWas = true;
	}

	private static long lastSent;
	private static long lastClick;

	private CommandPanel() {}

	static void register() {
		CommandWatch.register();
		ScreenEvents.AFTER_INIT.register((client, screen, sw, sh) -> {
			if (!(screen instanceof InventoryScreen) || !HuskGate.display()) return;
			Panel p = setup(screen);
			if (p == null) return;
			list(screen).add(new DrawLayer((ctx, mx, my) -> render(client, screen, p, ctx, mx, my)));
			ScreenEvents.afterRender(screen).register((s, ctx, mx, my, delta) -> {
				if (p.tip != null) ItemView.drawTooltip(client, ctx, p.tip, mx, my);
			});
		});
	}

	private static List<ClickableWidget> list(Screen screen) { return Screens.getButtons(screen); }

	private static Panel setup(Screen screen) {
		List<ClickableWidget> list = Screens.getButtons(screen);

		for (ClickableWidget w : list) {
			if (w.getWidth() == 20 && w.getHeight() == 18 && w.getY() == screen.height / 2 - 22) {
				w.visible = false;
				w.active = false;
			}
		}
		if (RaidSession.map() != null) return null;
		Panel p = new Panel();
		addPage(p, list, Commands.groups(), 0);
		addPage(p, list, Commands.modules(), 1);
		p.toggle = ButtonWidget.builder(Text.empty(), b -> flip()).dimensions(0, 0, 20, 20).build();
		p.toggle.setAlpha(0f);
		p.toggle.visible = false;
		list.add(p.toggle);
		return p;
	}

	private static void addPage(Panel p, List<ClickableWidget> list, List<Commands.Group> groups, int pg) {
		int row = 0;
		for (int g = 0; g < groups.size(); g++) {
			List<Commands.Entry> es = groups.get(g).buttons;
			for (int i = 0; i < es.size(); i++) {
				Commands.Entry e = es.get(i);
				ButtonWidget w = ButtonWidget.builder(Text.empty(), b -> press(e, "button")).dimensions(0, 0, 20, 20).build();
				w.setAlpha(0f);
				w.visible = false;
				list.add(w);
				p.buttons.add(new Btn(e, w, pg, g, row + i / 2, i % 2));
			}
			row += (es.size() + 1) / 2;
		}
	}

	private static boolean animating() { return animFrom != animTo && System.currentTimeMillis() - animStart < ANIM_MS; }

	private static void flip() {
		if (animating()) return;
		animFrom = page;
		animTo = 1 - page;
		page = animTo;
		animStart = System.currentTimeMillis();
	}

	private static float modulesShown() {
		if (!animating()) { animFrom = animTo = page; return page; }
		float t = Math.min(1f, (System.currentTimeMillis() - animStart) / (float) ANIM_MS);
		float e = t < 0.5f ? 4 * t * t * t : 1 - (float) Math.pow(-2 * t + 2, 3) / 2;
		return animTo == 1 ? e : 1 - e;
	}

	private static void press(Commands.Entry e, String via) {
		long now = System.currentTimeMillis();
		lastClick = now;
		String c = e.command.trim();
		if (c.startsWith("/")) c = c.substring(1);
		if (c.isEmpty()) return;
		if (now - lastSent < COOLDOWN_MS) {
			System.out.println("[HuskUI] quick command /" + c + " (" + via + "): not sent, clicked again within 1 s");
			return;
		}
		if (CommandWatch.waitingFor(c)) {
			System.out.println("[HuskUI] quick command /" + c + " (" + via + "): not sent, still waiting for the server's answer to the last one");
			return;
		}
		MinecraftClient mc = MinecraftClient.getInstance();
		if (mc.player == null || mc.player.networkHandler == null) return;
		lastSent = now;
		String command = HallRotation.adjust(c);
		if (mc.currentScreen instanceof HandledScreen<?> hs) {
			hs.close();
			CommandWatch.later(c, command, via + ", inventory closed first");
		} else {
			CommandWatch.send(mc, c, command, via, false);
		}
	}

	private static String missed(MinecraftClient client, Screen s, Btn b, int mx, int my) {
		ButtonWidget w = b.widget();
		String under;
		try {
			under = s.hoveredElement(mx, my).map(el -> el == w ? "this button" : el.getClass().getName()).orElse("nothing");
		} catch (Throwable t) {
			under = "? (" + t + ")";
		}
		return (client.currentScreen == s ? "" : "NOT the open screen, ") + "under the mouse " + under
				+ ", click area " + (w.visible ? "shown" : "hidden") + (w.active ? "" : " inactive")
				+ " at " + w.getX() + "," + w.getY() + " " + w.getWidth() + "x" + w.getHeight()
				+ (s.children().contains(w) ? "" : ", NOT in the screen's list")
				+ ", focused " + (s.getFocused() == null ? "nothing" : s.getFocused().getClass().getName())
				+ (s.isDragging() ? ", dragging" : "") + " | " + CommandWatch.state(client);
	}

	static int inventoryLeft(Screen s) {
		int def = (s.width - 176) / 2;
		for (ClickableWidget w : Screens.getButtons(s)) {
			if (w.getWidth() == 20 && w.getHeight() == 18 && w.getY() == s.height / 2 - 22) return w.getX() - 104;
		}
		return def;
	}

	private static Btn drawPage(Panel p, DrawContext ctx, TextRenderer tr, int pg, int x0, int y0, int bw, int bh, int gap, int pad, int head,
			boolean iconOnly, int mx, int my, boolean canHover) {
		Btn hovered = null;
		for (Btn b : p.buttons) {
			if (b.page() != pg) continue;
			int bx = x0 + pad + b.col() * (bw + gap);
			int by = y0 + head + b.row() * (bh + gap) + b.group() * 2;
			ButtonWidget w = b.widget();
			w.setPosition(bx, by);
			w.setWidth(bw);
			boolean hover = canHover && Ui.inside(mx, my, bx, by, bw, bh);
			int[] tint = TINTS[(b.group() + (pg == 1 ? 1 : 0)) % TINTS.length];
			Ui.pill(ctx, bx, by, bw, bh, hover ? tint[2] : tint[0], tint[1]);
			if (iconOnly) {
				ctx.drawItem(b.entry().stack(), bx + (bw - 16) / 2, by + 2);
			} else {
				String label = b.entry().label;
				int room = bw - 2 * SIDE - ICON - GAP;
				if (tr.getWidth(label) > room) label = tr.trimToWidth(label, room);
				int content = ICON + GAP + tr.getWidth(label);
				int cx = bx + Math.max(SIDE, (bw - content) / 2);
				ctx.drawItem(b.entry().stack(), cx, by + 2);
				ctx.drawTextWithShadow(tr, label, cx + ICON + GAP, by + 6, Ui.WHITE);
			}
			if (hover) hovered = b;
		}
		return hovered;
	}

	private static void hideAll(Panel p) {
		for (Btn b : p.buttons) b.widget().visible = false;
		if (p.toggle != null) p.toggle.visible = false;
	}

	private static void render(MinecraftClient client, Screen s, Panel p, DrawContext ctx, int mx, int my) {
		p.tip = null;
		if (p.buttons.isEmpty()) return;
		int invX = inventoryLeft(s);
		boolean bookOpen = Math.abs(invX - (s.width - 176) / 2) > 3;
		int avail = invX - 20;
		if (bookOpen || avail < 62) { hideAll(p); return; }

		TextRenderer tr = client.textRenderer;
		int want = 66;
		for (String l : WIDTH_LABELS) want = Math.max(want, ICON + GAP + tr.getWidth(l) + 2 * SIDE + SPARE);
		for (Btn b : p.buttons) want = Math.max(want, ICON + GAP + tr.getWidth(b.entry().label) + 2 * SIDE + SPARE);
		int bw = Math.max(26, Math.min(want, (avail - 20) / 2));
		boolean iconOnly = bw < 52;
		int bh = 20, gap = 4, pad = 8, head = 16;
		int rows = 0, groupsN = 0;
		for (Btn b : p.buttons) rows = Math.max(rows, b.row() + 1);
		groupsN = Math.max(Commands.groups().size(), Commands.modules().size());
		int panelW = 2 * bw + gap + 2 * pad;
		int contentH = rows * (bh + gap) + (groupsN - 1) * 2;
		int panelH = head + contentH + 4 + bh + pad;
		int x1 = invX - 18, x0 = x1 - panelW;
		int y0 = (s.height - 166) / 2;
		int cy0 = y0 + head - 2, cy1 = y0 + head + contentH;

		float shown = modulesShown();
		boolean moving = animating();
		Ui.panel(ctx, x0, y0, x1, y0 + panelH);
		String note = CommandWatch.status();
		if (note != null) Ui.centered(ctx, tr, tr.trimToWidth(note, panelW - 8), (x0 + x1) / 2, y0 + 6, 0xFFFF8A65);
		else Ui.centered(ctx, tr, page == 1 ? "Modules" : "Quick commands", (x0 + x1) / 2, y0 + 6, Ui.GOLD);

		int lineY = cy0 + Math.round(shown * (cy1 - cy0));
		Btn hovered = null;
		if (lineY > cy0) {
			ctx.enableScissor(x0 + 1, cy0, x1 - 1, lineY);
			Btn h = drawPage(p, ctx, tr, 1, x0, y0, bw, bh, gap, pad, head, iconOnly, mx, my, !moving && page == 1);
			ctx.disableScissor();
			if (h != null) hovered = h;
		}
		if (lineY < cy1) {
			ctx.enableScissor(x0 + 1, lineY, x1 - 1, cy1);
			Btn h = drawPage(p, ctx, tr, 0, x0, y0, bw, bh, gap, pad, head, iconOnly, mx, my, !moving && page == 0);
			ctx.disableScissor();
			if (h != null) hovered = h;
		}
		if (moving) {
			ctx.fill(x0 + 2, lineY, x1 - 2, lineY + 1, Ui.GOLD);
			if (animTo == 1) ctx.fillGradient(x0 + 2, lineY + 1, x1 - 2, Math.min(cy1, lineY + 5), 0x90000000, 0x00000000);
			else ctx.fillGradient(x0 + 2, Math.max(cy0, lineY - 4), x1 - 2, lineY, 0x00000000, 0x90000000);
		}
		for (Btn b : p.buttons) b.widget().visible = !moving && b.page() == page;

		int fy = cy1 + 4, fw = panelW - 2 * pad;
		ctx.fill(x0 + pad, fy - 3, x1 - pad, fy - 2, 0xFF2E2E48);
		p.toggle.visible = true;
		p.toggle.active = !moving;
		p.toggle.setPosition(x0 + pad, fy);
		p.toggle.setWidth(fw);
		boolean th = !moving && Ui.inside(mx, my, x0 + pad, fy, fw, bh);
		Ui.button(ctx, tr, x0 + pad, fy, fw, bh, page == 1 ? "< Back" : "Modules >", page == 1 ? Ui.Kind.NORMAL : Ui.Kind.ACTIVE, th);

		boolean left = GLFW.glfwGetMouseButton(client.getWindow().getHandle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
		if (left && !p.leftWas) {
			if (hovered != null && System.currentTimeMillis() - lastClick > 250) {
				System.out.println("[HuskUI] quick command /" + hovered.entry().command.trim().replaceFirst("^/", "")
						+ ": its click area did not get the click (" + missed(client, s, hovered, mx, my) + "), the panel takes it");
				press(hovered.entry(), "panel");
			} else if (th) {
				flip();
			}
		}
		p.leftWas = left;

		if (hovered != null) {
			List<Text> t = new ArrayList<>();
			t.add(Text.literal(hovered.entry().label).formatted(Formatting.GOLD));
			String cmd = hovered.entry().command.trim();
			if (cmd.startsWith("/")) cmd = cmd.substring(1);
			t.add(Text.literal("/" + HallRotation.preview(cmd)).formatted(Formatting.GRAY));
			p.tip = t;
		}
	}
}
