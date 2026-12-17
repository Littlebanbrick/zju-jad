package neuroflow.optimize;

import neuroflow.graph.ComputationalGraph;
import neuroflow.graph.Node;
import neuroflow.graph.TaskType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class NodeFusionOptimizer {

    public static final int DEFAULT_THRESHOLD_MS = 200;

    private final int thresholdMs;

    public NodeFusionOptimizer() {
        this(DEFAULT_THRESHOLD_MS);
    }

    public NodeFusionOptimizer(int thresholdMs) {
        if (thresholdMs < 0) {
            throw new IllegalArgumentException("threshold must not be negative");
        }
        this.thresholdMs = thresholdMs;
    }

    public FusionResult optimize(ComputationalGraph input) {
        Map<String, Node> nodes = new LinkedHashMap<>();
        Map<String, Set<String>> successors = new LinkedHashMap<>();
        Map<String, Set<String>> predecessors = new LinkedHashMap<>();
        for (Node node : input.nodes()) {
            nodes.put(node.id(), node);
            successors.put(node.id(), new LinkedHashSet<>());
            predecessors.put(node.id(), new LinkedHashSet<>());
        }
        for (Node node : input.nodes()) {
            for (String next : input.successors(node.id())) {
                successors.get(node.id()).add(next);
                predecessors.get(next).add(node.id());
            }
        }

        Map<String, int[]> fusedParts = new LinkedHashMap<>();
        List<FusionResult.Merge> merges = new ArrayList<>();

        boolean changed = true;
        int rounds = 0;
        while (changed && rounds++ < 64) {
            changed = false;
            for (String addId : new ArrayList<>(nodes.keySet())) {
                Node add = nodes.get(addId);
                if (add == null || add.taskType() != TaskType.ADD) {
                    continue;
                }
                if (successors.get(addId).size() != 1) {
                    continue;
                }
                String reluId = successors.get(addId).iterator().next();
                Node relu = nodes.get(reluId);
                if (relu == null || relu.taskType() != TaskType.RELU) {
                    continue;
                }
                if (predecessors.get(reluId).size() != 1) {
                    continue;
                }
                if (add.outputElements() != relu.outputElements()) {
                    continue;
                }
                if (add.computeTimeMs() + relu.computeTimeMs() > thresholdMs) {
                    continue;
                }

                String fusedId = "fused:" + addId + "+" + reluId;
                Node fused = new Node(fusedId, TaskType.FUSED_ADD_RELU, add.outputDims(),
                        add.computeTimeMs() + relu.computeTimeMs());
                fusedParts.put(fusedId, new int[]{add.computeTimeMs(), relu.computeTimeMs()});
                merges.add(new FusionResult.Merge(fusedId, addId, reluId,
                        add.computeTimeMs(), relu.computeTimeMs()));

                Set<String> newPredecessors = new LinkedHashSet<>(predecessors.get(addId));
                Set<String> newSuccessors = new LinkedHashSet<>(successors.get(reluId));

                nodes.remove(addId);
                nodes.remove(reluId);
                successors.remove(addId);
                successors.remove(reluId);
                predecessors.remove(addId);
                predecessors.remove(reluId);

                for (String previous : newPredecessors) {
                    successors.get(previous).remove(addId);
                    successors.get(previous).add(fusedId);
                }
                for (String next : newSuccessors) {
                    predecessors.get(next).remove(reluId);
                    predecessors.get(next).add(fusedId);
                }

                nodes.put(fusedId, fused);
                predecessors.put(fusedId, newPredecessors);
                successors.put(fusedId, newSuccessors);

                changed = true;
                break;
            }
        }

        List<ComputationalGraph.Edge> edges = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : successors.entrySet()) {
            for (String next : entry.getValue()) {
                edges.add(new ComputationalGraph.Edge(entry.getKey(), next));
            }
        }
        ComputationalGraph fused = new ComputationalGraph(input.graphId(), input.description(),
                new ArrayList<>(nodes.values()), edges);
        return new FusionResult(fused, fusedParts, merges);
    }
}
