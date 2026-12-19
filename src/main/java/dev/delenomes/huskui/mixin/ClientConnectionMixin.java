package dev.delenomes.huskui.mixin;

import dev.delenomes.huskui.CommandWatch;
import dev.delenomes.huskui.DoorTracker;
import dev.delenomes.huskui.RaidMenu;
import dev.delenomes.huskui.RaidTrace;
import dev.delenomes.huskui.Recorder;
import dev.delenomes.huskui.UpgradeMenu;
import net.minecraft.network.ClientConnection;
import net.minecraft.network.listener.PacketListener;
import net.minecraft.network.packet.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientConnection.class)
public abstract class ClientConnectionMixin {
	@Inject(method = "handlePacket", at = @At("HEAD"), require = 0)
	private static void huskui$incoming(Packet<?> packet, PacketListener listener, CallbackInfo ci) {
		Recorder.incoming(packet);
		RaidMenu.incoming(packet);
		CommandWatch.incoming(packet);
		DoorTracker.incoming(packet);
		RaidTrace.incoming(packet);
		UpgradeMenu.incoming(packet);
	}

	@Inject(method = "send(Lnet/minecraft/network/packet/Packet;)V", at = @At("HEAD"), cancellable = true, require = 0)
	private void huskui$outgoing(Packet<?> packet, CallbackInfo ci) {
		if (UpgradeMenu.outgoing(packet)) {
			ci.cancel();
			return;
		}
		Recorder.outgoing(packet);
		CommandWatch.outgoing(packet);
	}
}
