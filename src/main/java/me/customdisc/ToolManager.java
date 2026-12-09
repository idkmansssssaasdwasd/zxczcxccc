package me.customdisc;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Finds or downloads yt-dlp, ffmpeg and deno. */
public final class ToolManager {
    private static final String OS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    private static final String ARCH = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
    private static final boolean WIN = OS.contains("win");
    private static final boolean MAC = OS.contains("mac");
    private static final boolean ARM = ARCH.contains("aarch64") || ARCH.contains("arm64");

    private final CustomDiscPlugin plugin;
    private final Path binDir;
    private volatile Path ytdlp;
    private volatile Path ffmpeg;
    private volatile Path deno;
    private volatile boolean ready;

    public ToolManager(CustomDiscPlugin plugin) {
        this.plugin = plugin;
        this.binDir = plugin.getDataFolder().toPath().resolve("bin");
    }

    public synchronized void reset() {
        ready = false;
    }

    public synchronized void ensureAll() throws AudioException {
        if (ready) return;
        try {
            Files.createDirectories(binDir);
        } catch (IOException e) {
            throw new AudioException("Cannot create " + binDir + ": " + e.getMessage());
        }
        ytdlp = resolveYtdlp();
        ffmpeg = resolveFfmpeg();
        deno = resolveDeno();
        ready = true;
    }

    public Path ytdlp() {
        return ytdlp;
    }

    public Path ffmpeg() {
        return ffmpeg;
    }

    public String describe() {
        return "yt-dlp=" + ytdlp + ", ffmpeg=" + ffmpeg + ", deno=" + (deno == null ? "off" : deno);
    }

    /** Arguments added to every yt-dlp call. */
    public List<String> ytdlpArgs() {
        List<String> args = new ArrayList<>();
        args.add("--ignore-config");
        args.add("--no-warnings");
        List<String> extra = plugin.getConfig().getStringList("tools.yt-dlp-extra-args");
        args.addAll(extra);
        return args;
    }

    /** Environment for yt-dlp: our bin folder first on PATH so it finds deno and ffmpeg. */
    public Map<String, String> env() {
        Map<String, String> env = new HashMap<>();
        String path = System.getenv("PATH");
        env.put("PATH", binDir.toAbsolutePath() + File.pathSeparator + (path == null ? "" : path));
        return env;
    }

    // ---------------------------------------------------------------- yt-dlp

    private Path resolveYtdlp() {
        String cfg = plugin.getConfig().getString("tools.yt-dlp", "auto");
        if (!"auto".equalsIgnoreCase(cfg)) return Path.of(cfg);
        Path local = binDir.resolve(WIN ? "yt-dlp.exe" : "yt-dlp");
        if (!Files.exists(local)) {
            try {
                String asset = WIN ? "yt-dlp.exe" : MAC ? "yt-dlp_macos" : ARM ? "yt-dlp_linux_aarch64" : "yt-dlp_linux";
                plugin.getLogger().info("Downloading yt-dlp ...");
                download("https://github.com/yt-dlp/yt-dlp/releases/latest/download/" + asset, local);
                makeExecutable(local);
            } catch (IOException e) {
                if (works("yt-dlp", "--version")) return Path.of("yt-dlp");
                throw new AudioException("Could not download yt-dlp (" + e.getMessage()
                        + "). Install yt-dlp on the server or set tools.yt-dlp in config.yml.");
            }
        } else {
            maybeUpdate(local);
        }
        return local;
    }

    private void maybeUpdate(Path local) {
        int days = plugin.getConfig().getInt("tools.update-interval-days", 3);
        if (days <= 0) return;
        File f = local.toFile();
        long age = System.currentTimeMillis() - f.lastModified();
        if (age < days * 86_400_000L) return;
        try {
            plugin.getLogger().info("Updating yt-dlp ...");
            ProcessRunner.run(List.of(local.toString(), "-U"), 180, env());
        } catch (Exception e) {
            plugin.getLogger().warning("yt-dlp update failed: " + e.getMessage());
        }
        f.setLastModified(System.currentTimeMillis());
    }

    // ---------------------------------------------------------------- ffmpeg

