package neuroflow.monitor;

import java.util.List;

public record MonitorResult(
        List<ParallelSample> samples,
        int peakMemoryMB,
        long peakMemoryBytes,
        int maxConcurrency,
        String avgThreadUtilization,
        long totalTimeMs,
        int poolSize
) {

    public MonitorResult {
        samples = samples == null ? List.of() : List.copyOf(samples);
    }

    public int sampleCount() {
        return samples.size();
    }
}
