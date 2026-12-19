package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2fStack;

import java.util.HashMap;
import java.util.Map;

final class StarIcon {
	static final double PLANNER = 7, MINIMAP = 5;
	static final int EDGE = 0, OUTLINE = 1, FILL = 2;
	private static final double[] GROW = { 2.2, 1.1, 0 };
	private static final double SHORT = 0.62, INNER = 0.25;
	private static final Map<Integer, Identifier> atlases = new HashMap<>();

	private StarIcon() {}

	static void draw(DrawContext ctx, double gx, double gy, double size, int layer, int argb) {
		int gs = Math.max(1, (int) Math.round(MinecraftClient.getInstance().getWindow().getScaleFactor()));
		Identifier id = atlas(gs, size);
		if (id == null) return;
		int c = cell(gs, size);
		Matrix3x2fStack m = ctx.getMatrices();
		m.pushMatrix();
		m.translate((float) (Math.round(gx * gs) / (double) gs), (float) (Math.round(gy * gs) / (double) gs));
		m.scale(1f / gs, 1f / gs);
		ctx.drawTexture(RenderPipelines.GUI_TEXTURED, id, -c / 2, -c / 2, layer * (float) c, 0f, c, c, c, c, 3 * c, c, argb);
		m.popMatrix();
	}

	static void marker(DrawContext ctx, double gx, double gy, double size, int rgb, boolean edge) {
		if (edge) draw(ctx, gx, gy, size, EDGE, 0xFFFFFFFF);
		draw(ctx, gx, gy, size, OUTLINE, 0xFF000000);
		draw(ctx, gx, gy, size, FILL, 0xFF000000 | rgb);
	}

	private static int cell(int gs, double size) {
		return 2 * (int) Math.ceil((size + GROW[0]) * gs) + 4;
	}

	private static Identifier atlas(int gs, double size) {
		int key = gs * 1000 + (int) Math.round(size * 10);
		if (atlases.containsKey(key)) return atlases.get(key);
		Identifier id = null;
		try {
			int c = cell(gs, size);
			double[][] pts = new double[16][2];
			double big = size * gs;
			for (int k = 0; k < 16; k++) {
				double a = -Math.PI / 2 + k * Math.PI / 8;
				double r = k % 4 == 0 ? big : k % 4 == 2 ? big * SHORT : big * INNER;
				pts[k][0] = Math.cos(a) * r;
				pts[k][1] = Math.sin(a) * r;
			}
			NativeImage img = new NativeImage(3 * c, c, true);
			double mid = c / 2.0;
			for (int layer = 0; layer < 3; layer++) {
				double grow = GROW[layer] * gs;
				for (int y = 0; y < c; y++) for (int x = 0; x < c; x++) {
					int in = 0;
					for (int sy = 0; sy < 4; sy++) for (int sx = 0; sx < 4; sx++) {
						double px = x + (sx + 0.5) / 4 - mid, py = y + (sy + 0.5) / 4 - mid;
						if (inside(pts, px, py) || (grow > 0 && near(pts, px, py, grow))) in++;
					}
					img.setColorArgb(layer * c + x, y, ((in * 255 / 16) << 24) | 0xFFFFFF);
				}
			}
			id = Identifier.of("huskui", "star_" + key);
			MinecraftClient.getInstance().getTextureManager().registerTexture(id, new NativeImageBackedTexture(() -> "huskui star marker", img));
		} catch (Throwable t) {
			System.err.println("[HuskUI] star marker unavailable: " + t);
		}
		atlases.put(key, id);
		return id;
	}

	private static boolean inside(double[][] p, double x, double y) {
		boolean in = false;
		for (int i = 0, j = p.length - 1; i < p.length; j = i++) {
			if ((p[i][1] > y) != (p[j][1] > y) && x < (p[j][0] - p[i][0]) * (y - p[i][1]) / (p[j][1] - p[i][1]) + p[i][0]) in = !in;
		}
		return in;
	}

	private static boolean near(double[][] p, double x, double y, double d) {
		double d2 = d * d;
		for (int i = 0, j = p.length - 1; i < p.length; j = i++) {
			double ax = p[j][0], ay = p[j][1], bx = p[i][0], by = p[i][1];
			double vx = bx - ax, vy = by - ay, wx = x - ax, wy = y - ay;
			double t = Math.max(0, Math.min(1, (wx * vx + wy * vy) / (vx * vx + vy * vy)));
			double ex = ax + t * vx - x, ey = ay + t * vy - y;
			if (ex * ex + ey * ey <= d2) return true;
		}
		return false;
	}
}