    private Path resolveFfmpeg() {
        String cfg = plugin.getConfig().getString("tools.ffmpeg", "auto");
        if (!"auto".equalsIgnoreCase(cfg)) return Path.of(cfg);
        Path local = binDir.resolve(WIN ? "ffmpeg.exe" : "ffmpeg");
        if (Files.exists(local)) return local;
        if (works("ffmpeg", "-version")) return Path.of("ffmpeg");
        try {
            plugin.getLogger().info("Downloading ffmpeg ...");
            Path archive = binDir.resolve("ffmpeg-download.tmp");
            if (WIN) {
                download("https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip", archive);
                extractZip(archive, "bin/ffmpeg.exe", local);
            } else if (!MAC) {
                download("https://johnvansickle.com/ffmpeg/releases/ffmpeg-release-" + (ARM ? "arm64" : "amd64") + "-static.tar.xz", archive);
                extractTarXz(archive, "/ffmpeg", local);
            } else {
                throw new IOException("no automatic ffmpeg build for macOS");
            }
            Files.deleteIfExists(archive);
            makeExecutable(local);
            return local;
        } catch (IOException e) {
            throw new AudioException("Could not get ffmpeg (" + e.getMessage()
                    + "). Install ffmpeg on the server or set tools.ffmpeg in config.yml.");
        }
    }

    // ------------------------------------------------------------------ deno

    private Path resolveDeno() {
        String cfg = plugin.getConfig().getString("tools.deno", "auto");
        if ("off".equalsIgnoreCase(cfg)) return null;
        if (!"auto".equalsIgnoreCase(cfg)) return Path.of(cfg);
        Path local = binDir.resolve(WIN ? "deno.exe" : "deno");
        if (Files.exists(local)) return local;
        if (works("deno", "--version")) return Path.of("deno");
        try {
            plugin.getLogger().info("Downloading deno ...");
            String asset = WIN ? "deno-x86_64-pc-windows-msvc.zip"
                    : MAC ? (ARM ? "deno-aarch64-apple-darwin.zip" : "deno-x86_64-apple-darwin.zip")
                    : (ARM ? "deno-aarch64-unknown-linux-gnu.zip" : "deno-x86_64-unknown-linux-gnu.zip");
            Path archive = binDir.resolve("deno-download.tmp");
            download("https://github.com/denoland/deno/releases/latest/download/" + asset, archive);
            extractZip(archive, WIN ? "deno.exe" : "deno", local);
            Files.deleteIfExists(archive);
            makeExecutable(local);
            return works(local.toString(), "--version") ? local : null;
        } catch (IOException e) {
            plugin.getLogger().warning("Could not get deno (" + e.getMessage() + "); some YouTube videos may fail.");
            return null;
        }
    }

    // --------------------------------------------------------------- helpers

    private boolean works(String... cmd) {
        try {
            return ProcessRunner.run(List.of(cmd), 20, null).code() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static void makeExecutable(Path p) {
        p.toFile().setExecutable(true, false);
    }

    private static void download(String url, Path dest) throws IOException {
        Path tmp = dest.resolveSibling(dest.getFileName() + ".part");
        HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(15_000);
        c.setReadTimeout(60_000);
        c.setRequestProperty("User-Agent", "CustomDisc-Minecraft-Plugin");
        int code = c.getResponseCode();
        if (code / 100 != 2) throw new IOException("HTTP " + code + " for " + url);
        try (InputStream in = c.getInputStream()) {
            Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
    }

    private static void extractZip(Path archive, String suffix, Path dest) throws IOException {
        try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(Files.newInputStream(archive)))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (!e.isDirectory() && (e.getName().equals(suffix) || e.getName().endsWith("/" + suffix))) {
                    Files.copy(zin, dest, StandardCopyOption.REPLACE_EXISTING);
                    return;
                }
            }
        }
        throw new IOException(suffix + " not found in archive");
    }

    private static void extractTarXz(Path archive, String suffix, Path dest) throws IOException {
        try (InputStream in = new BufferedInputStream(Files.newInputStream(archive));
             XZCompressorInputStream xz = new XZCompressorInputStream(in);
             TarArchiveInputStream tar = new TarArchiveInputStream(xz)) {
            TarArchiveEntry e;
            while ((e = tar.getNextEntry()) != null) {
                if (!e.isDirectory() && e.getName().endsWith(suffix)) {
                    Files.copy(tar, dest, StandardCopyOption.REPLACE_EXISTING);
                    return;
                }
            }
        }
        throw new IOException(suffix + " not found in archive");
    }
}
