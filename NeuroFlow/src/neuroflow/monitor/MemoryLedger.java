package neuroflow.monitor;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class MemoryLedger {

    private final AtomicLong liveBytes = new AtomicLong();
    private final AtomicLong peakBytes = new AtomicLong();
    private final ConcurrentHashMap<String, long[]> pending = new ConcurrentHashMap<>();

    public void registerOutput(String nodeId, long bytes, int consumers) {
        if (nodeId == null || bytes <= 0 || consumers <= 0) {
            return;
        }
        pending.put(nodeId, new long[]{bytes, consumers});
        long now = liveBytes.addAndGet(bytes);
        peakBytes.accumulateAndGet(now, Math::max);
    }

    public void onConsume(String upstreamId) {
        if (upstreamId == null) {
            return;
        }
        long[] released = {0};
        pending.computeIfPresent(upstreamId, (key, slot) -> {
            slot[1]--;
            if (slot[1] <= 0) {
                released[0] = slot[0];
                return null;
            }
            return slot;
        });
        if (released[0] > 0) {
            liveBytes.addAndGet(-released[0]);
        }
    }

    public long liveBytes() {
        return liveBytes.get();
    }

    public long peakBytes() {
        return peakBytes.get();
    }

    public int outstandingOutputs() {
        return pending.size();
    }

    public void reset() {
        liveBytes.set(0);
        peakBytes.set(0);
        pending.clear();
    }
}
