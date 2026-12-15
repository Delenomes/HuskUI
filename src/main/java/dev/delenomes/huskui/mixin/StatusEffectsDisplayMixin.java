package dev.delenomes.huskui.mixin;

import dev.delenomes.huskui.EffectTiles;
import net.minecraft.client.gui.screen.ingame.StatusEffectsDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(StatusEffectsDisplay.class)
public abstract class StatusEffectsDisplayMixin {
	@Inject(method = "drawStatusEffects", at = @At("HEAD"), cancellable = true, require = 0)
	private void huskui$hideList(CallbackInfo ci) {
		if (EffectTiles.replaces()) ci.cancel();
	}

	@Inject(method = "drawStatusEffectTooltip", at = @At("HEAD"), cancellable = true, require = 0)
	private void huskui$hideTooltip(CallbackInfo ci) {
		if (EffectTiles.replaces()) ci.cancel();
	}
}
