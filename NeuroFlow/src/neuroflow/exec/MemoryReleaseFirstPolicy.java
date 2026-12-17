package neuroflow.exec;

import neuroflow.graph.ComputationalGraph;

import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.PriorityBlockingQueue;

public final class MemoryReleaseFirstPolicy implements SchedulingPolicy {

    public static final String PRIORITY_FORMULA = "releasedOnStartBytes / (1 + criticalPathFromSinkMs)";

    private final ComputationalGraph graph;

    public MemoryReleaseFirstPolicy(ComputationalGraph graph) {
        this.graph = Objects.requireNonNull(graph, "graph");
    }

    @Override
    public String name() {
        return "mem-release";
    }

    @Override
    public BlockingQueue<String> createReadyQueue() {
        Map<String, Long> criticalPath = graph.criticalPathFromSink();
        Comparator<String> order = (left, right) -> {
            int byPriority = Double.compare(priority(right, criticalPath), priority(left, criticalPath));
            if (byPriority != 0) {
                return byPriority;
            }
            int byOutDegree = Integer.compare(graph.successors(right).size(), graph.successors(left).size());
            if (byOutDegree != 0) {
                return byOutDegree;
            }
            return left.compareTo(right);
        };
        return new PriorityBlockingQueue<>(Math.max(16, graph.nodeCount()), order);
    }

    public double priority(String nodeId, Map<String, Long> criticalPath) {
        long released = releasedOnStart(nodeId);
        long path = criticalPath.getOrDefault(nodeId, 0L);
        return (double) released / (1.0 + path);
    }

    private long releasedOnStart(String nodeId) {
        long bytes = 0;
        for (String previous : graph.predecessors(nodeId)) {
            if (graph.successors(previous).size() == 1) {
                bytes += graph.node(previous).outputBytes();
            }
        }
        return bytes;
    }
}
