package neuroflow.monitor;

public record ParallelSample(long timestampMs, int activeThreads, int finishedNodes) {

    public ParallelSample {
        if (timestampMs < 0) {
            throw new IllegalArgumentException("timestamp must not be negative");
        }
        if (activeThreads < 0) {
            throw new IllegalArgumentException("activeThreads must not be negative");
        }
        if (finishedNodes < 0) {
            throw new IllegalArgumentException("finishedNodes must not be negative");
        }
    }
}
