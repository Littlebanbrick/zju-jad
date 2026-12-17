package neuroflow.optimize;

import neuroflow.graph.ComputationalGraph;

import java.util.List;
import java.util.Map;

public record FusionResult(
        ComputationalGraph graph,
        Map<String, int[]> fusedParts,
        List<Merge> merges
) {

    public record Merge(String fusedId, String addNodeId, String reluNodeId, int addMs, int reluMs) {
    }

    public FusionResult {
        fusedParts = fusedParts == null ? Map.of() : Map.copyOf(fusedParts);
        merges = merges == null ? List.of() : List.copyOf(merges);
    }

    public boolean applied() {
        return !merges.isEmpty();
    }
}
