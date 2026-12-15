package dev.delenomes.huskui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.net.URI;
import java.util.concurrent.CompletableFuture;

final class UpdateChecker {
	private static boolean checked;

	private UpdateChecker() {}

	static void onJoin(MinecraftClient client) {
		if (checked || !Tracking.updateNotice()) return;
		checked = true;
		CompletableFuture.runAsync(() -> {
			try {
				String body = Uploader.fetch("/latest.json");
				if (body == null) return;
				JsonObject o = JsonParser.parseString(body).getAsJsonObject();
				String latest = o.has("version") ? o.get("version").getAsString().trim() : "";
				String mine = FabricLoader.getInstance().getModContainer("huskui")
						.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");
				if (latest.isEmpty() || mine.isEmpty() || compare(latest, mine) <= 0) return;
				String url = o.has("url") ? o.get("url").getAsString().trim() : "";
				String changelog = o.has("changelog") ? o.get("changelog").getAsString().trim() : "";
				client.execute(() -> show(client, mine, latest, url, changelog));
			} catch (Throwable t) {
				System.err.println("[HuskUI] update check failed: " + t);
			}
		});
	}

	static final String DEFAULT_URL = "https://www.curseforge.com/minecraft/mc-mods/huskui";

	private static void show(MinecraftClient client, String mine, String latest, String url, String changelog) {
		if (client.player == null) return;
		if (!(url.startsWith("https://") || url.startsWith("http://"))) url = DEFAULT_URL;
		client.player.sendMessage(Text.literal("[HuskUI]").formatted(Formatting.GOLD)
				.append(Text.literal(" \u00BB ").formatted(Formatting.DARK_GRAY))
				.append(Text.literal("Version " + latest + " is now available.").formatted(Formatting.WHITE)), false);
		Style link = Style.EMPTY.withColor(0x55FF55)
				.withClickEvent(new ClickEvent.OpenUrl(URI.create(url)))
				.withHoverEvent(new HoverEvent.ShowText(Text.literal(changelog.isEmpty() ? url : changelog)));
		client.player.sendMessage(Text.literal("[Download]").setStyle(link), false);
	}

	static int compare(String a, String b) {
		String[] x = a.split("-")[0].split("\\."), y = b.split("-")[0].split("\\.");
		for (int i = 0; i < Math.max(x.length, y.length); i++) {
			int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
			if (p != q) return Integer.compare(p, q);
		}
		return 0;
	}

	private static int num(String s) {
		try { return Integer.parseInt(s.replaceAll("\\D", "")); } catch (NumberFormatException e) { return 0; }
	}
}
