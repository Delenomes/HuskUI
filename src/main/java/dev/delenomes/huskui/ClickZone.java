package dev.delenomes.huskui;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.ButtonWidget;

final class ClickZone extends ButtonWidget {
	ClickZone(int x, int y, int w, int h, PressAction onPress) {
		super(x, y, w, h, net.minecraft.text.Text.empty(), onPress, DEFAULT_NARRATION_SUPPLIER);
	}

	@Override
	public void drawIcon(DrawContext ctx, int mouseX, int mouseY, float delta) {}
}
