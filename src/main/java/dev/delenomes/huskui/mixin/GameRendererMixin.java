package dev.delenomes.huskui.mixin;

import dev.delenomes.huskui.ScreenshotDefer;
import net.minecraft.client.render.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
	@Inject(method = "render", at = @At("TAIL"), require = 0)
	private void huskui$afterFrame(CallbackInfo ci) {
		ScreenshotDefer.afterFrame();
	}
}
