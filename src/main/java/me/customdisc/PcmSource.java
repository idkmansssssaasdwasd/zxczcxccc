package me.customdisc;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/** Decodes a file with ffmpeg into 20 ms mono 48 kHz frames for Simple Voice Chat. */
final class PcmSource implements Supplier<short[]>, AutoCloseable {
    private static final int FRAME = 960;

    private final Process process;
    private final InputStream in;
    private final DoubleSupplier gain;
    private final byte[] buf = new byte[FRAME * 2];
    private volatile boolean closed;

    PcmSource(Path ffmpeg, Path file, DoubleSupplier gain) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(ffmpeg.toString(), "-nostdin", "-v", "quiet",
                "-i", file.toString(), "-vn", "-f", "s16le", "-ac", "1", "-ar", "48000", "pipe:1");
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        this.process = pb.start();
        this.in = new BufferedInputStream(process.getInputStream(), 65536);
        this.gain = gain;
    }

    @Override
    public short[] get() {
        if (closed) return null;
        try {
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            if (off == 0) return null;
            if (off < buf.length) Arrays.fill(buf, off, buf.length, (byte) 0);
            double g = gain.getAsDouble();
            short[] out = new short[FRAME];
            for (int i = 0; i < FRAME; i++) {
                int s = (short) ((buf[2 * i] & 0xFF) | (buf[2 * i + 1] << 8));
                long v = Math.round(s * g);
                if (v > 32767) v = 32767;
                else if (v < -32768) v = -32768;
                out[i] = (short) v;
            }
            return out;
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public void close() {
        closed = true;
        process.destroyForcibly();
        try {
            in.close();
        } catch (IOException ignored) {
        }
    }
}
