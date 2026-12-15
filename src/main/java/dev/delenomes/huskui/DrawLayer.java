package dev.delenomes.huskui;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.narration.NarrationMessageBuilder;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.text.Text;

final class DrawLayer extends ClickableWidget {
	interface Painter { void paint(DrawContext ctx, int mouseX, int mouseY); }

	private final Painter painter;

	DrawLayer(Painter painter) {
		super(0, 0, 0, 0, Text.empty());
		this.painter = painter;
		this.active = false;
	}

	@Override
	protected void renderWidget(DrawContext ctx, int mouseX, int mouseY, float delta) {
		painter.paint(ctx, mouseX, mouseY);
	}

	@Override
	protected void appendClickableNarrations(NarrationMessageBuilder builder) {}

	@Override
	public boolean isMouseOver(double mouseX, double mouseY) { return false; }
}
