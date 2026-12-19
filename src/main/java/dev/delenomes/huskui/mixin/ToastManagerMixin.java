package dev.delenomes.huskui.mixin;

import dev.delenomes.huskui.ToastFilter;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.toast.Toast;
import net.minecraft.client.toast.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ToastManager.class)
public abstract class ToastManagerMixin {
	@Inject(method = "add", at = @At("HEAD"), cancellable = true)
	private void huskui$add(Toast toast, CallbackInfo ci) {
		if (ToastFilter.hidden()) ci.cancel();
	}

	@Inject(method = "draw", at = @At("HEAD"), cancellable = true)
	private void huskui$draw(DrawContext context, CallbackInfo ci) {
		if (ToastFilter.hidden()) ci.cancel();
	}
}
