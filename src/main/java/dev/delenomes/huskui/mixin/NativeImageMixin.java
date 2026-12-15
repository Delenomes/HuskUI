package dev.delenomes.huskui.mixin;

import dev.delenomes.huskui.TextureOverrides;
import net.minecraft.client.texture.NativeImage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.io.InputStream;

@Mixin(NativeImage.class)
public abstract class NativeImageMixin {
	@ModifyVariable(method = "read", at = @At("HEAD"), argsOnly = true, require = 0)
	private static InputStream huskui$swap(InputStream in) {
		return TextureOverrides.swap(in);
	}
}
