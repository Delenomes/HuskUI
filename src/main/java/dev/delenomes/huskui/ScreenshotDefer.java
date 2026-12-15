package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.text.Text;

import java.io.File;
import java.util.function.Consumer;

public final class ScreenshotDefer {
	private static File dir;
	private static Consumer<Text> receiver;
	private static boolean passing;
	private static boolean pending;
	private static long since;

	private ScreenshotDefer() {}

	static boolean hideMinimap() { return pending; }

	public static boolean intercept(File gameDir, Consumer<Text> messageReceiver) {
		if (passing || pending || !Minimap.visibleNow()) return false;
		dir = gameDir;
		receiver = messageReceiver;
		pending = true;
		since = System.currentTimeMillis();
		return true;
	}

	static void tick() {
		if (pending && System.currentTimeMillis() - since > 200) afterFrame();
	}

	public static void afterFrame() {
		if (!pending) return;
		pending = false;
		MinecraftClient c = MinecraftClient.getInstance();
		passing = true;
		try {
			ScreenshotRecorder.saveScreenshot(dir, c.getFramebuffer(), receiver);
		} catch (Throwable t) {
			System.err.println("[HuskUI] screenshot failed: " + t);
		} finally {
			passing = false;
			dir = null;
			receiver = null;
		}
	}
}
