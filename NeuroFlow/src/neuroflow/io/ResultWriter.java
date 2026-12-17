package neuroflow.io;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import neuroflow.exec.NodeTiming;
import neuroflow.graph.ComputationalGraph;
import neuroflow.monitor.MonitorResult;
import neuroflow.monitor.ParallelSample;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class ResultWriter {

    public static final String JSON_LIBRARY = "Gson 2.13.2";

    private static final Gson GSON = new GsonBuilder()
            .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
            .setPrettyPrinting()
            .create();

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");

    private ResultWriter() {
    }

    public static Path write(Path reportDir, ComputationalGraph graph, Map<String, NodeTiming> timings,
                             MonitorResult metrics, boolean aborted) throws IOException {
        return write(reportDir, graph, timings, metrics, aborted, defaultOptimizations(graph));
    }

    public static Path write(Path reportDir, ComputationalGraph graph, Map<String, NodeTiming> timings,
                             MonitorResult metrics, boolean aborted,
                             ReportJson.Optimizations optimizations) throws IOException {
        if (reportDir == null) {
            throw new IllegalArgumentException("reportDir must not be null");
        }
        if (graph == null) {
            throw new IllegalArgumentException("graph must not be null");
        }
        if (metrics == null) {
            throw new IllegalArgumentException("metrics must not be null");
        }

        ReportJson.Report report = build(graph, timings == null ? Map.of() : timings, metrics, aborted,
                optimizations == null ? defaultOptimizations(graph) : optimizations);

        Files.createDirectories(reportDir);
        String fileName = graph.graphId() + "_" + LocalDateTime.now().format(STAMP) + ".json";
        Path target = reportDir.resolve(fileName);
        Files.writeString(target, GSON.toJson(report), StandardCharsets.UTF_8);
        return target;
    }

    public static Path writeAb(Path reportDir, ReportJson.AbReport report) throws IOException {
        if (reportDir == null) {
            throw new IllegalArgumentException("reportDir must not be null");
        }
        if (report == null) {
            throw new IllegalArgumentException("report must not be null");
        }
        Files.createDirectories(reportDir);
        String fileName = "ab_" + report.graphId() + "_" + LocalDateTime.now().format(STAMP) + ".json";
        Path target = reportDir.resolve(fileName);
        Files.writeString(target, GSON.toJson(report), StandardCharsets.UTF_8);
        return target;
    }

    public static ReportJson.Stats stats(List<Long> values) {
        if (values == null || values.isEmpty()) {
            return new ReportJson.Stats(0.0, 0.0, 0L, 0L, List.of());
        }
        long sum = 0;
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        for (long value : values) {
            sum += value;
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        double mean = (double) sum / values.size();
        double variance = 0.0;
        for (long value : values) {
            double delta = value - mean;
            variance += delta * delta;
        }
        variance /= values.size();
        return new ReportJson.Stats(mean, Math.sqrt(variance), min, max, List.copyOf(values));
    }

    public static ReportJson.Optimizations defaultOptimizations(ComputationalGraph graph) {
        return new ReportJson.Optimizations(
                new ReportJson.NodeFusionInfo(false, graph.nodeCount(), graph.nodeCount(), List.of()),
                new ReportJson.MemoryReleaseFirstInfo(false, "none", ""));
    }

    public static ReportJson.Report build(ComputationalGraph graph, Map<String, NodeTiming> timings,
                                          MonitorResult metrics, boolean aborted,
                                          ReportJson.Optimizations optimizations) {
        List<NodeTiming> ordered = new ArrayList<>(timings.values());
        ordered.sort(Comparator.comparingLong(NodeTiming::startTimeMs).thenComparing(NodeTiming::nodeId));

        List<ReportJson.NodeEntry> executionOrder = new ArrayList<>(ordered.size());
        for (NodeTiming timing : ordered) {
            executionOrder.add(new ReportJson.NodeEntry(
                    timing.nodeId(),
                    timing.startTimeMs(),
                    timing.endTimeMs(),
                    timing.durationMs(),
                    timing.outputSize()));
        }

        List<ReportJson.CurvePoint> curve = new ArrayList<>(metrics.sampleCount());
        for (ParallelSample sample : metrics.samples()) {
            curve.add(new ReportJson.CurvePoint(
                    sample.timestampMs(),
                    sample.activeThreads(),
                    sample.finishedNodes()));
        }

        ReportJson.PerformanceMetrics performanceMetrics = new ReportJson.PerformanceMetrics(
                metrics.peakMemoryMB(),
                metrics.maxConcurrency(),
                metrics.avgThreadUtilization(),
                curve);

        ReportJson.Toolchain toolchain = new ReportJson.Toolchain(
                JSON_LIBRARY,
                System.getProperty("java.version", "unknown"),
                System.getProperty("os.name", "unknown"));

        ReportJson.Extensions extensions = new ReportJson.Extensions(
                metrics.peakMemoryBytes(),
                metrics.poolSize(),
                graph.nodeCount(),
                graph.edgeCount(),
                metrics.sampleCount(),
                aborted,
                optimizations == null ? defaultOptimizations(graph) : optimizations,
                toolchain);

        return new ReportJson.Report(
                graph.graphId(),
                metrics.totalTimeMs(),
                executionOrder,
                performanceMetrics,
                extensions);
    }
}
