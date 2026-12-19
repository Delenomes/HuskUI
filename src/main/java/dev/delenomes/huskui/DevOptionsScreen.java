package dev.delenomes.huskui;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.screen.ScreenTexts;
import net.minecraft.text.Text;

public class DevOptionsScreen extends Screen {
	private final Screen parent;
	private String savedMsg;

	public DevOptionsScreen(Screen parent) {
		super(Text.literal("Developer options"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		int w = 220, x = width / 2 - w / 2, y = height / 2 - 70;

		addDrawableChild(ButtonWidget.builder(Text.literal("Debug log: " + (Tracking.debug() ? "ON" : "OFF")), b -> {
			Tracking.setDebug(!Tracking.debug());
			clearAndInit();
		}).dimensions(x, y, w, 20).build());

		addDrawableChild(ButtonWidget.builder(Text.literal("Save container capture"), b -> {
			java.nio.file.Path f = DebugCapture.save(client);
			savedMsg = f == null ? "Could not save the capture (see the game log)" : "Saved: config/huskui/debug/" + f.getFileName();
		}).dimensions(x, y + 24, w / 2 - 2, 20).build());

		addDrawableChild(ButtonWidget.builder(Text.literal("Save dialog capture (" + DialogCapture.count() + ")"), b -> {
			java.nio.file.Path f = DialogCapture.save();
			savedMsg = f == null ? "Could not save the capture (see the game log)" : "Saved: config/huskui/debug/" + f.getFileName();
		}).dimensions(x + w / 2 + 2, y + 24, w / 2 - 2, 20).build());

		ButtonWidget start = ButtonWidget.builder(Text.literal(Recorder.isRecording() ? "Recording..." : "Start recording"), b -> {
			savedMsg = Recorder.start() ? "Recording everything the server sends until you save it." : "Could not start recording (see the game log)";
			clearAndInit();
		}).dimensions(x, y + 58, w / 2 - 2, 20).build();
		start.active = !Recorder.isRecording();
		addDrawableChild(start);

		ButtonWidget save = ButtonWidget.builder(Text.literal("Save recording"), b -> {
			java.nio.file.Path f = Recorder.saveAndStop();
			savedMsg = f == null ? "Could not save the recording (see the game log)" : "Saved: config/huskui/debug/" + f.getFileName();
			clearAndInit();
		}).dimensions(x + w / 2 + 2, y + 58, w / 2 - 2, 20).build();
		save.active = Recorder.isRecording();
		addDrawableChild(save);

		addDrawableChild(ButtonWidget.builder(Text.literal("Record entity movement: " + (Tracking.recordMovement() ? "ON" : "OFF")), b -> {
			Tracking.setRecordMovement(!Tracking.recordMovement());
			clearAndInit();
		}).dimensions(x, y + 82, w, 20).build());

		addDrawableChild(ButtonWidget.builder(Text.literal("Only in Husk dimensions: " + (Tracking.huskOnly() ? "ON" : "OFF")), b -> {
			Tracking.setHuskOnly(!Tracking.huskOnly());
			clearAndInit();
		}).dimensions(x, y + 106, w, 20).build());

		addDrawableChild(ButtonWidget.builder(ScreenTexts.DONE, b -> close()).dimensions(x, y + 140, w, 20).build());
	}

	@Override
	public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
		super.render(ctx, mouseX, mouseY, delta);
		String title = "Developer options";
		ctx.drawTextWithShadow(textRenderer, title, width / 2 - textRenderer.getWidth(title) / 2, height / 2 - 92, 0xFFFFD257);
		java.util.List<String> lines = new java.util.ArrayList<>();
		if (Recorder.isRecording()) {
			long s = Recorder.elapsedMs() / 1000;
			lines.add(String.format("Recording %d:%02d  -  %d packets", s / 60, s % 60, Recorder.eventCount()));
			lines.add(HuskUIClient.markKey.isUnbound() ? "Bind \"Add a marker to the dev recording\" in Controls to mark moments"
					: "Press " + HuskUIClient.markKey.getBoundKeyLocalizedText().getString() + " to mark a moment in the recording");
		}
		if (savedMsg != null) {
			lines.add(savedMsg);
		}
		int y = height / 2 + 96;
		for (String line : lines) {
			ctx.drawTextWithShadow(textRenderer, line, width / 2 - textRenderer.getWidth(line) / 2, y, 0xFF9A9AAE);
			y += 10;
		}
	}

	@Override
	public void close() {
		if (client != null) client.setScreen(parent);
	}
}
