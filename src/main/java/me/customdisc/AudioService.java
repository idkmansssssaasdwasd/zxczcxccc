package me.customdisc;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** Resolves a link into a cached audio file. Blocking: call from an async thread. */
public final class AudioService {
    private static final Gson GSON = new Gson();
    private static final List<String> KNOWN_HOSTS = List.of(
            "youtube.com", "youtu.be", "music.youtube.com", "tiktok.com", "soundcloud.com",
            "bandcamp.com", "vimeo.com", "twitter.com", "x.com", "twitch.tv", "dailymotion.com");

    private final CustomDiscPlugin plugin;
    private final ToolManager tools;
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public AudioService(CustomDiscPlugin plugin, ToolManager tools) {
        this.plugin = plugin;
        this.tools = tools;
    }

    private Path cacheDir() throws IOException {
        Path dir = plugin.getDataFolder().toPath().resolve(plugin.getConfig().getString("cache.directory", "cache"));
        Files.createDirectories(dir);
        return dir;
    }

    public Track prepare(String raw) throws AudioException {
        String url = validate(raw);
        String id = sha1(url).substring(0, 16);
        Object lock = locks.computeIfAbsent(id, k -> new Object());
        synchronized (lock) {
            try {
                Path cache = cacheDir();
                Track cached = readCache(cache, id, url);
                if (cached != null) return cached;

                tools.ensureAll();
                JsonObject info = fetchInfo(url);
                if ("playlist".equals(str(info, "_type"))) {
                    throw new AudioException("Playlists are not supported. Use a link to a single track or video.");
                }
                if (info.has("is_live") && !info.get("is_live").isJsonNull() && info.get("is_live").getAsBoolean()) {
                    throw new AudioException("Live streams cannot be used.");
                }
                long duration = 0;
                if (info.has("duration") && !info.get("duration").isJsonNull()) {
                    duration = (long) info.get("duration").getAsDouble();
                }
                int max = plugin.getConfig().getInt("limits.max-duration-seconds", 0);
                if (max > 0 && duration > max) {
                    throw new AudioException("That track is too long (limit: " + (max / 60) + " minutes).");
                }
                String title = str(info, "title");
                if (title == null || title.isBlank()) title = "Custom Disc";
                if (title.length() > 64) title = title.substring(0, 61) + "...";
                String uploader = str(info, "uploader");
                if (uploader == null) uploader = str(info, "channel");
                if (uploader == null) uploader = "";

                download(cache, id, url);
                Path file = findAudio(cache, id);
                if (file == null) throw new AudioException("That link contains no audio.");

                JsonObject meta = new JsonObject();
                meta.addProperty("url", url);
                meta.addProperty("title", title);
                meta.addProperty("uploader", uploader);
                meta.addProperty("duration", duration);
                Files.writeString(cache.resolve(id + ".meta.json"), GSON.toJson(meta), StandardCharsets.UTF_8);
                return new Track(id, url, title, uploader, duration, file);
            } catch (IOException e) {
                throw new AudioException("File error: " + e.getMessage());
            } finally {
                locks.remove(id, lock);
            }
        }
    }

    // ------------------------------------------------------------ validation

