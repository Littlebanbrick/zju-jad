package neuroflow.exec;

public record NodeTiming(
        String nodeId,
        long startTimeMs,
        long endTimeMs,
        int outputSize,
        int upstreamCount,
        long upstreamElements
) {

    public NodeTiming {
        if (nodeId == null || nodeId.isBlank()) {
            throw new IllegalArgumentException("node id must not be blank");
        }
        if (endTimeMs < startTimeMs) {
            throw new IllegalArgumentException("end time before start time: " + nodeId);
        }
        if (outputSize < 0 || upstreamCount < 0 || upstreamElements < 0) {
            throw new IllegalArgumentException("sizes must not be negative: " + nodeId);
        }
    }

    public long durationMs() {
        return endTimeMs - startTimeMs;
    }
}
