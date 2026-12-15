package dev.delenomes.huskui;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.ResourceTexture;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.resource.Resource;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.*;

public final class TextureOverrides {
	private static final Logger LOG = LoggerFactory.getLogger("HuskUI");

	private record Rule(String name, String hash, Identifier source, String jarPath) {}

	private static final List<Rule> RULES = List.of(
			new Rule("main inventory", "90fc19685531f7fae20d7411ca71dcedec828fbcfbf505402029542cfd91731c",
					Identifier.of("huskui", "textures/gui/inventory_main.png"),
					"/assets/huskui/textures/gui/inventory_main.png"),
			new Rule("inventory edges", "96355f8de462e2b151520fbc3f644e287124c9918e0b7a8aba0a2abf52eaf2fd",
					Identifier.of("huskui", "textures/gui/inventory_edges.png"),
					"/assets/huskui/textures/gui/inventory_edges.png"));

	private static final Map<Identifier, Rule> targets = new HashMap<>();
	private static final Map<Identifier, AbstractTexture> installed = new HashMap<>();
	private static String lastSignature = null;
	private static boolean broken;
	private static volatile boolean scanning;
	private static int ticks;

	private TextureOverrides() {}

	static void register() {
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> lastSignature = null);
		ScreenEvents.AFTER_INIT.register((client, screen, sw, sh) -> {
			if (screen instanceof InventoryScreen) apply(client);
		});
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (client.world != null && ++ticks % 100 == 0) apply(client);
		});
	}

	private static final ThreadLocal<Boolean> BYPASS = ThreadLocal.withInitial(() -> false);
	private static final Map<String, byte[]> replacementBytes = new HashMap<>();
	private static int swapped;

	public static InputStream swapIfPng(InputStream in) {
		if (BYPASS.get() || broken || !Tracking.theme()) return in;
		try {
			BufferedInputStream b = in instanceof BufferedInputStream bi ? bi : new BufferedInputStream(in, 64);
			b.mark(32);
			byte[] head = b.readNBytes(24);
			b.reset();
			if (head.length < 24 || (head[0] & 0xFF) != 0x89 || head[1] != 'P') return b;
			int w = ByteBuffer.wrap(head, 16, 4).getInt(), h = ByteBuffer.wrap(head, 20, 4).getInt();
			if (w != 256 || h != 256) return b;
			return swap(b);
		} catch (java.io.IOException e) {
			return in;
		}
	}

	public static InputStream swap(InputStream in) {
		byte[] bytes;
		try {
			bytes = in.readAllBytes();
		} catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
		InputStream original = new java.io.ByteArrayInputStream(bytes);
		try {
			if (broken || !Tracking.theme()) return original;
			if (bytes.length < 24 || (bytes[0] & 0xFF) != 0x89 || bytes[1] != 'P') return original;
			int w = ByteBuffer.wrap(bytes, 16, 4).getInt(), h = ByteBuffer.wrap(bytes, 20, 4).getInt();
			if (w != 256 || h != 256) return original;
			String hash = fingerprint(new java.io.ByteArrayInputStream(bytes));
			if (hash == null) return original;
			for (Rule r : RULES) {
				if (!r.hash().equals(hash)) continue;
				byte[] mine = replacementBytes.get(r.jarPath());
				if (mine == null) {
					try (InputStream res = TextureOverrides.class.getResourceAsStream(r.jarPath())) {
						if (res == null) return original;
						mine = res.readAllBytes();
					}
					replacementBytes.put(r.jarPath(), mine);
				}
				if (++swapped <= 6) LOG.info("[HuskUI] inventory theme: swapped the server's {} while loading it", r.name());
				return new java.io.ByteArrayInputStream(mine);
			}
		} catch (Throwable t) {
			LOG.error("[HuskUI] inventory theme: image swap failed", t);
		}
		return original;
	}

	static void apply(MinecraftClient client) {
		if (broken || !Tracking.theme()) return;
		try {
			String sig = signature(client);
			if (!sig.equals(lastSignature) && !scanning) {
				lastSignature = sig;
				startScan(client, sig);
			}
			install(client);
		} catch (Throwable t) {
			broken = true;
			LOG.error("[HuskUI] inventory theme disabled after an error", t);
		}
	}

	private static String signature(MinecraftClient client) {
		return String.join("|", client.getResourcePackManager().getEnabledIds());
	}

	private static void startScan(MinecraftClient client, String sig) {
		scanning = true;
		targets.clear();
		installed.clear();
		ResourceManager resources = client.getResourceManager();
		Thread thread = new Thread(() -> {
			Map<Identifier, Rule> found = null;
			try {
				found = detect(resources);
			} catch (Throwable t) {
				LOG.warn("[HuskUI] inventory theme: texture scan failed: {}", t.toString());
			}
			Map<Identifier, Rule> result = found;
			client.execute(() -> {
				scanning = false;
				if (result == null || broken) return;
				if (!sig.equals(signature(client))) {
					lastSignature = null;
					return;
				}
				targets.clear();
				installed.clear();
				targets.putAll(result);
				try {
					install(client);
				} catch (Throwable t) {
					broken = true;
					LOG.error("[HuskUI] inventory theme disabled after an error", t);
				}
			});
		}, "HuskUI texture scan");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		thread.start();
	}

	private static void install(MinecraftClient client) {
		if (targets.isEmpty()) return;
		TextureManager tm = client.getTextureManager();
		for (Map.Entry<Identifier, Rule> e : targets.entrySet()) {
			Identifier id = e.getKey();
			if (id.getPath().startsWith("textures/font/")) continue;
			AbstractTexture current = tm.getTexture(id);
			AbstractTexture mine = installed.get(id);
			if (mine == null || current != mine) {
				ResourceTexture t = new ResourceTexture(e.getValue().source());
				tm.registerTexture(id, t);
				installed.put(id, t);
				LOG.info("[HuskUI] inventory theme: replaced {} ({})", id, e.getValue().name());
			}
		}
	}

	private static Map<Identifier, Rule> detect(ResourceManager resources) throws Exception {
		Map<Identifier, Rule> targets = new HashMap<>();
		Map<Identifier, Resource> found = resources.findResources("textures",
				id -> id.getPath().endsWith(".png"));
		int checked = 0;
		for (Map.Entry<Identifier, Resource> e : found.entrySet()) {
			String hash;
			BYPASS.set(true);
			try (InputStream raw = e.getValue().getInputStream(); BufferedInputStream in = new BufferedInputStream(raw)) {
				in.mark(32);
				byte[] head = in.readNBytes(24);
				in.reset();
				if (head.length < 24 || (head[0] & 0xFF) != 0x89 || head[1] != 'P') continue;
				int w = ByteBuffer.wrap(head, 16, 4).getInt(), h = ByteBuffer.wrap(head, 20, 4).getInt();
				if (w != 256 || h != 256) continue;
				checked++;
				hash = fingerprint(in);
			} catch (Throwable t) {
				continue;
			} finally {
				BYPASS.set(false);
			}
			if (hash == null) continue;
			Rule match = null;
			for (Rule r : RULES) if (r.hash().equals(hash)) match = r;
			String pack = "?";
			try { pack = e.getValue().getPackId(); } catch (Throwable ignored) {}
			if (match != null) {
				targets.put(e.getKey(), match);
				LOG.info("[HuskUI] inventory theme: found the server's {} at {} (pack {})", match.name(), e.getKey(), pack);
			} else if (e.getKey().getPath().contains("inventory") || e.getKey().getPath().contains("container")) {
				LOG.info("[HuskUI][debug] inventory theme: unmatched 256x256 candidate {} (pack {}) fingerprint {}",
						e.getKey(), pack, hash);
			}
		}
		LOG.info("[HuskUI] inventory theme: scanned {} texture(s) of 256x256, matched {} of {} known file(s)",
				checked, targets.size(), RULES.size());
		return targets;
	}

	private static String fingerprint(InputStream in) throws Exception {
		BufferedImage img = ImageIO.read(in);
		if (img == null) return null;
		int w = img.getWidth(), h = img.getHeight();
		if (w > 1024 || h > 1024) return null;
		MessageDigest md = MessageDigest.getInstance("SHA-256");
		ByteBuffer buf = ByteBuffer.allocate(8);
		buf.putInt(w).putInt(h);
		md.update(buf.array(), 0, 8);
		int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
		ByteBuffer all = ByteBuffer.allocate(4 * w * h);
		all.asIntBuffer().put(argb);
		md.update(all.array());
		StringBuilder sb = new StringBuilder();
		for (byte b : md.digest()) sb.append(String.format("%02x", b));
		return sb.toString();
	}
}
