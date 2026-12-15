package dev.delenomes.huskui;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class HallRotation {
	private static final Pattern COMMAND = Pattern.compile("hall\\s+lobby\\s+(\\S+)\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern CLOSED = Pattern.compile("#(\\d+) is not open right now");
	private static final long ANSWER_MS = 5000;
	private static final long RETRY_DELAY_MS = 3000;

	private static final java.util.Map<String, Integer> shift = new java.util.HashMap<>();
	private static String pendingType;
	private static int pendingNumber;
	private static long pendingAt;
	private static boolean retried;
	private static String retryCommand;
	private static long retryAt;

	private HallRotation() {}

	static String preview(String command) {
		Matcher m = COMMAND.matcher(command.trim());
		if (!m.matches()) return command;
		int n = Integer.parseInt(m.group(2));
		if (n < 1 || n > 6) return command;
		String kind = m.group(1).toLowerCase(Locale.ROOT);
		return "hall lobby " + kind + " " + ((n - 1) % 3 + 1 + shift.getOrDefault(kind, 0));
	}

	static String adjust(String command) {
		String c = preview(command);
		Matcher m = COMMAND.matcher(c);
		if (!m.matches()) return command;
		int n = Integer.parseInt(m.group(2));
		if (n < 1 || n > 6) return command;
		pendingType = m.group(1);
		pendingNumber = n;
		pendingAt = System.currentTimeMillis();
		retried = false;
		retryCommand = null;
		return c;
	}

	static void register() {
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (retryCommand == null || System.currentTimeMillis() < retryAt) return;
			String c = retryCommand;
			retryCommand = null;
			if (mc.player == null || mc.player.networkHandler == null) { pendingType = null; return; }
			pendingAt = System.currentTimeMillis();
			mc.player.networkHandler.sendChatCommand(c);
		});
		ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> {
			if (overlay || pendingType == null || System.currentTimeMillis() - pendingAt > ANSWER_MS) return true;
			String s = message.getString();
			if (retryCommand != null || !s.startsWith("Hall")) return true;
			Matcher m = CLOSED.matcher(s);
			if (!m.find() || Integer.parseInt(m.group(1)) != pendingNumber) {
				if (s.contains("#" + pendingNumber)) {
					shift.put(pendingType, pendingNumber > 3 ? 3 : 0);
					pendingType = null;
				}
				return true;
			}
			if (retried) {
				pendingType = null;
				return true;
			}
			int other = pendingNumber > 3 ? pendingNumber - 3 : pendingNumber + 3;
			shift.put(pendingType, other > 3 ? 3 : 0);
			retried = true;
			pendingNumber = other;
			retryCommand = "hall lobby " + pendingType + " " + other;
			retryAt = System.currentTimeMillis() + RETRY_DELAY_MS;
			MinecraftClient mc = MinecraftClient.getInstance();
			if (mc.player != null) mc.player.sendMessage(Text.literal("[HuskUI]").formatted(Formatting.GOLD)
					.append(Text.literal(" \u00BB ").formatted(Formatting.DARK_GRAY))
					.append(Text.literal("Readjusting to the correct hall...").formatted(Formatting.WHITE)), false);
			System.out.println("[HuskUI] hall #" + (other > 3 ? other - 3 : other + 3) + " is closed, trying #" + other + " in 3 s");
			return false;
		});
	}
}
