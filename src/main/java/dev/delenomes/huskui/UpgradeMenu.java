package dev.delenomes.huskui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.BundlePacket;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.common.CustomClickActionC2SPacket;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.HoverEvent;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UpgradeMenu {
	private static final Pattern SESSION = Pattern.compile("s=([A-Za-z0-9]+);v=(\\d+);a=(h\\d+)");
	private static final Pattern NEED = Pattern.compile("^(.+?)\\s*\\n\\s*Turned in ([\\d,]+) of ([\\d,]+), you carry ([\\d,]+)", Pattern.DOTALL);

	private record Need(String name, int turned, int needed, int carried) {}
	private record Menu(String session, int version, Map<String, Need> items) {}

	private static volatile Menu menu;
	private static final Map<String, Integer> stashCounts = new HashMap<>();
	private static final Map<String, String> keys = new HashMap<>();

	private UpgradeMenu() {}

	public static void incoming(Packet<?> packet) {
		if (packet == null) return;
		try {
			if (packet instanceof BundlePacket<?> b) { for (Packet<?> p : b.getPackets()) incoming(p); return; }
			String type;
			try { type = packet.getPacketType().id().getPath(); } catch (Throwable t) { return; }
			if (type.equals("clear_dialog")) { menu = null; return; }
			if (!type.equals("show_dialog")) return;
			List<Text> texts = new ArrayList<>();
			RaidMenu.collect(packet, texts, new IdentityHashMap<>(), 0);
			Map<String, Need> items = new HashMap<>();
			String[] session = { null };
			int[] version = { 0 };
			for (Text t : texts) {
				t.visit((Style style, String s) -> {
					if (style.getClickEvent() instanceof ClickEvent.Custom c && style.getHoverEvent() instanceof HoverEvent.ShowText st) {
						Matcher m = SESSION.matcher(String.valueOf(c.payload().orElse(null)));
						Need n = m.find() ? parse(st.value()) : null;
						if (n != null) {
							session[0] = m.group(1);
							version[0] = Integer.parseInt(m.group(2));
							items.put(m.group(3), n);
						}
					}
					return Optional.empty();
				}, Style.EMPTY);
			}
			menu = items.isEmpty() ? null : new Menu(session[0], version[0], items);
			MinecraftClient.getInstance().execute(stashCounts::clear);
		} catch (Throwable t) {
			System.err.println("[HuskUI] upgrade menu: could not read a dialog: " + t);
		}
	}

	public static boolean outgoing(Packet<?> packet) {
		if (!(packet instanceof CustomClickActionC2SPacket p)) return false;
		Menu m = menu;
		if (m == null) return false;
		try {
			Matcher x = SESSION.matcher(String.valueOf(p.payload().orElse(null)));
			if (!x.find() || !x.group(1).equals(m.session()) || Integer.parseInt(x.group(2)) != m.version()) return false;
			Need n = m.items().get(x.group(3));
			if (n == null || !shift()) return false;
			add(n);
			return true;
		} catch (Throwable t) {
			System.err.println("[HuskUI] upgrade menu: " + t);
			return false;
		}
	}

	public static Style hover(Style style) {
		try {
			if (style == null || !(style.getHoverEvent() instanceof HoverEvent.ShowText st)) return style;
			Need n = parse(st.value());
			if (n == null) return style;
			String key = keyFor(n.name());
			int left = left(n, key);
			Text line;
			if (left <= 0) line = Text.literal("Your inventory and stash already cover this").formatted(Formatting.GRAY);
			else if (Tracking.isTracked(key) && Checklist.amount(key) == left) line = Text.literal("On Checklist: " + left).formatted(Formatting.GREEN);
			else line = Text.literal("Shift-click to add " + left + " to Checklist").formatted(Formatting.GOLD);
			return style.withHoverEvent(new HoverEvent.ShowText(st.value().copy().append("\n").append(line)));
		} catch (Throwable t) {
			return style;
		}
	}

	private static void add(Need n) {
		MinecraftClient c = MinecraftClient.getInstance();
		String key = keyFor(n.name());
		int left = left(n, key);
		if (left <= 0) {
			if (c.player != null) c.player.sendMessage(Text.literal("[Checklist] Your inventory and stash already cover " + n.name()).formatted(Formatting.GRAY), false);
			return;
		}
		if (!Tracking.isTracked(key)) Tracking.toggle(key);
		Checklist.set(key, left);
		if (c.player != null) c.player.sendMessage(Text.literal("[Checklist] Added " + left + " " + n.name()).formatted(Formatting.GREEN), false);
	}

	private static Need parse(Text value) {
		if (value == null) return null;
		Matcher m = NEED.matcher(value.getString());
		if (!m.find()) return null;
		return new Need(m.group(1).trim(), num(m.group(2)), num(m.group(3)), num(m.group(4)));
	}

	private static int num(String s) {
		try {
			return Integer.parseInt(s.replace(",", ""));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static int left(Need n, String key) {
		return n.needed() - n.turned() - n.carried() - stash(n.name(), key);
	}

	private static int stash(String name, String key) {
		Integer cached = stashCounts.get(name);
		if (cached != null) return cached;
		int n = 0;
		for (StashCache.Storage s : StashCache.all()) {
			for (ItemStack st : s.stacks()) {
				if (st == null || st.isEmpty()) continue;
				String id = ContainerTracker.huskId(st);
				String en = ContainerTracker.strip(ContainerTracker.englishName(st));
				if (key.equals(id) || key.equalsIgnoreCase(en) || name.equalsIgnoreCase(en)) n += st.getCount();
			}
		}
		stashCounts.put(name, n);
		return n;
	}

	private static String keyFor(String name) {
		String k = keys.get(name);
		if (k != null) return k;
		k = null;
		List<String> all = LootStore.allItemKeys();
		if (all.contains(name)) k = name;
		if (k == null) {
			for (String c : all) {
				if (name.equalsIgnoreCase(ItemView.displayName(c))) { k = c; break; }
			}
		}
		if (k == null) {
			net.minecraft.item.Item it = EnglishNames.item(name);
			if (it != null) k = ContainerTracker.strip(ContainerTracker.englishName(new ItemStack(it)));
		}
		if (k == null || k.isBlank()) k = name;
		keys.put(name, k);
		return k;
	}

	private static boolean shift() {
		long w = MinecraftClient.getInstance().getWindow().getHandle();
		return GLFW.glfwGetKey(w, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(w, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
	}
}
