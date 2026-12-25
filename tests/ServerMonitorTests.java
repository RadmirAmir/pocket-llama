import dev.pocketllama.core.MemoryPolicy;
import dev.pocketllama.core.ServerSignals;
import dev.pocketllama.core.ServerTiming;

import java.io.Reader;
import java.io.StringReader;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

public final class ServerMonitorTests {
    private static int checks;

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }

    private static ServerSignals parse(String text, boolean vulkan, int size) throws Exception {
        ServerSignals signals = new ServerSignals(vulkan);
        signals.drain(
                new StringReader(text) {
                    @Override
                    public int read(char[] data, int at, int n) throws java.io.IOException {
                        return super.read(data, at, Math.min(size, n));
                    }
                });
        return signals;
    }

    public static void main(String[] args) throws Exception {
        String fast = "Pocket Llama CPU: fast (FP16 + DOTPROD + I8MM)\r\n";
        String generic = "Pocket Llama CPU: generic (fast instructions unavailable)\n";
        String pid = "POCKET_LLAMA_PID=123\n";
        for (int segment : new int[] {1, 2, 3, 11, 53, 4096}) {
            ServerSignals fallback =
                    parse(fast + generic + pid + fast + "POCKET_LLAMA_PID=3322\n", false, segment);
            check(fallback.pid() == 123, "first valid PID only");
            check(
                    !fallback.fastCpu() && fallback.cpuProfile().equals("обычный"),
                    "exec fallback marker");
            String dot = "Pocket Llama CPU: fast (FP16 + DOTPROD)\n";
            check(parse(dot + pid, false, segment).fastCpu(), "DOTPROD fallback on SIGILL");
            check(!parse(dot + generic + pid, false, segment).fastCpu(), "missing DOTPROD worker");
            ServerSignals accelerated = parse(fast, false, segment);
            check(
                    accelerated.fastCpu() && accelerated.pid() == 0,
                    "SIGILL before the wrapper starts");
            ServerSignals failed =
                    parse(
                            "POCKET_LLAMA_PID=0\rPOCKET_LLAMA_PID=bad\rPOCKET_LLAMA_PID=1\n"
                                    + pid
                                    + "vkCreateComputePipeline",
                            true,
                            segment);
            check(failed.pipelineFailed() && failed.pid() == 123, "driver error at EOF");
            check(
                    !parse("compute pipeline creation failed", false, segment).pipelineFailed(),
                    "CPU not classified as Vulkan");
            check(
                    parse("compute pipeline creation failed\r", true, segment).pipelineFailed(),
                    "alternative driver error");
        }
        ServerSignals bounded = new ServerSignals(false);
        bounded.drain(
                new Reader() {
                    int remaining = 32 * 1024 * 1024;
                    final StringReader after = new StringReader("\n" + generic + pid);

                    @Override
                    public int read(char[] dst, int at, int size) throws java.io.IOException {
                        if (remaining <= 0) return after.read(dst, at, size);
                        int n = Math.min(remaining, size);
                        Arrays.fill(dst, at, at + n, 'x');
                        remaining -= n;
                        return n;
                    }

                    @Override
                    public void close() {}
                });
        check(
                bounded.pid() == 123 && bounded.cpuProfile().equals("обычный"),
                "drain long line then parse valid markers");
        check(
                MemoryPolicy.readRss(new StringReader("Name: test\nVmRSS:\t 16511 kB\n"))
                        == 16511 * 1024L,
                "RSS");
        for (String s :
                new String[] {
                    "",
                    "VmRSS: -3 kB",
                    "VmRSS: 100 bytes",
                    "VmRSS: 20kB",
                    "VmRSS: 12345678901234567890 kB",
                    "VmRSS: 9223372036854775807 kB",
                    "RssAnon: 21 kB"
                }) check(MemoryPolicy.readRss(new StringReader(s)) == -1, "unknown RSS " + s);
        ServerTiming t = new ServerTiming(1);
        int samples = 0;
        for (long now = 1; now <= 20001; now += 250) {
            if (t.sample(now)) samples++;
            long wait = t.waitMillis(now, false);
            check(wait > 0 && wait <= 2000, "positive bounded wait");
            if (now < 5000) check(wait <= 250, "early startup poll");
        }
        check(samples == 11, "fast polling must not multiply pressure samples");
        check(t.waitMillis(20001, true) == 2000, "ready state only waits for next pressure sample");
        check(!t.timedOut(600000) && t.timedOut(600001), "start deadline");
        long held = -1;
        int renewals = 0;
        for (long now = 0; now < TimeUnit.HOURS.toMillis(1); now += 2000) {
            if (ServerTiming.renew(now, held)) {
                held = now;
                renewals++;
            }
            if (held < 0 || now - held >= ServerTiming.WAKE_TIMEOUT)
                throw new AssertionError("wake expiry");
        }
        check(renewals == 5, "one hour of continuous monitoring");
        System.out.println("PASS " + checks + " signals, startup, RSS and wake schedule checks");
    }
}