    private String validate(String raw) {
        if (raw == null) throw new AudioException("That is not a valid link.");
        String s = raw.trim();
        URI uri;
        try {
            uri = URI.create(s);
        } catch (IllegalArgumentException e) {
            throw new AudioException("That is not a valid link. Paste a full http(s) URL.");
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new AudioException("That is not a valid link. Paste a full http(s) URL.");
        }
        host = host.toLowerCase(Locale.ROOT);
        if (!plugin.getConfig().getBoolean("limits.allow-generic-urls", true) && !isKnown(host)) {
            throw new AudioException("Links from " + host + " are not supported on this server.");
        }
        try {
            for (InetAddress a : InetAddress.getAllByName(host)) {
                if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isSiteLocalAddress()
                        || a.isLinkLocalAddress() || a.isMulticastAddress()) {
                    throw new AudioException("That address points to a private network and is blocked.");
                }
            }
        } catch (java.net.UnknownHostException e) {
            throw new AudioException("Could not find that website.");
        }
        return s;
    }

    private static boolean isKnown(String host) {
        for (String k : KNOWN_HOSTS) {
            if (host.equals(k) || host.endsWith("." + k)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- yt-dlp

    private JsonObject fetchInfo(String url) {
        List<String> cmd = new ArrayList<>();
        cmd.add(tools.ytdlp().toString());
        cmd.addAll(tools.ytdlpArgs());
        cmd.add("-J");
        cmd.add("--no-playlist");
        cmd.add("--");
        cmd.add(url);
        ProcessRunner.Result r = exec(cmd, 120);
        if (r.code() != 0) throw classify(r.err());
        try {
            JsonElement el = JsonParser.parseString(r.out());
            return el.getAsJsonObject();
        } catch (RuntimeException e) {
            throw new AudioException("Could not read that link.");
        }
    }

    private void download(Path cache, String id, String url) {
        List<String> cmd = new ArrayList<>();
        cmd.add(tools.ytdlp().toString());
        cmd.addAll(tools.ytdlpArgs());
        cmd.add("--no-playlist");
        cmd.add("-f");
        cmd.add("bestaudio/best");
        cmd.add("--no-part");
        cmd.add("--no-progress");
        cmd.add("-o");
        cmd.add(cache.resolve(id + ".%(ext)s").toString());
        cmd.add("--");
        cmd.add(url);
        ProcessRunner.Result r = exec(cmd, plugin.getConfig().getInt("limits.download-timeout-seconds", 600));
        if (r.code() != 0) throw classify(r.err());
    }

    private ProcessRunner.Result exec(List<String> cmd, long timeout) {
        try {
            return ProcessRunner.run(cmd, timeout, tools.env());
        } catch (IOException e) {
            throw new AudioException("Audio tool failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AudioException("The operation was interrupted.");
        }
    }

    private static AudioException classify(String err) {
        String e = err == null ? "" : err;
        String l = e.toLowerCase(Locale.ROOT);
        if (l.contains("sign in to confirm") || l.contains("not a bot") || l.contains("confirm you")) {
            return new AudioException("The site asked for a login/bot check. The server admin must supply cookies "
                    + "(tools.yt-dlp-extra-args: [\"--cookies\", \"<file>\"] in config.yml).");
        }
        if (l.contains("age-restricted") || l.contains("confirm your age")) {
            return new AudioException("That content is age-restricted and needs a cookies file from the server admin.");
        }
        if (l.contains("not available in your country") || l.contains("geo")) {
            return new AudioException("That content is not available in the server's country.");
        }
        if (l.contains("unsupported url")) return new AudioException("No extractor supports that link.");
        if (l.contains("private video") || l.contains("unavailable") || l.contains("removed")) {
            return new AudioException("That video/track is private, removed, or unavailable.");
        }
        String line = "";
        for (String s : e.split("\\R")) {
            if (s.startsWith("ERROR")) line = s;
        }
        if (line.isEmpty()) line = e.isBlank() ? "unknown error" : e.strip();
        if (line.length() > 160) line = line.substring(0, 160);
        return new AudioException("Could not read that link: " + line);
    }

    // ----------------------------------------------------------------- cache

    private Track readCache(Path cache, String id, String url) throws IOException {
        Path meta = cache.resolve(id + ".meta.json");
        Path audio = findAudio(cache, id);
        if (audio == null || !Files.exists(meta)) return null;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(meta, StandardCharsets.UTF_8)).getAsJsonObject();
            return new Track(id, url, str(o, "title") == null ? "Custom Disc" : str(o, "title"),
                    str(o, "uploader") == null ? "" : str(o, "uploader"),
                    o.has("duration") ? o.get("duration").getAsLong() : 0, audio);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Path findAudio(Path cache, String id) throws IOException {
        try (Stream<Path> s = Files.list(cache)) {
            return s.filter(p -> {
                String n = p.getFileName().toString();
                return n.startsWith(id + ".") && !n.endsWith(".meta.json") && !n.endsWith(".part")
                        && !n.endsWith(".ytdl") && !n.endsWith(".tmp");
            }).findFirst().orElse(null);
        }
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static String sha1(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
