package neuroflow.io;

import java.util.List;

public final class ReportJson {

    private ReportJson() {
    }

    public record Report(
            String graphId,
            long totalTimeMs,
            List<NodeEntry> executionOrder,
            PerformanceMetrics performanceMetrics,
            Extensions extensions
    ) {
    }

    public record NodeEntry(
            String nodeId,
            long startTimeMs,
            long endTimeMs,
            long durationMs,
            int outputSize
    ) {
    }

    public record PerformanceMetrics(
            int peakMemoryMb,
            int maxConcurrency,
            String avgThreadUtilization,
            List<CurvePoint> parallelismCurve
    ) {
    }

    public record CurvePoint(
            long timestampMs,
            int activeThreads,
            int finishedNodes
    ) {
    }

    public record Extensions(
            long peakMemoryBytes,
            int poolSize,
            int nodeCount,
            int edgeCount,
            int sampleCount,
            boolean aborted,
            Toolchain toolchain
    ) {
    }

    public record Toolchain(
            String jsonLibrary,
            String javaVersion,
            String os
    ) {
    }
}
