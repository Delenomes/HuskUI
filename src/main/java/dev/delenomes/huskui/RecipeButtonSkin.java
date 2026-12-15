package dev.delenomes.huskui;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;

final class RecipeButtonSkin {
	private static final ItemStack ICON = new ItemStack(Items.KNOWLEDGE_BOOK);

	private RecipeButtonSkin() {}

	static void register() {
		ScreenEvents.AFTER_INIT.register((client, screen, sw, sh) -> {
			if (!(screen instanceof InventoryScreen) || !Tracking.theme() || !HuskGate.display()) return;
			Screens.getButtons(screen).add(new DrawLayer((ctx, mx, my) -> {
				ClickableWidget b = find(screen);
				if (b == null || !b.visible) return;
				int x = b.getX(), y = b.getY(), w = b.getWidth(), h = b.getHeight();
				boolean hover = Ui.inside(mx, my, x, y, w, h);
				Ui.pill(ctx, x, y, w, h, hover ? 0xFF1B1B2B : 0xFF0D0D16, hover ? Ui.GOLD : 0xFF52527A);
				ctx.drawItem(ICON, x + (w - 16) / 2, y + (h - 16) / 2);
			}));
		});
	}

	private static ClickableWidget find(Screen s) {
		for (ClickableWidget w : Screens.getButtons(s)) {
			if (w.getWidth() == 20 && w.getHeight() == 18 && w.getY() == s.height / 2 - 22) return w;
		}
		return null;
	}
}
