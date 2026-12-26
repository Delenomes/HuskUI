package dev.delenomes.huskui.mixin;

import dev.delenomes.huskui.LootDump;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HandledScreen.class)
public abstract class HandledScreenMixin {
	@Inject(method = "render", at = @At("TAIL"), require = 0)
	private void huskui$lootDump(DrawContext context, int mouseX, int mouseY, float deltaTicks, CallbackInfo ci) {
		LootDump.render((HandledScreen<?>) (Object) this, context);
	}
}
