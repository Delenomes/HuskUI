package dev.delenomes.huskui;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.session.Session;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.zip.GZIPOutputStream;

public final class Uploader {
	private static final Gson GSON = new Gson();
	private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "HuskUI-Upload");
		t.setDaemon(true);
		return t;
	});

	private static boolean configured;
	private static boolean initDone;
	private static URI endpoint;
	private static String key;
	private static List<String> servers = new ArrayList<>();
	private static HttpClient client;
	private static final String ENDPOINT_KEY = "_endpoint";

	private static volatile String sessionToken;
	private static volatile long sessionUntil;
	private static volatile long signInBlockedUntil;
	private static volatile long legacyUntil;

	private Uploader() {}

	public static void trigger(MinecraftClient mc) {
		POOL.submit(() -> uploadSpots(false));
		String ign = ign(mc);
		if (ign == null) return;
		POOL.submit(() -> run(ign));
	}

	public static void triggerAndWait(MinecraftClient mc) {
		Future<?> sp = POOL.submit(() -> uploadSpots(true));
		String ign = ign(mc);
		if (ign == null) {
			try { sp.get(8, TimeUnit.SECONDS); } catch (Exception ignored) {}
			return;
		}
		Future<?> f = POOL.submit(() -> run(ign));
		try {
			f.get(8, TimeUnit.SECONDS);
		} catch (Exception ignored) {}
	}

	private static volatile long lastSync;

	public static void syncCollective(boolean force) {
		long now = System.currentTimeMillis();
		if (!force && now - lastSync < 6L * 3600_000) return;
		lastSync = now;
		POOL.submit(Uploader::downloadCollective);
	}

	static String fetch(String path) {
		init();
		if (!configured) return null;
		try {
			HttpRequest req = HttpRequest.newBuilder(endpoint.resolve(path)).timeout(Duration.ofSeconds(10)).header("X-Key", key).GET().build();
			HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			return res.statusCode() == 200 ? res.body() : null;
		} catch (Throwable t) {
			return null;
		}
	}

	private static void downloadCollective() {
		init();
		if (!configured) return;
		try {
			Path dir = FabricLoader.getInstance().getConfigDir().resolve("huskui");
			Files.createDirectories(dir);
			Path file = dir.resolve(LootStore.REMOTE_COLLECTIVE);
			Path etagFile = dir.resolve("collective_remote.etag");
			HttpRequest.Builder b = HttpRequest.newBuilder(endpoint.resolve("/collective.json"))
					.timeout(Duration.ofSeconds(20))
					.header("X-Key", key)
					.header("Accept-Encoding", "gzip");
			if (Files.exists(file) && Files.exists(etagFile)) b.header("If-None-Match", Files.readString(etagFile).trim());
			HttpResponse<byte[]> res = client.send(b.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
			if (res.statusCode() == 304) return;
			if (res.statusCode() != 200) {
				System.err.println("[HuskUI] collective download: HTTP " + res.statusCode());
				return;
			}
			byte[] body = res.body();
			if ("gzip".equalsIgnoreCase(res.headers().firstValue("Content-Encoding").orElse(""))) {
				try (java.util.zip.GZIPInputStream in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(body))) {
					body = in.readAllBytes();
				}
			}
			LootStore.Collective check = GSON.fromJson(new String(body, StandardCharsets.UTF_8), LootStore.Collective.class);
			if (check == null || check.formatVersion != LootStore.FORMAT || check.maps == null) return;
			Path tmp = dir.resolve(LootStore.REMOTE_COLLECTIVE + ".tmp");
			Files.write(tmp, body);
			Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			res.headers().firstValue("ETag").ifPresent(t -> {
				try { Files.writeString(etagFile, t); } catch (Exception ignored) {}
			});
			System.out.println("[HuskUI] downloaded collective data (" + body.length / 1024 + " KB, generated " + check.generated + ")");
			MinecraftClient.getInstance().execute(LootStore::loadCollective);
		} catch (Throwable t) {
			System.err.println("[HuskUI] collective download failed: " + t);
		}
	}

	private static volatile long lastSpotSync;

	public static void syncSpots(boolean force) {
		long now = System.currentTimeMillis();
		if (!force && now - lastSpotSync < 6L * 3600_000) return;
		lastSpotSync = now;
		POOL.submit(Uploader::downloadSpots);
	}

	private static void downloadSpots() {
		init();
		if (!configured) return;
		try {
			Path dir = FabricLoader.getInstance().getConfigDir().resolve("huskui");
			Files.createDirectories(dir);
			Path file = dir.resolve(ContainerSpots.REMOTE_FILE);
			Path etagFile = dir.resolve("container_spots_remote.etag");
			HttpRequest.Builder b = HttpRequest.newBuilder(endpoint.resolve("/spots.json"))
					.timeout(Duration.ofSeconds(20))
					.header("X-Key", key)
					.header("Accept-Encoding", "gzip");
			if (Files.exists(file) && Files.exists(etagFile)) b.header("If-None-Match", Files.readString(etagFile).trim());
			HttpResponse<byte[]> res = client.send(b.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
			if (res.statusCode() == 304) return;
			if (res.statusCode() != 200) {
				if (res.statusCode() != 404) System.err.println("[HuskUI] spots download: HTTP " + res.statusCode());
				return;
			}
			byte[] body = res.body();
			if ("gzip".equalsIgnoreCase(res.headers().firstValue("Content-Encoding").orElse(""))) {
				try (java.util.zip.GZIPInputStream in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(body))) {
					body = in.readAllBytes();
				}
			}
			JsonObject check = GSON.fromJson(new String(body, StandardCharsets.UTF_8), JsonObject.class);
			if (check == null || !check.has("maps") || check.getAsJsonObject("maps").size() == 0) return;
			Path tmp = dir.resolve(ContainerSpots.REMOTE_FILE + ".tmp");
			Files.write(tmp, body);
			Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			res.headers().firstValue("ETag").ifPresent(t -> {
				try { Files.writeString(etagFile, t); } catch (Exception ignored) {}
			});
			System.out.println("[HuskUI] downloaded container spots (" + body.length / 1024 + " KB)");
			MinecraftClient.getInstance().execute(ContainerSpots::load);
		} catch (Throwable t) {
			System.err.println("[HuskUI] spots download failed: " + t);
		}
	}

	private static void uploadSpots(boolean closing) {
		init();
		if (!configured) return;
		try {
			Path dir = SpotLogger.dir();
			if (!Files.isDirectory(dir)) return;
			List<Path> files = new ArrayList<>();
			try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.json")) {
				for (Path p : ds) files.add(p);
			}
			long now = System.currentTimeMillis();
			for (Path p : files) {
				if (!closing && now - Files.getLastModifiedTime(p).toMillis() < 120_000) continue;
				byte[] data = Files.readAllBytes(p);
				ByteArrayOutputStream bos = new ByteArrayOutputStream();
				try (GZIPOutputStream gz = new GZIPOutputStream(bos)) { gz.write(data); }
				byte[] gz = bos.toByteArray();
				HttpResponse<String> res = sendSigned(tok -> signed(HttpRequest.newBuilder(endpoint.resolve("/spots")), tok)
						.timeout(Duration.ofSeconds(15))
						.header("Content-Type", "application/json")
						.header("Content-Encoding", "gzip")
						.header("X-Install", SpotLogger.installId())
						.POST(HttpRequest.BodyPublishers.ofByteArray(gz))
						.build());
				if (res == null) break;
				if (res.statusCode() == 200 || res.statusCode() == 400) {
					Files.deleteIfExists(p);
					if (res.statusCode() == 200) System.out.println("[HuskUI] uploaded raid spots (" + data.length / 1024 + " KB)");
				} else {
					break;
				}
			}
		} catch (Throwable t) {
			System.err.println("[HuskUI] spot upload failed: " + t);
		}
	}

	private static String ign(MinecraftClient mc) {
		try {
			String n = mc.getSession().getUsername();
			return n != null && n.matches("[A-Za-z0-9_]{1,16}") ? n : null;
		} catch (Throwable t) {
			return null;
		}
	}

	private static synchronized void init() {
		if (initDone) return;
		initDone = true;
		try {
			JsonObject cfg = readResourceJson("/assets/huskui/upload.json");
			if (cfg == null || !cfg.has("url") || !cfg.has("key")) return;
			Path override = FabricLoader.getInstance().getConfigDir().resolve("huskui").resolve("upload.json");
			if (Files.exists(override)) {
				try {
					JsonObject o = GSON.fromJson(Files.readString(override), JsonObject.class);
					if (o != null && o.has("enabled") && !o.get("enabled").getAsBoolean()) return;
				} catch (Exception ignored) {}
			}
			endpoint = URI.create(cfg.get("url").getAsString());
			key = cfg.get("key").getAsString();
			if (cfg.has("servers")) {
				JsonArray a = cfg.getAsJsonArray("servers");
				for (JsonElement e : a) servers.add(sanitize(e.getAsString()).toLowerCase());
			}
			try (InputStream in = Uploader.class.getResourceAsStream("/assets/huskui/upload_cert.pem")) {
				if (in == null) return;
				KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
				ks.load(null, null);
				ks.setCertificateEntry("collector", CertificateFactory.getInstance("X.509").generateCertificate(in));
				TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
				tmf.init(ks);
				SSLContext ctx = SSLContext.getInstance("TLS");
				ctx.init(null, tmf.getTrustManagers(), null);
				client = HttpClient.newBuilder().sslContext(ctx).connectTimeout(Duration.ofSeconds(5)).build();
			}
			configured = true;
		} catch (Throwable t) {
			System.err.println("[HuskUI] upload disabled: " + t);
		}
	}

	private static JsonObject readResourceJson(String path) throws Exception {
		try (InputStream in = Uploader.class.getResourceAsStream(path)) {
			if (in == null) return null;
			return GSON.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
		}
	}

	private static String sanitize(String s) {
		return s.replaceAll("[^a-zA-Z0-9._-]", "_");
	}

	private static void run(String ign) {
		init();
		if (!configured) return;
		try {
			Path dir = LootStore.dataDir();
			if (!Files.isDirectory(dir)) return;
			Path stateFile = dir.resolve("upload_state.json");
			boolean changed = false;
			Map<String, String> state = new HashMap<>();
			if (Files.exists(stateFile)) {
				try {
					JsonObject o = GSON.fromJson(Files.readString(stateFile), JsonObject.class);
					if (o != null) for (var e : o.entrySet()) state.put(e.getKey(), e.getValue().getAsString());
				} catch (Exception ignored) {}
			}
			if (!endpoint.toString().equals(state.get(ENDPOINT_KEY))) {
				state.clear();
				state.put(ENDPOINT_KEY, endpoint.toString());
				changed = true;
			}
			List<Path> files = new ArrayList<>();
			try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.personal.jsonl")) {
				for (Path p : ds) files.add(p);
			}
			for (Path p : files) {
				String name = p.getFileName().toString();
				String base = name.substring(0, name.length() - ".personal.jsonl".length()).toLowerCase();
				if (!servers.isEmpty() && servers.stream().noneMatch(base::contains)) continue;
				byte[] data = Files.readAllBytes(p);
				int end = data.length;
				while (end > 0 && data[end - 1] != '\n') end--;
				if (end == 0) continue;
				byte[] body = java.util.Arrays.copyOf(data, end);
				if (!new String(body, StandardCharsets.UTF_8).contains("\"k\":\"search\"")) continue;
				String hash = sha256(body);
				if (hash.equals(state.get(name))) continue;
				if (send(ign, body)) {
					state.put(name, hash);
					changed = true;
				} else {
					break;
				}
			}
			if (changed) {
				JsonObject o = new JsonObject();
				state.forEach(o::addProperty);
				Files.writeString(stateFile, GSON.toJson(o));
			}
		} catch (Throwable t) {
			System.err.println("[HuskUI] upload failed: " + t);
		}
	}

	private static boolean send(String ign, byte[] body) throws Exception {
		ByteArrayOutputStream bos = new ByteArrayOutputStream();
		try (GZIPOutputStream gz = new GZIPOutputStream(bos)) { gz.write(body); }
		byte[] gz = bos.toByteArray();
		String version = FabricLoader.getInstance().getModContainer("huskui")
				.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
		HttpResponse<String> res = sendSigned(tok -> signed(HttpRequest.newBuilder(endpoint), tok)
				.timeout(Duration.ofSeconds(15))
				.header("Content-Type", "application/x-ndjson")
				.header("Content-Encoding", "gzip")
				.header("X-IGN", ign)
				.header("X-Mod-Version", version)
				.POST(HttpRequest.BodyPublishers.ofByteArray(gz))
				.build());
		if (res == null) return false;
		if (res.statusCode() == 200) {
			System.out.println("[HuskUI] uploaded data (" + body.length / 1024 + " KB)");
			return true;
		}
		System.err.println("[HuskUI] upload rejected: HTTP " + res.statusCode());
		return res.statusCode() == 400;
	}

	private static HttpRequest.Builder signed(HttpRequest.Builder b, String token) {
		b.header("X-Key", key);
		if (token != null) b.header("Authorization", "Bearer " + token);
		return b;
	}

	private static HttpResponse<String> sendSigned(Function<String, HttpRequest> build) throws Exception {
		String token = session(false);
		if (token == null && System.currentTimeMillis() >= legacyUntil) return null;
		HttpResponse<String> res = client.send(build.apply(token), HttpResponse.BodyHandlers.ofString());
		if (res.statusCode() == 401 && token != null) {
			token = session(true);
			if (token == null) return null;
			res = client.send(build.apply(token), HttpResponse.BodyHandlers.ofString());
		}
		return res;
	}

	private static synchronized String session(boolean renew) {
		long now = System.currentTimeMillis();
		if (!renew && sessionToken != null && now < sessionUntil) return sessionToken;
		sessionToken = null;
		if (now < signInBlockedUntil || now < legacyUntil) return null;
		try {
			MinecraftClient mc = MinecraftClient.getInstance();
			Session s = mc.getSession();
			UUID id = s.getUuidOrNull();
			String name = s.getUsername();
			String access = s.getAccessToken();
			if (id == null || name == null || access == null || access.isEmpty()) {
				signInBlockedUntil = now + 30 * 60_000L;
				return null;
			}
			JsonObject start = new JsonObject();
			start.addProperty("name", name);
			HttpResponse<String> r1 = postJson("/auth/start", start);
			if (r1.statusCode() == 404) {
				legacyUntil = now + 3600_000L;
				return null;
			}
			if (r1.statusCode() != 200) {
				System.err.println("[HuskUI] data server sign-in: HTTP " + r1.statusCode());
				signInBlockedUntil = now + 10 * 60_000L;
				return null;
			}
			String serverId = GSON.fromJson(r1.body(), JsonObject.class).get("serverId").getAsString();
			mc.getApiServices().sessionService().joinServer(id, access, serverId);
			JsonObject finish = new JsonObject();
			finish.addProperty("name", name);
			finish.addProperty("serverId", serverId);
			HttpResponse<String> r2 = postJson("/auth/finish", finish);
			if (r2.statusCode() != 200) {
				System.err.println("[HuskUI] data server sign-in: HTTP " + r2.statusCode());
				signInBlockedUntil = now + (r2.statusCode() == 503 ? 10 : 30) * 60_000L;
				return null;
			}
			JsonObject o = GSON.fromJson(r2.body(), JsonObject.class);
			long ttl = o.has("expiresIn") ? o.get("expiresIn").getAsLong() : 3600;
			sessionUntil = now + Math.max(60, ttl - 300) * 1000L;
			sessionToken = o.get("token").getAsString();
			System.out.println("[HuskUI] signed in to the data server as " + (o.has("name") ? o.get("name").getAsString() : name));
			return sessionToken;
		} catch (Throwable t) {
			System.err.println("[HuskUI] data server sign-in failed: " + t);
			signInBlockedUntil = now + 10 * 60_000L;
			return null;
		}
	}

	private static HttpResponse<String> postJson(String path, JsonObject body) throws Exception {
		HttpRequest req = HttpRequest.newBuilder(endpoint.resolve(path))
				.timeout(Duration.ofSeconds(15))
				.header("Content-Type", "application/json")
				.header("X-Key", key)
				.POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body), StandardCharsets.UTF_8))
				.build();
		return client.send(req, HttpResponse.BodyHandlers.ofString());
	}

	private static String sha256(byte[] b) throws Exception {
		byte[] d = MessageDigest.getInstance("SHA-256").digest(b);
		StringBuilder sb = new StringBuilder();
		for (byte x : d) sb.append(String.format("%02x", x));
		return sb.toString();
	}
}
