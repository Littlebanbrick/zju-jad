package neuroflow.monitor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

public final class PerformanceMonitor {

    public static final long SAMPLE_INTERVAL_MS = 10;

    private final AtomicInteger atomicActive = new AtomicInteger();
    private final AtomicInteger atomicFinished = new AtomicInteger();
    private final AtomicInteger atomicPeakActive = new AtomicInteger();
    private final MemoryLedger ledger = new MemoryLedger();
    private final List<ParallelSample> samples = new ArrayList<>();
    private final boolean printSamples;

    private volatile int activeThreads;
    private volatile int finishedNodes;
    private volatile int peakActiveThreads;
    private volatile int peakMemoryMB;
    private volatile int totalNodes;
    private volatile int poolSize;
    private volatile boolean running;

    private long startNanos;
    private Thread monitorThread;

    public PerformanceMonitor() {
        this(true);
    }

    public PerformanceMonitor(boolean printSamples) {
        this.printSamples = printSamples;
    }

    public void begin(int totalNodes, int poolSize) {
        atomicActive.set(0);
        atomicFinished.set(0);
        atomicPeakActive.set(0);
        activeThreads = 0;
        finishedNodes = 0;
        peakActiveThreads = 0;
        peakMemoryMB = 0;
        this.totalNodes = totalNodes;
        this.poolSize = poolSize;
        ledger.reset();
        samples.clear();
        startNanos = System.nanoTime();
        running = true;

        Thread thread = new Thread(this::samplingLoop, "nf-monitor");
        thread.setDaemon(true);
        monitorThread = thread;
        thread.start();
    }

    public MonitorResult end() {
        running = false;
        Thread thread = monitorThread;
        monitorThread = null;
        if (thread != null) {
            try {
                thread.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        long activeSum = 0;
        int maxConcurrency = 0;
        for (ParallelSample sample : samples) {
            activeSum += sample.activeThreads();
            maxConcurrency = Math.max(maxConcurrency, sample.activeThreads());
        }
        double utilization = samples.isEmpty() || poolSize <= 0
                ? 0.0
                : activeSum * 100.0 / samples.size() / poolSize;

        return new MonitorResult(
                samples,
                peakMemoryMB,
                ledger.peakBytes(),
                maxConcurrency,
                String.format(Locale.ROOT, "%.2f%%", utilization),
                elapsedMs(),
                poolSize);
    }

    public void enter() {
        int active = atomicActive.incrementAndGet();
        activeThreads = active;
        peakActiveThreads = atomicPeakActive.accumulateAndGet(active, Math::max);
    }

    public void exit() {
        activeThreads = atomicActive.decrementAndGet();
    }

    public void finishNode() {
        finishedNodes = atomicFinished.incrementAndGet();
    }

    public void registerOutput(String nodeId, long bytes, int consumers) {
        ledger.registerOutput(nodeId, bytes, consumers);
    }

    public void consumeUpstream(String upstreamNodeId) {
        ledger.onConsume(upstreamNodeId);
    }

    public MemoryLedger ledger() {
        return ledger;
    }

    public int activeThreads() {
        return activeThreads;
    }

    public int finishedNodes() {
        return finishedNodes;
    }

    public int peakActiveThreads() {
        return peakActiveThreads;
    }

    public int peakMemoryMB() {
        return peakMemoryMB;
    }

    public int totalNodes() {
        return totalNodes;
    }

    public int poolSize() {
        return poolSize;
    }

    public static String formatLine(long timeMs, int active, int finished, int peakMemory) {
        return String.format(Locale.ROOT, "[time=%04dms] active=%d finished=%d peakMem=%dMB",
                timeMs, active, finished, peakMemory);
    }

    private void samplingLoop() {
        sample();
        while (running) {
            try {
                Thread.sleep(SAMPLE_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            sample();
            if (finishedNodes >= totalNodes) {
                break;
            }
        }
    }

    private void sample() {
        int active = activeThreads;
        int finished = finishedNodes;
        int memoryMB = (int) (ledger.peakBytes() >>> 20);
        if (memoryMB > peakMemoryMB) {
            peakMemoryMB = memoryMB;
        }
        long timeMs = elapsedMs();
        samples.add(new ParallelSample(timeMs, active, finished));
        if (printSamples) {
            System.out.println(formatLine(timeMs, active, finished, peakMemoryMB));
        }
    }

    public long elapsedMs() {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
