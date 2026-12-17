package neuroflow.exec;

import neuroflow.graph.ComputationalGraph;
import neuroflow.graph.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Future;

public final class NodeTaskFactory {

    private final Map<String, ? extends Future<double[]>> futures;
    private final Map<String, int[]> fusedParts;

    public NodeTaskFactory(Map<String, ? extends Future<double[]>> futures) {
        this(futures, Map.of());
    }

    public NodeTaskFactory(Map<String, ? extends Future<double[]>> futures, Map<String, int[]> fusedParts) {
        this.futures = Objects.requireNonNull(futures, "futures");
        this.fusedParts = fusedParts == null ? Map.of() : Map.copyOf(fusedParts);
    }

    public NodeTask create(Node node, ComputationalGraph graph) {
        if (node == null) {
            throw new IllegalArgumentException("node must not be null");
        }
        List<Future<double[]>> upstream = new ArrayList<>();
        for (String id : graph.predecessors(node.id())) {
            Future<double[]> future = futures.get(id);
            if (future == null) {
                throw new IllegalStateException("no future registered for upstream node '" + id + "'");
            }
            upstream.add(future);
        }
        return new NodeTask(node, upstream, fusedParts.get(node.id()));
    }
}
