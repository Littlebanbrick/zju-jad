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
            Optimizations optimizations,
            Toolchain toolchain
    ) {
    }

    public record Optimizations(
            NodeFusionInfo nodeFusion,
            MemoryReleaseFirstInfo memoryReleaseFirst
    ) {
    }

    public record NodeFusionInfo(
            boolean applied,
            int nodesBefore,
            int nodesAfter,
            List<MergeInfo> merges
    ) {
    }

    public record MergeInfo(
            String fusedId,
            String addNodeId,
            String reluNodeId,
            int addMs,
            int reluMs
    ) {
    }

    public record MemoryReleaseFirstInfo(
            boolean applied,
            String policy,
            String priorityFormula
    ) {
    }

    public record Toolchain(
            String jsonLibrary,
            String javaVersion,
            String os
    ) {
    }

    public record AbReport(
            String graphId,
            int rounds,
            int poolSize,
            List<ModeResult> modes
    ) {
    }

    public record ModeResult(
            String mode,
            int nodeCount,
            int edgeCount,
            Stats peakMemoryBytes,
            Stats totalTimeMs,
            Stats maxConcurrency
    ) {
    }

    public record Stats(
            double mean,
            double std,
            long min,
            long max,
            List<Long> samples
    ) {
    }
}
