package me.customdisc;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

final class ProcessRunner {
    record Result(int code, String out, String err) {}

    private ProcessRunner() {}

    static Result run(List<String> cmd, long timeoutSeconds, Map<String, String> env)
            throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        if (env != null) pb.environment().putAll(env);
        Process p = pb.start();
        try {
            p.getOutputStream().close();
        } catch (IOException ignored) {
        }
        StringBuffer out = new StringBuffer();
        StringBuffer err = new StringBuffer();
        Thread t1 = pump(p.getInputStream(), out);
        Thread t2 = pump(p.getErrorStream(), err);
        if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException("Process timed out after " + timeoutSeconds + "s");
        }
        t1.join(5000);
        t2.join(5000);
        return new Result(p.exitValue(), out.toString(), err.toString());
    }

    private static Thread pump(InputStream in, StringBuffer sink) {
        Thread t = new Thread(() -> {
            try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                char[] buf = new char[8192];
                int n;
                while ((n = r.read(buf)) >= 0) sink.append(buf, 0, n);
            } catch (IOException ignored) {
            }
        }, "customdisc-pump");
        t.setDaemon(true);
        t.start();
        return t;
    }
}
