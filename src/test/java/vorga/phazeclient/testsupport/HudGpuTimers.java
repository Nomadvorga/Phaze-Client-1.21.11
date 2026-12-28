package vorga.phazeclient.testsupport;

import org.lwjgl.opengl.GL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import static org.lwjgl.opengl.GL33C.*;

/** Diagnostic windows only. The render thread never waits for a timestamp to become available. */
final class HudGpuTimers implements AutoCloseable {
    private static final int CAPACITY = 128;
    private final int[] ids = new int[CAPACITY * 2];
    private final int[] owners = new int[CAPACITY];
    private final boolean[] ended = new boolean[CAPACITY];
    private final int[] active, samples, skipped;
    private final long[] nanos;
    private final boolean supported;
    private int head, count;

    HudGpuTimers(int sections) {
        active = new int[sections];
        Arrays.fill(active, -1);
        samples = new int[sections];
        skipped = new int[sections];
        nanos = new long[sections];
        supported = GL.getCapabilities().OpenGL33 && glGetQueryi(GL_TIMESTAMP, GL_QUERY_COUNTER_BITS) > 0;
        if (supported) glGenQueries(ids);
    }

    void begin(int section) {
        if (!supported) return;
        if (count == CAPACITY) { skipped[section]++; return; }
        int slot = (head + count++) % CAPACITY;
        owners[slot] = section;
        ended[slot] = false;
        active[section] = slot;
        glQueryCounter(ids[slot * 2], GL_TIMESTAMP);
    }

    void end(int section) {
        int slot = active[section];
        if (slot < 0) return;
        glQueryCounter(ids[slot * 2 + 1], GL_TIMESTAMP);
        active[section] = -1;
        ended[slot] = true;
    }

    void poll() {
        while (count > 0 && ended[head]) {
            int a = ids[head * 2], b = ids[head * 2 + 1];
            if (glGetQueryObjecti(b, GL_QUERY_RESULT_AVAILABLE) == 0 || glGetQueryObjecti(a, GL_QUERY_RESULT_AVAILABLE) == 0) break;
            long elapsed = glGetQueryObjectui64(b, GL_QUERY_RESULT) - glGetQueryObjectui64(a, GL_QUERY_RESULT);
            int section = owners[head];
            if (elapsed >= 0) { nanos[section] += elapsed; samples[section]++; }
            else skipped[section]++;
            head = (head + 1) % CAPACITY;
            count--;
        }
    }

    @Override public void close() {
        if (!supported) return;
        try { poll(); }
        finally { glDeleteQueries(ids); }
    }

    void report(Map<String, Object> target, String[] names) {
        target.put("gpuTimestampsAvailable", supported);
        target.put("gpuPendingDiscarded", count);
        var rows = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            if (samples[i] + skipped[i] == 0) continue;
            rows.add(Map.of("section", names[i], "samples", samples[i], "skipped", skipped[i],
                    "meanCallUs", samples[i] == 0 ? 0 : nanos[i] / 1e3 / samples[i]));
        }
        target.put("gpuTime", rows);
        target.put("gpuScope", "Nested GL command stream intervals. Includes stalls, excludes deferred work submitted outside each interval. Do not sum.");
    }
}
