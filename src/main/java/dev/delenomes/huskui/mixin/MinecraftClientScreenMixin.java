package dev.delenomes.huskui.mixin;

import dev.delenomes.huskui.RaidMenu;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftClient.class)
public abstract class MinecraftClientScreenMixin {
	@Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, require = 0)
	private void huskui$keepPlanner(Screen screen, CallbackInfo ci) {
		if (RaidMenu.swallowScreen(screen)) ci.cancel();
	}
}
