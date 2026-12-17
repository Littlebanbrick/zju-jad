package neuroflow.monitor;

import java.util.concurrent.atomic.AtomicInteger;

public final class PerformanceMonitor {

    private final AtomicInteger atomicActive = new AtomicInteger();
    private final AtomicInteger atomicFinished = new AtomicInteger();
    private final AtomicInteger atomicPeakActive = new AtomicInteger();

    private volatile int activeThreads;
    private volatile int finishedNodes;
    private volatile int peakActiveThreads;
    private volatile int peakMemoryMB;
    private volatile int totalNodes;
    private volatile int poolSize;

    public void begin(int totalNodes, int poolSize) {
        atomicActive.set(0);
        atomicFinished.set(0);
        atomicPeakActive.set(0);
        this.activeThreads = 0;
        this.finishedNodes = 0;
        this.peakActiveThreads = 0;
        this.peakMemoryMB = 0;
        this.totalNodes = totalNodes;
        this.poolSize = poolSize;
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
}
