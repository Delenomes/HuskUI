package dev.delenomes.huskui.mixin;

import dev.delenomes.huskui.TextureOverrides;
import net.minecraft.resource.Resource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.InputStream;

@Mixin(Resource.class)
public abstract class ResourceMixin {
	@Inject(method = "getInputStream", at = @At("RETURN"), cancellable = true, require = 0)
	private void huskui$swap(CallbackInfoReturnable<InputStream> cir) {
		InputStream in = cir.getReturnValue();
		if (in != null) cir.setReturnValue(TextureOverrides.swapIfPng(in));
	}
}
