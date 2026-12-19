package dev.delenomes.huskui.mixin;

import dev.delenomes.huskui.FlashbackLink;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.moulberry.flashback.Flashback", remap = false)
public abstract class FlashbackMixin {
	@Inject(method = "finishRecordingReplay()V", at = @At("HEAD"), cancellable = true, require = 0)
	private static void huskui$finish(CallbackInfo ci) {
		if (FlashbackLink.interceptFinish()) ci.cancel();
	}
}
