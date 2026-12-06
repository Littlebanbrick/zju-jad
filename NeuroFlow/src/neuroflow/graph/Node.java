package neuroflow.graph;

public record Node(
    String id,
    TaskType taskType,      // 计算任务的类型
    int[] outputDims,       // [行 * 列], 输出维度
    int computeTimeMs       // 计算时间
) {

    public Node {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("node id must not be blank");
        }
        if (taskType == null) {
            throw new IllegalArgumentException("task_type is missing: " + id);
        }
        if (outputDims == null || outputDims.length != 2) {
            throw new IllegalArgumentException("output_dims must contain exactly 2 values: " + id);
        }
        if (outputDims[0] <= 0 || outputDims[1] <= 0) {
            throw new IllegalArgumentException("output_dims must be positive: " + id);
        }
        if (computeTimeMs < 0) {
            throw new IllegalArgumentException("compute_time_ms must not be negative: " + id);
        }
        outputDims = outputDims.clone();
    }

    @Override
    public int[] outputDims() {
        return outputDims.clone();
    }

    public int outputElements() {
        return outputDims[0] * outputDims[1];
    }

    public long outputBytes() {
        return (long) outputElements() * Double.BYTES;
    }

    @Override
    public String toString() {
        return "Node[" + id + ", " + taskType + ", " + outputDims[0] + "x" + outputDims[1]
                + ", " + computeTimeMs + "ms]";
    }
}
