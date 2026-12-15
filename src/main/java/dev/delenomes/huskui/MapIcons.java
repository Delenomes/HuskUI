package dev.delenomes.huskui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.resource.Resource;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Identifier;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

final class MapIcons {
	record Icon(Identifier tex, float u, float v, int w, int h, int texW, int texH) {}

	private static final Map<String, Optional<Icon>> cache = new HashMap<>();

	private MapIcons() {}

	static boolean draw(DrawContext ctx, String font, String glyph, int x, int y, int size) {
		if (font == null || glyph == null || glyph.isEmpty()) return false;
		Icon ic = cache.computeIfAbsent(font + "|" + glyph, k -> {
			try { return Optional.ofNullable(resolve(font, glyph.codePointAt(0), 0)); }
			catch (Throwable t) { System.err.println("[HuskUI] raid map icon " + font + " unavailable: " + t); return Optional.empty(); }
		}).orElse(null);
		if (ic == null) return false;
		float sc = Math.min(size / (float) ic.w(), size / (float) ic.h());
		int dw = Math.max(1, Math.round(ic.w() * sc)), dh = Math.max(1, Math.round(ic.h() * sc));
		ctx.drawTexture(RenderPipelines.GUI_TEXTURED, ic.tex(), x + (size - dw) / 2, y + (size - dh) / 2, ic.u(), ic.v(), dw, dh,
				ic.w(), ic.h(), ic.texW(), ic.texH());
		return true;
	}

	private static Icon resolve(String font, int cp, int depth) throws Exception {
		if (depth > 4) return null;
		Identifier fid = Identifier.tryParse(font);
		if (fid == null) return null;
		ResourceManager rm = MinecraftClient.getInstance().getResourceManager();
		Optional<Resource> def = rm.getResource(Identifier.of(fid.getNamespace(), "font/" + fid.getPath() + ".json"));
		if (def.isEmpty()) return null;
		JsonObject root;
		try (InputStream in = def.get().getInputStream()) {
			root = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
		}
		if (!root.has("providers")) return null;
		for (JsonElement pe : root.getAsJsonArray("providers")) {
			JsonObject p = pe.getAsJsonObject();
			String type = p.has("type") ? p.get("type").getAsString() : "";
			if (type.endsWith("reference") && p.has("id")) {
				Icon r = resolve(p.get("id").getAsString(), cp, depth + 1);
				if (r != null) return r;
				continue;
			}
			if (!type.endsWith("bitmap") || !p.has("chars") || !p.has("file")) continue;
			JsonArray chars = p.getAsJsonArray("chars");
			int rows = chars.size(), cols = 0, row = -1, col = -1;
			for (int r = 0; r < rows; r++) {
				int[] cps = chars.get(r).getAsString().codePoints().toArray();
				cols = Math.max(cols, cps.length);
				for (int c = 0; c < cps.length; c++) if (cps[c] == cp) { row = r; col = c; }
			}
			if (row < 0 || cols == 0) continue;
			Identifier file = Identifier.tryParse(p.get("file").getAsString());
			if (file == null) return null;
			Identifier tex = Identifier.of(file.getNamespace(), "textures/" + file.getPath());
			Optional<Resource> img = rm.getResource(tex);
			if (img.isEmpty()) return null;
			int tw, th;
			try (InputStream in = img.get().getInputStream(); NativeImage ni = NativeImage.read(in)) { tw = ni.getWidth(); th = ni.getHeight(); }
			int cw = tw / cols, ch = th / rows;
			return new Icon(tex, col * cw, row * ch, cw, ch, tw, th);
		}
		return null;
	}
}
