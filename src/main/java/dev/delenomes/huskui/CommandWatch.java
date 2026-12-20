package dev.delenomes.huskui;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.command.argument.SignedArgumentList;
import net.minecraft.network.packet.BundlePacket;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.CommandExecutionC2SPacket;
import net.minecraft.network.packet.s2c.play.GameMessageS2CPacket;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.Set;

public final class CommandWatch {
	private static final long ANSWER_MS = 3000;
	private static final int CLOSED_TICKS = 2;
	private static final Set<String> ANSWERS = Set.of("system_chat", "show_dialog", "clear_dialog", "open_screen",
			"start_configuration", "respawn", "login", "set_title_text", "set_subtitle_text", "set_action_bar_text",
			"player_position");

	private static final class Pending {
		final String base, command, via;
		final long sentAt;
		final boolean again;
		volatile long answeredAt;
		volatile String answer;

		Pending(String base, String command, String via, long sentAt, boolean again) {
			this.base = base; this.command = command; this.via = via; this.sentAt = sentAt; this.again = again;
		}
	}

	private record Queued(String base, String command, String via) {}

	private static volatile Pending pending;
	private static Queued queued;
	private static int queuedTicks;
	private static boolean sending, commandOut;
	private static volatile long otherCommandAt;
	private static String status;
	private static long statusUntil;

	private CommandWatch() {}

	static void register() {
		ClientTickEvents.END_CLIENT_TICK.register(CommandWatch::tick);
	}

	static String status() {
		return System.currentTimeMillis() < statusUntil ? status : null;
	}

	static boolean waitingFor(String base) {
		Queued q = queued;
		if (q != null && q.base.equals(base)) return true;
		Pending p = pending;
		return p != null && p.answeredAt == 0 && p.base.equals(base);
	}

	static void later(String base, String command, String via) {
		if (command.isEmpty()) return;
		queued = new Queued(base, command, via);
		queuedTicks = 0;
	}

	static void send(MinecraftClient mc, String base, String command, String via, boolean again) {
		if (mc.player == null || mc.player.networkHandler == null || command.isEmpty()) return;
		Pending old = pending;
		if (old != null && old.answeredAt == 0) log(old, "sent, replaced by another click before the server answered");
		pending = null;
		ClientPlayNetworkHandler nh = mc.player.networkHandler;
		long now = System.currentTimeMillis();
		String how = via;
		sending = true;
		commandOut = false;
		try {
			nh.sendChatCommand(command);
			if (!commandOut) {
				if (!unsigned(nh, command)) {
					System.out.println("[HuskUI] quick command /" + command + " (" + via + "): the game let nothing out and the"
							+ " command has signed arguments, so it is not sent directly | " + state(mc));
					return;
				}
				nh.sendPacket(new CommandExecutionC2SPacket(command));
				how = via + ", the game let nothing out (another mod held it back?): sent directly";
			}
		} finally {
			sending = false;
		}
		pending = new Pending(base, command, how, now, again);
	}

	@SuppressWarnings({"rawtypes", "unchecked"})
	private static boolean unsigned(ClientPlayNetworkHandler nh, String command) {
		try {
			com.mojang.brigadier.CommandDispatcher d = nh.getCommandDispatcher();
			return !SignedArgumentList.isNotEmpty(d.parse(command, nh.getCommandSource()));
		} catch (Throwable t) {
			return false;
		}
	}

	public static void outgoing(Packet<?> packet) {
		String type = type(packet);
		if (!"chat_command".equals(type) && !"chat_command_signed".equals(type)) return;
		if (sending) commandOut = true;
		else otherCommandAt = System.currentTimeMillis();
	}

	public static void incoming(Packet<?> packet) {
		Pending p = pending;
		if (p == null || p.answeredAt != 0 || packet == null) return;
		try {
			if (packet instanceof BundlePacket<?> b) {
				for (Packet<?> q : b.getPackets()) incoming(q);
				return;
			}
			String type = type(packet);
			if (type == null || !ANSWERS.contains(type)) return;
			if (packet instanceof GameMessageS2CPacket m && m.content() != null
					&& m.content().getString().startsWith("[Lv ")) return;
			p.answer = type;
			p.answeredAt = System.currentTimeMillis();
		} catch (Throwable ignored) {
		}
	}

	private static String type(Packet<?> packet) {
		try {
			return packet.getPacketType().id().getPath();
		} catch (Throwable t) {
			return null;
		}
	}

	private static void tick(MinecraftClient mc) {
		Queued q = queued;
		if (q != null) {
			if (mc.player == null || mc.player.networkHandler == null) {
				queued = null;
			} else if (mc.currentScreen instanceof HandledScreen<?> hs) {
				hs.close();
				queuedTicks = 0;
			} else if (++queuedTicks >= CLOSED_TICKS) {
				queued = null;
				send(mc, q.base(), q.command(), q.via(), false);
			}
		}
		Pending p = pending;
		if (p == null) return;
		if (p.answeredAt != 0) {
			pending = null;
			log(p, "server answered after " + (p.answeredAt - p.sentAt) + " ms (" + p.answer + ")");
			if (p.again) statusUntil = 0;
			return;
		}
		if (System.currentTimeMillis() - p.sentAt < ANSWER_MS) return;
		pending = null;
		if (mc.player == null || mc.player.networkHandler == null) {
			log(p, "sent, then left the server before an answer came");
			return;
		}
		if (otherCommandAt >= p.sentAt) {
			log(p, "sent, no answer within 3 s; another command went out meanwhile, so it is not sent again | " + state(mc));
			return;
		}
		if (p.again) {
			log(p, "still no answer within 3 s | " + state(mc));
			notice(mc, "The server did not answer /" + p.command + " this time either.");
			showStatus("The server did not answer", 4000);
			return;
		}
		log(p, "sent, no answer within 3 s: sending it again | " + state(mc));
		notice(mc, "No answer from the server, sending /" + p.command + " again...");
		showStatus("No answer, sent again", ANSWER_MS + 500);
		send(mc, p.base, p.command, "sent again", true);
	}

	private static void showStatus(String s, long ms) {
		status = s;
		statusUntil = System.currentTimeMillis() + ms;
	}

	private static void log(Pending p, String what) {
		System.out.println("[HuskUI] quick command /" + p.command + " (" + p.via + "): " + what);
	}

	private static void notice(MinecraftClient mc, String message) {
		if (mc.player == null) return;
		mc.player.sendMessage(Text.literal("[HuskUI]").formatted(Formatting.GOLD)
				.append(Text.literal(" \u00BB ").formatted(Formatting.DARK_GRAY))
				.append(Text.literal(message).formatted(Formatting.WHITE)), false);
	}

	static String state(MinecraftClient mc) {
		StringBuilder b = new StringBuilder();
		b.append("screen ").append(mc.currentScreen == null ? "none" : mc.currentScreen.getClass().getSimpleName());
		if (mc.getOverlay() != null) b.append(", overlay ").append(mc.getOverlay().getClass().getSimpleName());
		if (mc.player != null) {
			ScreenHandler h = mc.player.currentScreenHandler;
			if (h == null) b.append(", no container");
			else if (h == mc.player.playerScreenHandler) b.append(", container #").append(h.syncId).append(" (own inventory)");
			else b.append(", container #").append(h.syncId).append(" (").append(h.getClass().getSimpleName()).append(", still open)");
		}
		if (mc.getNetworkHandler() == null) b.append(", no connection");
		else if (mc.player != null && mc.player.networkHandler != mc.getNetworkHandler()) b.append(", player on an old connection");
		return b.toString();
	}
}
