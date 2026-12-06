package neuroflow.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ComputationalGraph {

    public record Edge(String from, String to) {}

    private final String graphId;
    private final String description;
    private final Map<String, Node> nodes;
    private final Map<String, List<String>> successors;
    private final Map<String, List<String>> predecessors;
    private final Map<String, Integer> inDegree;
    private final List<String> topologicalOrder;
    private final int edgeCount;

    public ComputationalGraph(
        String graphId, 
        String description, 
        List<Node> nodeList, 
        List<Edge> edgeList
    ) {
        if (graphId == null || graphId.isBlank()) {
            throw new IllegalArgumentException("graph_id must not be blank");
        }
        if (nodeList == null || nodeList.isEmpty()) {
            throw new IllegalArgumentException("graph must contain at least one node");
        }
        // edgeList 可以为空

        Map<String, Node> nodeMap = new LinkedHashMap<>();
        for (Node node : nodeList) {
            if (node == null) {
                throw new IllegalArgumentException("node must not be null");
            }
            if (nodeMap.putIfAbsent(node.id(), node) != null) {
                throw new IllegalArgumentException("duplicate node id: " + node.id());
            }
        }

        // outgoing 和 incoming: 临时变量; 分别记录节点的后继和前驱
        //      1. 用 Set 去重
        //      2. CG 是 final 类, 必须一次赋值
        Map<String, Set<String>> outgoing = new LinkedHashMap<>();
        Map<String, Set<String>> incoming = new LinkedHashMap<>();
        for (String id : nodeMap.keySet()) {
            outgoing.put(id, new LinkedHashSet<>());
            incoming.put(id, new LinkedHashSet<>());
        }

        if (edgeList != null) {
            for (Edge edge : edgeList) {
                if (edge == null || edge.from() == null || edge.to() == null) {
                    throw new IllegalArgumentException("edge must have both endpoints");
                }
                if (!nodeMap.containsKey(edge.from()) || !nodeMap.containsKey(edge.to())) {
                    throw new IllegalArgumentException(
                            "edge references unknown node: " + edge.from() + " -> " + edge.to());
                }
                outgoing.get(edge.from()).add(edge.to());
                incoming.get(edge.to()).add(edge.from());
            }
        }

        Map<String, List<String>>   succView = new LinkedHashMap<>();
        Map<String, List<String>>   predView = new LinkedHashMap<>();
        Map<String, Integer>        degrView = new LinkedHashMap<>();
        int totalEdges = 0;
        for (String id : nodeMap.keySet()) {
            succView.put(id, List.copyOf(outgoing.get(id)));
            predView.put(id, List.copyOf(incoming.get(id)));
            degrView.put(id, incoming.get(id).size());
            totalEdges += outgoing.get(id).size();
        }

        this.graphId = graphId;
        this.description = description == null ? "" : description;
        // unmodifiableMap: 防止外部修改
        // .put() / .add() 会抛 UnsupportedOperationException
        this.nodes = Collections.unmodifiableMap(nodeMap);
        this.successors = Collections.unmodifiableMap(succView);
        this.predecessors = Collections.unmodifiableMap(predView);
        this.inDegree = Collections.unmodifiableMap(degrView);
        this.edgeCount = totalEdges;
        this.topologicalOrder = topologicalOrderOrThrow();
    }

    private List<String> topologicalOrderOrThrow() {
        Map<String, Integer> remaining = new LinkedHashMap<>(inDegree);
        Deque<String> ready = new ArrayDeque<>();
        for (Map.Entry<String, Integer> entry : remaining.entrySet()) {
            if (entry.getValue() == 0) {
                ready.addLast(entry.getKey());
            }
        }

        List<String> order = new ArrayList<>(nodes.size());
        while (!ready.isEmpty()) {
            String id = ready.removeFirst();
            order.add(id);
            for (String next : successors.get(id)) {
                if (remaining.merge(next, -1, Integer::sum) == 0) {
                    ready.addLast(next);
                }
            }
        }

        if (order.size() < nodes.size()) {
            List<String> stuck = new ArrayList<>();
            for (Map.Entry<String, Integer> entry : remaining.entrySet()) {
                if (entry.getValue() > 0) {
                    stuck.add(entry.getKey());
                }
            }
            throw new CycleDetectedException("graph '" + graphId + "' contains a cycle, involving " + stuck);
        }
        return List.copyOf(order);
    }

    public String graphId() {
        return graphId;
    }

    public String description() {
        return description;
    }

    public int nodeCount() {
        return nodes.size();
    }

    public int edgeCount() {
        return edgeCount;
    }

    public Collection<Node> nodes() {
        return nodes.values();
    }

    public Node node(String id) {
        Node node = nodes.get(id);
        if (node == null) {
            throw new IllegalArgumentException("unknown node: " + id);
        }
        return node;
    }

    public List<String> successors(String id) {
        List<String> next = successors.get(id);
        if (next == null) {
            throw new IllegalArgumentException("unknown node: " + id);
        }
        return next;
    }

    public List<String> predecessors(String id) {
        List<String> previous = predecessors.get(id);
        if (previous == null) {
            throw new IllegalArgumentException("unknown node: " + id);
        }
        return previous;
    }

    public int initialInDegree(String id) {
        Integer degree = inDegree.get(id);
        if (degree == null) {
            throw new IllegalArgumentException("unknown node: " + id);
        }
        return degree;
    }

    public List<String> roots() {
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                result.add(entry.getKey());
            }
        }
        return List.copyOf(result);
    }

    public List<String> sinks() {
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : successors.entrySet()) {
            if (entry.getValue().isEmpty()) {
                result.add(entry.getKey());
            }
        }
        return List.copyOf(result);
    }

    public List<String> topologicalOrder() {
        return topologicalOrder;
    }

    public Map<String, Long> criticalPathFromSink() {
        Map<String, Long> longest = new LinkedHashMap<>();
        for (int i = topologicalOrder.size() - 1; i >= 0; i--) {
            String id = topologicalOrder.get(i);
            long rest = 0;
            for (String next : successors.get(id)) {
                // 选择所有后继里面时间最长的那个
                rest = Math.max(rest, longest.get(next));
            }
            // 再加上自己的时间
            longest.put(id, nodes.get(id).computeTimeMs() + rest);
        }
        return Collections.unmodifiableMap(longest);
    }

    @Override
    public String toString() {
        return "ComputationalGraph[" + graphId + ", nodes=" + nodes.size()
                + ", edges=" + edgeCount + ", order=" + topologicalOrder + "]";
    }
}
