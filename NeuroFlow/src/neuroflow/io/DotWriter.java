package neuroflow.io;

import neuroflow.exec.NodeTiming;
import neuroflow.graph.ComputationalGraph;
import neuroflow.graph.Node;
import neuroflow.graph.TaskType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

public final class DotWriter {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");

    private static final String FONT = "Noto Sans Mono CJK SC";

    private DotWriter() {
    }

    public static Path write(Path reportDir, ComputationalGraph graph, Map<String, NodeTiming> timings)
            throws IOException {
        if (reportDir == null) {
            throw new IllegalArgumentException("reportDir must not be null");
        }
        if (graph == null) {
            throw new IllegalArgumentException("graph must not be null");
        }
        Files.createDirectories(reportDir);
        String fileName = graph.graphId() + "_" + LocalDateTime.now().format(STAMP) + ".dot";
        Path target = reportDir.resolve(fileName);
        Files.writeString(target, toDot(graph, timings), StandardCharsets.UTF_8);
        return target;
    }

    public static String toDot(ComputationalGraph graph, Map<String, NodeTiming> timings) {
        Map<String, NodeTiming> safe = timings == null ? Map.of() : timings;

        long earliest = Long.MAX_VALUE;
        for (NodeTiming timing : safe.values()) {
            earliest = Math.min(earliest, timing.startTimeMs());
        }

        StringBuilder out = new StringBuilder();
        out.append("digraph neuroflow {\n");
        out.append("  rankdir=LR;\n");
        out.append("  graph [fontname=\"").append(FONT).append("\", fontsize=12, labelloc=t,\n");
        out.append("         label=\"").append(escape(graph.graphId()))
                .append("   nodes=").append(graph.nodeCount())
                .append("   edges=").append(graph.edgeCount()).append("\"];\n");
        out.append("  node [shape=").append("box")
                .append(", style=\"rounded,filled\", fontname=\"").append(FONT).append("\", fontsize=10];\n");
        out.append("  edge [color=\"#555555\", arrowsize=0.7];\n\n");

        for (Node node : graph.nodes()) {
            NodeTiming timing = safe.get(node.id());
            boolean fused = node.taskType() == TaskType.FUSED_ADD_RELU;

            StringBuilder label = new StringBuilder();
            label.append(escape(node.id())).append("\\n").append(node.taskType());
            if (timing != null) {
                label.append("\\n").append(timing.durationMs()).append("ms");
                if (earliest != Long.MAX_VALUE) {
                    label.append("  @+").append(timing.startTimeMs() - earliest).append("ms");
                }
            } else {
                label.append("\\n").append(node.computeTimeMs()).append("ms");
            }

            out.append("  \"").append(escape(node.id())).append("\" [label=\"")
                    .append(label)
                    .append("\", fillcolor=\"").append(colour(node.taskType()))
                    .append("\", style=\"")
                    .append(fused ? "dashed,filled" : "rounded,filled")
                    .append("\"];\n");
        }

        out.append("\n");
        for (Node node : graph.nodes()) {
            for (String next : graph.successors(node.id())) {
                out.append("  \"").append(escape(node.id())).append("\" -> \"")
                        .append(escape(next)).append("\";\n");
            }
        }
        out.append("}\n");
        return out.toString();
    }

    private static String colour(TaskType type) {
        return switch (type) {
            case MATRIX_MULTIPLY -> "#dbeafe";
            case RELU -> "#dcfce7";
            case ADD -> "#fef9c3";
            case SOFTMAX -> "#fce7f3";
            case FUSED_ADD_RELU -> "#ede9fe";
        };
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
