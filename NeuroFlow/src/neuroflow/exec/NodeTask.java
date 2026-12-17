package neuroflow.exec;

import neuroflow.graph.Node;
import neuroflow.graph.TaskType;
import simulator.TaskSimulator;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;

// Callable<V> 相比 Runnable:
//      1. 可以返回 V 类型的值而不仅仅是 void
//      2. 可以抛受检异常
public final class NodeTask implements Callable<double[]> {

    private final Node node;
    private final List<Future<double[]>> upstream;
    // 融合节点的原始耗时
    // 非融合节点该变量值取 null
    private final int[] fusedParts;

    // volatile: 保证可见性和禁止指令重排, 不保证原子性
    //      1. 可见性: 写立刻刷到主内存, 读也强制从主内存读, 不会读到线程缓存的旧值
    //      2. volatile 写之前的操作不会被排到写之后, volatile 读之后的操作不会被排到读之前
    private volatile int upstreamCount;
    private volatile long upstreamElements;

    public NodeTask(Node node, List<Future<double[]>> upstream) {
        this(node, upstream, null);
    }

    public NodeTask(Node node, List<Future<double[]>> upstream, int[] fusedParts) {
        if (node == null) {
            throw new IllegalArgumentException("node must not be null");
        }
        this.node = node;
        this.upstream = upstream == null ? List.of() : List.copyOf(upstream);
        this.fusedParts = validateFusedParts(node, fusedParts);
    }

    private static int[] validateFusedParts(Node node, int[] parts) {
        if (node.taskType() != TaskType.FUSED_ADD_RELU) {
            if (parts != null) {
                throw new IllegalArgumentException("only fused nodes take fused_parts: " + node.id());
            }
            return null;
        }
        if (parts == null || parts.length != 2) {
            throw new IllegalArgumentException("fused node needs [addMs, reluMs]: " + node.id());
        }
        if (parts[0] < 0 || parts[1] < 0) {
            throw new IllegalArgumentException("fused parts must not be negative: " + node.id());
        }
        if (parts[0] + parts[1] != node.computeTimeMs()) {
            throw new IllegalArgumentException("fused parts " + parts[0] + " + " + parts[1]
                    + " must equal compute_time_ms " + node.computeTimeMs() + ": " + node.id());
        }
        return parts.clone();
    }

    @Override
    public double[] call() throws Exception {
        int count = 0;
        long elements = 0;
        for (Future<double[]> future : upstream) {
            if (!future.isDone()) {
                throw new IllegalStateException("upstream of node '" + node.id()
                        + "' is not completed yet; submission order is broken");
            }
            double[] data = future.get();
            if (data == null) {
                throw new IllegalStateException("upstream of node '" + node.id() + "' returned null");
            }
            count++;
            elements += data.length;
        }
        upstreamCount = count;
        upstreamElements = elements;

        int[] dims = node.outputDims();
        int ms = node.computeTimeMs();
        return switch (node.taskType()) {
            case MATRIX_MULTIPLY -> TaskSimulator.matrixMultiply(dims, ms);
            case RELU -> TaskSimulator.relu(dims, ms);
            case ADD -> TaskSimulator.add(dims, ms);
            case SOFTMAX -> TaskSimulator.softmax(dims, ms);
            case FUSED_ADD_RELU -> fused(dims);
        };
    }

    private double[] fused(int[] dims) {
        TaskSimulator.add(dims, fusedParts[0]);
        return TaskSimulator.relu(dims, fusedParts[1]);
    }

    public Node node() {
        return node;
    }

    public int upstreamCount() {
        return upstreamCount;
    }

    public long upstreamElements() {
        return upstreamElements;
    }
}
