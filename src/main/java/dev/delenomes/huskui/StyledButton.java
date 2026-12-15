package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.widget.ButtonWidget;

final class StyledButton extends ButtonWidget {
	private final Ui.Kind kind;

	StyledButton(int x, int y, int w, int h, String label, Ui.Kind kind, PressAction onPress) {
		super(x, y, w, h, net.minecraft.text.Text.of(label), onPress, DEFAULT_NARRATION_SUPPLIER);
		this.kind = kind;
		setAlpha(0f);
	}

	@Override
	public void drawIcon(DrawContext ctx, int mouseX, int mouseY, float delta) {
		Ui.button(ctx, MinecraftClient.getInstance().textRenderer, getX(), getY(), getWidth(), getHeight(),
				getMessage().getString(), active ? kind : Ui.Kind.OFF, isHovered());
	}
}
