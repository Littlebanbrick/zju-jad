package neuroflow.graph;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class GraphLoader {

    private static final Gson GSON = new GsonBuilder()
            .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
            .create();

    private record NodeDto(String id, String taskType, int[] outputDims, Integer computeTimeMs) {
    }

    private record EdgeDto(String from, String to) {
    }

    private record GraphDto(String graphId, String description, List<NodeDto> nodes, List<EdgeDto> edges) {
    }

    public ComputationalGraph load(String path) throws IOException {
        return load(Path.of(path));
    }

    public ComputationalGraph load(Path path) throws IOException {
        return parse(Files.readString(path, StandardCharsets.UTF_8), path.toString());
    }

    public ComputationalGraph parse(String json, String source) {
        GraphDto dto;
        try {
            dto = GSON.fromJson(json, GraphDto.class);
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("malformed JSON in " + source + ": " + e.getMessage(), e);
        }

        if (dto == null) {
            throw new IllegalArgumentException("graph file is empty: " + source);
        }
        if (dto.nodes() == null || dto.nodes().isEmpty()) {
            throw new IllegalArgumentException("graph has no nodes: " + source);
        }
        if (dto.graphId() == null || dto.graphId().isBlank()) {
            throw new IllegalArgumentException("graph_id is missing: " + source);
        }

        List<Node> nodes = new ArrayList<>(dto.nodes().size());
        for (NodeDto nodeDto : dto.nodes()) {
            nodes.add(toNode(nodeDto, source));
        }

        List<ComputationalGraph.Edge> edges = new ArrayList<>();
        if (dto.edges() != null) {
            for (EdgeDto edgeDto : dto.edges()) {
                if (edgeDto == null) {
                    throw new IllegalArgumentException("edges contains a null entry: " + source);
                }
                edges.add(new ComputationalGraph.Edge(edgeDto.from(), edgeDto.to()));
            }
        }

        return new ComputationalGraph(dto.graphId(), dto.description(), nodes, edges);
    }

    private static Node toNode(NodeDto dto, String source) {
        if (dto == null) {
            throw new IllegalArgumentException("nodes contains a null entry: " + source);
        }
        String id = dto.id();
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("node without id: " + source);
        }
        if (dto.taskType() == null || dto.taskType().isBlank()) {
            throw new IllegalArgumentException("node '" + id + "': task_type is missing");
        }

        TaskType taskType;
        try {
            taskType = TaskType.valueOf(dto.taskType().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "node '" + id + "': unknown task_type '" + dto.taskType() + "'", e);
        }

        if (dto.computeTimeMs() == null) {
            throw new IllegalArgumentException("node '" + id + "': compute_time_ms is missing");
        }

        return new Node(id, taskType, dto.outputDims(), dto.computeTimeMs());
    }
}
