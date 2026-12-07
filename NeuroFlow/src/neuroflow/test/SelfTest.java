package neuroflow.test;

import neuroflow.graph.ComputationalGraph;
import neuroflow.graph.CycleDetectedException;
import neuroflow.graph.GraphLoader;
import neuroflow.graph.Node;
import neuroflow.graph.TaskType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * NeuroFlow 自测。和 GameLib 工程一样，不引 JUnit：手写断言 + 计数 + 非零退出码。
 *
 * <p>运行：{@code ./test.sh}（等价于 {@code java -cp out:materials/gson-2.13.2.jar neuroflow.test.SelfTest}），
 * 必须在 NeuroFlow/ 目录下跑，因为真图是从 {@code materials/} 相对路径读的。
 *
 * <p>覆盖范围目前是 M2（图建模 + 加载校验）。执行引擎、监控、优化在后续里程碑补。
 */
public final class SelfTest {

    private static final GraphLoader LOADER = new GraphLoader();

    private static int total;
    private static int failed;

    /** 用来给「应当抛异常」的用例包一层，因为 Runnable 不能抛受检异常。 */
    @FunctionalInterface
    private interface Body {
        void run() throws Exception;
    }

    public static void main(String[] args) throws Exception {
        if (!Files.isDirectory(Path.of("materials"))) {
            System.out.println("找不到 materials/ 目录，请在 NeuroFlow/ 下运行本测试");
            System.exit(1);
            return;
        }

        testRealGraphs();
        testBrokenGraphs();
        testNodeInvariants();

        System.out.println();
        System.out.println("总计 " + total + " 项断言，失败 " + failed + " 项");
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ==================================================================
    // §1 老师给的 4 张真图：确认解析结果和 JSON 里写的一致
    // ==================================================================

    private static void testRealGraphs() throws IOException {
        section("§1 真图加载");

        ComputationalGraph simple = LOADER.load(Path.of("materials/graph_simple.json"));
        eq("graph_simple graph_id", "simple_parallel", simple.graphId());
        eq("graph_simple 节点数", 4, simple.nodeCount());
        eq("graph_simple 边数", 4, simple.edgeCount());
        eq("graph_simple 拓扑序", List.of("A", "B", "C", "D"), simple.topologicalOrder());
        eq("graph_simple roots", List.of("A"), simple.roots());
        eq("graph_simple sinks", List.of("D"), simple.sinks());
        eq("graph_simple A 的后继", List.of("B", "C"), simple.successors("A"));
        eq("graph_simple D 的前驱", List.of("B", "C"), simple.predecessors("D"));
        eq("graph_simple D 入度", 2, simple.initialInDegree("D"));

        // 这三项决定了后面报告里的 output_size 和内存记账，是重点核对对象
        eq("graph_simple A 类型", TaskType.MATRIX_MULTIPLY, simple.node("A").taskType());
        eq("graph_simple A 输出元素数", 16384, simple.node("A").outputElements());
        eq("graph_simple A 输出字节数", 131072L, simple.node("A").outputBytes());
        eq("graph_simple A 模拟耗时", 100, simple.node("A").computeTimeMs());
        eq("graph_simple D 类型", TaskType.ADD, simple.node("D").taskType());
        eq("graph_simple description", "A->B,C->D", simple.description());

        ComputationalGraph linear = LOADER.load(Path.of("materials/graph_linear.json"));
        eq("linear_chain 节点数", 5, linear.nodeCount());
        eq("linear_chain 边数", 4, linear.edgeCount());
        eq("linear_chain 拓扑序", List.of("A", "B", "C", "D", "E"), linear.topologicalOrder());
        eq("linear_chain roots", List.of("A"), linear.roots());
        eq("linear_chain sinks", List.of("E"), linear.sinks());
        eq("linear_chain C 类型", TaskType.ADD, linear.node("C").taskType());
        eq("linear_chain E 类型", TaskType.SOFTMAX, linear.node("E").taskType());
        // 链式图的关键路径就是串行求和：100+60+60+60+80
        eq("linear_chain A 关键路径", 360L, linear.criticalPathFromSink().get("A"));

        ComputationalGraph parallel = LOADER.load(Path.of("materials/graph_high_parallel.json"));
        eq("high_parallel 节点数", 5, parallel.nodeCount());
        // 4 个入度为 0 的根节点，是后面「采样日志必须出现 active=4」的落脚点
        eq("high_parallel roots", List.of("A", "B", "C", "D"), parallel.roots());
        eq("high_parallel E 入度", 4, parallel.initialInDegree("E"));
        eq("high_parallel E 的前驱", List.of("A", "B", "C", "D"), parallel.predecessors("E"));
        eq("high_parallel sinks", List.of("E"), parallel.sinks());

        ComputationalGraph complex = LOADER.load(Path.of("materials/graph_complex.json"));
        eq("complex_dag 节点数", 7, complex.nodeCount());
        eq("complex_dag 边数", 8, complex.edgeCount());
        eq("complex_dag 拓扑序", List.of("A", "B", "C", "D", "E", "F", "G"), complex.topologicalOrder());
        eq("complex_dag E 入度", 2, complex.initialInDegree("E"));
        eq("complex_dag G 入度", 2, complex.initialInDegree("G"));
        eq("complex_dag G 是唯一汇点", List.of("G"), complex.sinks());
        // 关键路径是「理想无限并行」下的下界：A 80 + B/C/D 40 + E/F 50 + G 60
        // 注意不是求和 —— 求和会得到 350 左右，那是完全串行的数字
        eq("complex_dag A 关键路径", 230L, complex.criticalPathFromSink().get("A"));
        eq("complex_dag G 关键路径", 60L, complex.criticalPathFromSink().get("G"));

        // 顺手验一下真正的文件读取路径（parse 走的是字符串，这两处走的是 load）
        throwsException("读不存在的文件抛 IOException", IOException.class,
                () -> LOADER.load(Path.of("materials/no_such_graph.json")));
    }

    // ==================================================================
    // §2 坏图：每种坏法都必须被拦下，而且抛的异常类型要对
    // ==================================================================

    private static void testBrokenGraphs() {
        section("§2 坏图拦截");

        throwsException("重复节点 ID", IllegalArgumentException.class, () -> parse("""
                {"graph_id": "dup",
                 "nodes": [
                   {"id": "A", "task_type": "add", "output_dims": [8, 8], "compute_time_ms": 1},
                   {"id": "A", "task_type": "relu", "output_dims": [8, 8], "compute_time_ms": 1}],
                 "edges": []}
                """));

        throwsException("边指向不存在的节点", IllegalArgumentException.class, () -> parse("""
                {"graph_id": "dangling",
                 "nodes": [{"id": "A", "task_type": "add", "output_dims": [8, 8], "compute_time_ms": 1}],
                 "edges": [{"from": "A", "to": "Z"}]}
                """));

        throwsException("自环", CycleDetectedException.class, () -> parse("""
                {"graph_id": "self_loop",
                 "nodes": [{"id": "A", "task_type": "add", "output_dims": [8, 8], "compute_time_ms": 1}],
                 "edges": [{"from": "A", "to": "A"}]}
                """));

        // 环的异常消息里要能看出是哪些节点，方便用户定位
        throwsWithMessage("三节点环", CycleDetectedException.class, "[A, B, C]", () -> parse("""
                {"graph_id": "cycle",
                 "nodes": [
                   {"id": "A", "task_type": "add", "output_dims": [8, 8], "compute_time_ms": 1},
                   {"id": "B", "task_type": "add", "output_dims": [8, 8], "compute_time_ms": 1},
                   {"id": "C", "task_type": "add", "output_dims": [8, 8], "compute_time_ms": 1}],
                 "edges": [{"from": "A", "to": "B"}, {"from": "B", "to": "C"},
                           {"from": "C", "to": "A"}]}
                """));

        // 这条最容易漏：重复边如果不被去重，B 的初始入度会是 2，
        // 而完成时只会递减一次，于是 CountDownLatch 永远归不了零 -> 引擎挂死
        try {
            ComputationalGraph deduped = parse("""
                    {"graph_id": "dup_edge",
                     "nodes": [
                       {"id": "A", "task_type": "add", "output_dims": [8, 8], "compute_time_ms": 1},
                       {"id": "B", "task_type": "relu", "output_dims": [8, 8], "compute_time_ms": 1}],
                     "edges": [{"from": "A", "to": "B"}, {"from": "A", "to": "B"}]}
                    """);
            eq("重复边去重后边数", 1, deduped.edgeCount());
            eq("重复边去重后 B 入度", 1, deduped.initialInDegree("B"));
            eq("重复边去重后 B 前驱", List.of("A"), deduped.predecessors("B"));
        } catch (Exception e) {
            fail("重复边不应抛异常，实际抛了 " + e);
        }

        throwsException("缺 compute_time_ms", IllegalArgumentException.class, () -> parse("""
                {"graph_id": "no_ms",
                 "nodes": [{"id": "A", "task_type": "add", "output_dims": [8, 8]}],
                 "edges": []}
                """));

        throwsException("未知 task_type", IllegalArgumentException.class, () -> parse("""
                {"graph_id": "bad_type",
                 "nodes": [{"id": "A", "task_type": "conv2d", "output_dims": [8, 8], "compute_time_ms": 1}],
                 "edges": []}
                """));

        throwsException("缺 task_type", IllegalArgumentException.class, () -> parse("""
                {"graph_id": "no_type",
                 "nodes": [{"id": "A", "output_dims": [8, 8], "compute_time_ms": 1}],
                 "edges": []}
                """));

        throwsException("缺 graph_id", IllegalArgumentException.class, () -> parse("""
                {"nodes": [{"id": "A", "task_type": "add", "output_dims": [8, 8], "compute_time_ms": 1}],
                 "edges": []}
                """));

        throwsException("nodes 为空", IllegalArgumentException.class, () -> parse("""
                {"graph_id": "empty", "nodes": [], "edges": []}
                """));

        throwsException("坏 JSON", IllegalArgumentException.class, () -> parse("""
                {"graph_id": "broken", "nodes": [
                """));

        throwsException("空文件", IllegalArgumentException.class, () -> parse(""));

        // 顶层是数组而不是对象
        throwsException("顶层不是对象", IllegalArgumentException.class, () -> parse("[1, 2, 3]"));

        // task_type 大小写不敏感（JSON 里写小写，但大写也该能读）
        try {
            ComputationalGraph upper = parse("""
                    {"graph_id": "upper",
                     "nodes": [{"id": "A", "task_type": "SOFTMAX", "output_dims": [8, 8], "compute_time_ms": 1}],
                     "edges": []}
                    """);
            eq("task_type 大写也能读", TaskType.SOFTMAX, upper.node("A").taskType());
        } catch (Exception e) {
            fail("task_type 大写不应抛异常，实际抛了 " + e);
        }

        // 没有 edges 字段 = 单节点图，不该炸
        try {
            ComputationalGraph single = parse("""
                    {"graph_id": "single",
                     "nodes": [{"id": "A", "task_type": "relu", "output_dims": [4, 4], "compute_time_ms": 1}]}
                    """);
            eq("缺 edges 字段时视为无边", 0, single.edgeCount());
            eq("缺 edges 字段时该节点既是根也是汇", List.of("A"), single.roots());
            eq("缺 edges 字段时 sinks", List.of("A"), single.sinks());
        } catch (Exception e) {
            fail("缺 edges 字段不应抛异常，实际抛了 " + e);
        }

        // 真正的文件读取路径也要能跑通（不是只测 parse）
        try {
            Path temp = Files.createTempFile("neuroflow-self-test-", ".json");
            try {
                Files.writeString(temp, """
                        {"graph_id": "from_file",
                         "nodes": [
                           {"id": "X", "task_type": "add", "output_dims": [4, 4], "compute_time_ms": 5},
                           {"id": "Y", "task_type": "relu", "output_dims": [4, 4], "compute_time_ms": 5}],
                         "edges": [{"from": "X", "to": "Y"}]}
                        """, StandardCharsets.UTF_8);
                ComputationalGraph fromFile = LOADER.load(temp);
                eq("从临时文件加载 graph_id", "from_file", fromFile.graphId());
                eq("从临时文件加载节点数", 2, fromFile.nodeCount());
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (Exception e) {
            fail("从临时文件加载失败: " + e);
        }
    }

    // ==================================================================
    // §3 Node 自身的校验和不变性
    // ==================================================================

    private static void testNodeInvariants() {
        section("§3 Node 不变量");

        throwsException("空 id", IllegalArgumentException.class,
                () -> new Node(" ", TaskType.ADD, new int[]{8, 8}, 1));
        throwsException("null taskType", IllegalArgumentException.class,
                () -> new Node("A", null, new int[]{8, 8}, 1));
        throwsException("output_dims 只有 1 个元素", IllegalArgumentException.class,
                () -> new Node("A", TaskType.ADD, new int[]{8}, 1));
        throwsException("output_dims 有 3 个元素", IllegalArgumentException.class,
                () -> new Node("A", TaskType.ADD, new int[]{8, 8, 8}, 1));
        throwsException("output_dims 为 0", IllegalArgumentException.class,
                () -> new Node("A", TaskType.ADD, new int[]{8, 0}, 1));
        throwsException("output_dims 为负", IllegalArgumentException.class,
                () -> new Node("A", TaskType.ADD, new int[]{-8, 8}, 1));
        throwsException("compute_time_ms 为负", IllegalArgumentException.class,
                () -> new Node("A", TaskType.ADD, new int[]{8, 8}, -1));

        // 构造器的 clone：调用方后续改自己手里的数组，不能影响节点
        int[] dims = {128, 128};
        Node node = new Node("A", TaskType.MATRIX_MULTIPLY, dims, 100);
        dims[0] = 999;
        eq("构造器防御性拷贝", 128, node.outputDims()[0]);

        // 访问器的 clone：改返回值不能改到节点内部
        node.outputDims()[1] = 999;
        eq("访问器防御性拷贝", 128, node.outputDims()[1]);
        eq("outputElements 仍正确", 16384, node.outputElements());

        eq("普通节点类型", TaskType.MATRIX_MULTIPLY, node.taskType());
        eq("融合节点类型", TaskType.FUSED_ADD_RELU,
                new Node("f", TaskType.FUSED_ADD_RELU, new int[]{8, 8}, 1).taskType());

        // toString 要能打出维度，而不是 int[] 的哈希值
        eq("toString 可读", true, node.toString().contains("128x128"));
    }

    // ==================================================================
    // 断言工具
    // ==================================================================

    private static ComputationalGraph parse(String json) {
        return LOADER.parse(json, "<inline>");
    }

    private static void section(String title) {
        System.out.println();
        System.out.println("== " + title + " ==");
    }

    private static void eq(String name, Object expected, Object actual) {
        total++;
        if (Objects.equals(expected, actual)) {
            System.out.println("  PASS  " + name);
        } else {
            failed++;
            System.out.println("  FAIL  " + name);
            System.out.println("        期望: " + expected);
            System.out.println("        实际: " + actual);
        }
    }

    private static void fail(String message) {
        total++;
        failed++;
        System.out.println("  FAIL  " + message);
    }

    private static void throwsException(String name, Class<? extends Throwable> expected, Body body) {
        total++;
        try {
            body.run();
            failed++;
            System.out.println("  FAIL  " + name + " —— 没有抛异常");
        } catch (Throwable thrown) {
            if (expected.isInstance(thrown)) {
                System.out.println("  PASS  " + name + "  -> " + thrown.getMessage());
            } else {
                failed++;
                System.out.println("  FAIL  " + name);
                System.out.println("        期望 " + expected.getSimpleName()
                        + "，实际 " + thrown.getClass().getName() + ": " + thrown.getMessage());
            }
        }
    }

    private static void throwsWithMessage(String name, Class<? extends Throwable> expected,
                                          String fragment, Body body) {
        total++;
        try {
            body.run();
            failed++;
            System.out.println("  FAIL  " + name + " —— 没有抛异常");
        } catch (Throwable thrown) {
            String message = String.valueOf(thrown.getMessage());
            if (expected.isInstance(thrown) && message.contains(fragment)) {
                System.out.println("  PASS  " + name + "  -> " + message);
            } else {
                failed++;
                System.out.println("  FAIL  " + name);
                System.out.println("        期望 " + expected.getSimpleName() + " 且消息含 " + fragment);
                System.out.println("        实际 " + thrown.getClass().getName() + ": " + message);
            }
        }
    }
}
