package dev.delenomes.huskui;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

public class ChecklistScreen extends Screen {
	private static final int ROW = 26, W = 320;
	private final Screen parent;
	private List<String> keys = new ArrayList<>();
	private int scroll;
	private final List<String> rowKeys = new ArrayList<>();
	private final List<TextFieldWidget> fields = new ArrayList<>();

	public ChecklistScreen(Screen parent) {
		super(Text.literal("Checklist"));
		this.parent = parent;
	}

	private int top() { return Math.max(8, height / 2 - (rows() * ROW + 70) / 2); }
	private int rows() { return Math.max(3, Math.min(9, (height - 110) / ROW)); }
	private int x0() { return width / 2 - W / 2; }
	private int listY() { return top() + 34; }

	private static boolean shift() {
		long w = net.minecraft.client.MinecraftClient.getInstance().getWindow().getHandle();
		return GLFW.glfwGetKey(w, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(w, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
	}

	@Override
	protected void init() {
		Checklist.prune();
		keys = Tracking.items();
		scroll = Math.max(0, Math.min(scroll, Math.max(0, keys.size() - rows())));
		rowKeys.clear();
		fields.clear();
		int x = x0(), y = listY();
		for (int r = 0; r < rows(); r++) {
			int idx = scroll + r;
			if (idx >= keys.size()) break;
			String key = keys.get(idx);
			int ry = y + r * ROW + 3;
			int bx = x + W - 128;
			addDrawableChild(new StyledButton(bx, ry, 20, 20, "-", Ui.Kind.NORMAL, b -> step(key, shift() ? -10 : -1)));
			TextFieldWidget f = new TextFieldWidget(textRenderer, bx + 22, ry, 50, 20, Text.literal("Amount"));
			f.setMaxLength(5);
			f.setTextPredicate(s -> s.matches("\\d*"));
			f.setSuggestion("any");
			int cur = Checklist.amount(key);
			f.setText(cur > 0 ? Integer.toString(cur) : "");
			f.setChangedListener(s -> {
				f.setSuggestion(s.isEmpty() ? "any" : null);
				int v = 0;
				try { v = s.isEmpty() ? 0 : Integer.parseInt(s); } catch (NumberFormatException ignored) {}
				Checklist.set(key, v);
			});
			addDrawableChild(f);
			fields.add(f);
			rowKeys.add(key);
			addDrawableChild(new StyledButton(bx + 74, ry, 20, 20, "+", Ui.Kind.NORMAL, b -> step(key, shift() ? 10 : 1)));
			addDrawableChild(new StyledButton(bx + 100, ry, 20, 20, "x", Ui.Kind.DANGER, b -> {
				if (Tracking.isTracked(key)) Tracking.toggle(key);
				Checklist.prune();
				clearAndInit();
			}));
		}
		addDrawableChild(new StyledButton(width / 2 - 60, y + rows() * ROW + 8, 120, 20, "Done", Ui.Kind.NORMAL, b -> close()));
	}

	private void step(String key, int d) {
		int v = Math.max(0, Checklist.amount(key) + d);
		Checklist.set(key, v);
		for (int i = 0; i < rowKeys.size(); i++) {
			if (rowKeys.get(i).equals(key)) fields.get(i).setText(Checklist.amount(key) > 0 ? Integer.toString(Checklist.amount(key)) : "");
		}
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
		int max = Math.max(0, keys.size() - rows());
		int ns = Math.max(0, Math.min(max, scroll - (int) Math.signum(verticalAmount)));
		if (ns != scroll) { scroll = ns; clearAndInit(); }
		return true;
	}

	@Override
	public void render(DrawContext ctx, int mx, int my, float delta) {
		TextRenderer tr = textRenderer;
		int x = x0(), y = listY();
		Ui.panel(ctx, x - 8, top(), x + W + 8, y + rows() * ROW + 34);
		ctx.drawTextWithShadow(tr, "Checklist", x, top() + 9, Ui.GOLD);
		String hint = Checklist.inRaidNow() ? "Raid in progress - finds are counted" : "Shift+click items in the catalogue to add them";
		ctx.drawTextWithShadow(tr, tr.trimToWidth(hint, W - 70), x + 70, top() + 9, Ui.DIM);
		ctx.fill(x, top() + 24, x + W, top() + 25, 0xFF2E2E48);

		if (keys.isEmpty()) {
			ctx.drawTextWithShadow(tr, "Nothing tracked yet.", x, y + 8, Ui.SOFT);
			ctx.drawTextWithShadow(tr, "Open your inventory and Shift+click an item in the catalogue.", x, y + 20, Ui.DIM);
		}
		for (int r = 0; r < rows(); r++) {
			int idx = scroll + r;
			if (idx >= keys.size()) break;
			String key = keys.get(idx);
			int ry = y + r * ROW;
			Ui.pill(ctx, x, ry + 1, W, ROW - 2, r % 2 == 0 ? 0xFF14141F : 0xFF101019, 0xFF25253A);
			Ui.slot(ctx, x + 4, ry + 4, 18);
			ctx.drawItem(ItemView.lootStack(key), x + 5, ry + 5);
			int nameW = W - 4 - 22 - 8 - 128 - 6;
			ctx.drawTextWithShadow(tr, tr.trimToWidth(key, nameW), x + 28, ry + 9, Ui.WHITE);
		}
		if (keys.size() > rows()) {
			String s = (scroll + 1) + "-" + Math.min(keys.size(), scroll + rows()) + " / " + keys.size();
			ctx.drawTextWithShadow(tr, s, x + W - tr.getWidth(s), top() + 9, Ui.SOFT);
		}
		super.render(ctx, mx, my, delta);
	}

	@Override
	public void close() {
		if (client != null) client.setScreen(parent);
	}
}
