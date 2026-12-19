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

final class Glyphs {
	static final int CIRCLE = 0, RING = 1, DIAMOND = 2, SQUARE = 3, TRIANGLE = 4, CROSS = 5, PLUS = 6;
	static final int EDGE = 0, OUTLINE = 1, FILL = 2;
	private static final int SHAPES = 7;
	private static final double[] GROW = { 2.0, 1.0, 0 };
	private static final double[][] TRI = { { -1.0, -0.8 }, { 1.0, -0.8 }, { 0, 0.95 } };
	private static final Map<Integer, Identifier> atlases = new HashMap<>();

	private Glyphs() {}

	static void draw(DrawContext ctx, int shape, double gx, double gy, double size, int layer, int argb) {
		int gs = Math.max(1, (int) Math.round(MinecraftClient.getInstance().getWindow().getScaleFactor()));
		Identifier id = atlas(gs, size);
		if (id == null) return;
		int c = cell(gs, size);
		Matrix3x2fStack m = ctx.getMatrices();
		m.pushMatrix();
		m.translate((float) (Math.round(gx * gs) / (double) gs), (float) (Math.round(gy * gs) / (double) gs));
		m.scale(1f / gs, 1f / gs);
		ctx.drawTexture(RenderPipelines.GUI_TEXTURED, id, -c / 2, -c / 2, (shape * 3 + layer) * (float) c, 0f, c, c, c, c, SHAPES * 3 * c, c, argb);
		m.popMatrix();
	}

	static void marker(DrawContext ctx, int shape, double gx, double gy, double size, int argb, boolean edge) {
		if (edge) draw(ctx, shape, gx, gy, size, EDGE, 0xFFFFFFFF);
		draw(ctx, shape, gx, gy, size, OUTLINE, 0xFF000000);
		draw(ctx, shape, gx, gy, size, FILL, argb);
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
			NativeImage img = new NativeImage(SHAPES * 3 * c, c, true);
			double mid = c / 2.0, r = size * gs;
			for (int s = 0; s < SHAPES; s++) for (int layer = 0; layer < 3; layer++) {
				double grow = GROW[layer] * gs;
				int ox = (s * 3 + layer) * c;
				for (int y = 0; y < c; y++) for (int x = 0; x < c; x++) {
					int in = 0;
					for (int sy = 0; sy < 4; sy++) for (int sx = 0; sx < 4; sx++)
						if (sdf(s, x + (sx + 0.5) / 4 - mid, y + (sy + 0.5) / 4 - mid, r) <= grow) in++;
					img.setColorArgb(ox + x, y, ((in * 255 / 16) << 24) | 0xFFFFFF);
				}
			}
			id = Identifier.of("huskui", "glyphs_" + key);
			MinecraftClient.getInstance().getTextureManager().registerTexture(id, new NativeImageBackedTexture(() -> "huskui glyphs", img));
		} catch (Throwable t) {
			System.err.println("[HuskUI] map glyphs unavailable: " + t);
		}
		atlases.put(key, id);
		return id;
	}

	private static double sdf(int shape, double x, double y, double r) {
		return switch (shape) {
			case CIRCLE -> Math.hypot(x, y) - r;
			case RING -> Math.abs(Math.hypot(x, y) - r * 0.72) - r * 0.28;
			case DIAMOND -> (Math.abs(x) + Math.abs(y) - r) / Math.sqrt(2);
			case SQUARE -> box(x, y, r * 0.78, r * 0.78);
			case TRIANGLE -> poly(TRI, x / r, y / r) * r;
			case CROSS -> {
				double a = (x + y) / Math.sqrt(2), b = (x - y) / Math.sqrt(2);
				yield Math.min(box(a, b, r * 1.05, r * 0.27), box(b, a, r * 1.05, r * 0.27));
			}
			case PLUS -> Math.min(box(x, y, r, r * 0.3), box(y, x, r, r * 0.3));
			default -> 1;
		};
	}

	private static double box(double x, double y, double bx, double by) {
		double qx = Math.abs(x) - bx, qy = Math.abs(y) - by;
		return Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0);
	}

	private static double poly(double[][] p, double x, double y) {
		double d = Double.MAX_VALUE;
		boolean in = false;
		for (int i = 0, j = p.length - 1; i < p.length; j = i++) {
			double ax = p[j][0], ay = p[j][1], bx = p[i][0], by = p[i][1];
			double vx = bx - ax, vy = by - ay, wx = x - ax, wy = y - ay;
			double t = Math.max(0, Math.min(1, (wx * vx + wy * vy) / (vx * vx + vy * vy)));
			double ex = wx - t * vx, ey = wy - t * vy;
			d = Math.min(d, ex * ex + ey * ey);
			if ((ay > y) != (by > y) && x < vx * (y - ay) / vy + ax) in = !in;
		}
		return in ? -Math.sqrt(d) : Math.sqrt(d);
	}
}
