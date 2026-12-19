package dev.delenomes.huskui.mixin;

import dev.delenomes.huskui.UpgradeMenu;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(DrawContext.class)
public abstract class DrawContextMixin {
	@ModifyVariable(method = "drawHoverEvent", at = @At("HEAD"), argsOnly = true, require = 0)
	private Style huskui$upgradeHint(Style style) {
		return UpgradeMenu.hover(style);
	}
}
