package neuroflow.test;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neuroflow.Main;
import neuroflow.exec.FifoPolicy;
import neuroflow.exec.GraphExecutor;
import neuroflow.exec.MemoryReleaseFirstPolicy;
import neuroflow.exec.NodeTask;
import neuroflow.exec.NodeTaskFactory;
import neuroflow.exec.NodeTiming;
import neuroflow.graph.ComputationalGraph;
import neuroflow.graph.CycleDetectedException;
import neuroflow.graph.GraphLoader;
import neuroflow.graph.Node;
import neuroflow.graph.TaskType;
import neuroflow.io.DotWriter;
import neuroflow.io.ReportJson;
import neuroflow.io.ResultWriter;
import neuroflow.monitor.MemoryLedger;
import neuroflow.monitor.MonitorResult;
import neuroflow.monitor.ParallelSample;
import neuroflow.monitor.PerformanceMonitor;
import neuroflow.optimize.FusionResult;
import neuroflow.optimize.NodeFusionOptimizer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * NeuroFlow 自测。和 GameLib 工程一样，不引 JUnit：手写断言 + 计数 + 非零退出码。
 *
 * <p>运行：{@code ./test.sh}（等价于 {@code java -cp out:materials/gson-2.13.2.jar neuroflow.test.SelfTest}），
 * 必须在 NeuroFlow/ 目录下跑，因为真图是从 {@code materials/} 相对路径读的。
 *
 * <p>覆盖范围：M2（图建模 + 加载校验）、M3（任务封装 + 并发执行引擎）、
 * M4（采样监控 + 内存记账）、M5（结果持久化 + 命令行）、M6（两种图优化）。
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
        testNodeTask();
        testExecutor();
        testMonitor();
        testResultWriterAndMain();
        testOptimizations();
        testAbMode();
        testDotWriter();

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
    // §4 NodeTask：唯一允许调用 TaskSimulator 的地方
    // ==================================================================

    private static void testNodeTask() {
        section("§4 NodeTask");

        // 8x8 = 64 个元素、1ms，跑得快，不拖慢测试
        try {
            double[] out = new NodeTask(new Node("R", TaskType.RELU, new int[]{8, 8}, 1), List.of()).call();
            eq("普通节点输出元素数", 64, out.length);
        } catch (Exception e) {
            fail("普通节点执行失败: " + e);
        }

        // 上游 Future 必须真的被消费，而不是「声明了上游却没用」。
        // upstreamElements 记录的就是从 Future 里取出来的张量总元素数。
        CompletableFuture<double[]> upstreamA = new CompletableFuture<>();
        upstreamA.complete(new double[128 * 128]);
        NodeTask consumer = new NodeTask(
                new Node("B", TaskType.RELU, new int[]{128, 128}, 1), List.of(upstreamA));
        eq("执行前的 upstreamCount", 0, consumer.upstreamCount());
        try {
            consumer.call();
        } catch (Exception e) {
            fail("带上游的执行失败: " + e);
        }
        eq("执行后的 upstreamCount", 1, consumer.upstreamCount());
        eq("执行后的 upstreamElements", 16384L, consumer.upstreamElements());

        // 这张护栏最重要的作用：一旦调度顺序写错（上游还没完成就提交下游），
        // 必须立刻抛异常，而不是让 4 个工作线程全部阻塞在 get() 上把线程池憋死。
        NodeTask blocked = new NodeTask(
                new Node("C", TaskType.RELU, new int[]{8, 8}, 1), List.of(new CompletableFuture<>()));
        long before = System.nanoTime();
        throwsException("上游未完成时快速失败", IllegalStateException.class, blocked::call);
        long elapsedMs = (System.nanoTime() - before) / 1_000_000L;
        eq("失败是立刻发生而不是阻塞", true, elapsedMs < 500);

        CompletableFuture<double[]> nullFuture = new CompletableFuture<>();
        nullFuture.complete(null);
        throwsException("上游返回 null", IllegalStateException.class,
                new NodeTask(new Node("D", TaskType.ADD, new int[]{8, 8}, 1), List.of(nullFuture))::call);

        // 融合节点的两段耗时必须精确还原（原 add 的 ms + 原 relu 的 ms），
        // 不能从总耗时对半切，否则 A/B 对比就不再是同一个负载了
        throwsException("融合节点缺两段耗时", IllegalArgumentException.class,
                () -> new NodeTask(new Node("F", TaskType.FUSED_ADD_RELU, new int[]{8, 8}, 10), List.of(), null));
        throwsException("融合节点两段耗时之和不等于总耗时", IllegalArgumentException.class,
                () -> new NodeTask(new Node("F", TaskType.FUSED_ADD_RELU, new int[]{8, 8}, 10), List.of(),
                        new int[]{3, 3}));
        throwsException("融合节点两段耗时为负", IllegalArgumentException.class,
                () -> new NodeTask(new Node("F", TaskType.FUSED_ADD_RELU, new int[]{8, 8}, 10), List.of(),
                        new int[]{-1, 11}));
        throwsException("非融合节点不该带两段耗时", IllegalArgumentException.class,
                () -> new NodeTask(new Node("G", TaskType.ADD, new int[]{8, 8}, 10), List.of(),
                        new int[]{5, 5}));

        try {
            double[] fusedOut = new NodeTask(
                    new Node("F", TaskType.FUSED_ADD_RELU, new int[]{8, 8}, 10), List.of(),
                    new int[]{4, 6}).call();
            eq("融合节点输出元素数", 64, fusedOut.length);
        } catch (Exception e) {
            fail("融合节点执行失败: " + e);
        }

        // NodeTaskFactory：按图里的前驱列表装配上游 Future
        try {
            ComputationalGraph simple = LOADER.load(Path.of("materials/graph_simple.json"));

            // 缺上游 future 必须报错，而不是静默当成「没有上游」跑出一个假的依赖满足
            throwsException("缺少上游 future", IllegalStateException.class,
                    () -> new NodeTaskFactory(new HashMap<>()).create(simple.node("B"), simple));

            // 根节点没有前驱，用空 map 也能装配
            NodeTask rootTask = new NodeTaskFactory(new HashMap<>()).create(simple.node("A"), simple);
            eq("根节点的上游数", 0, rootTask.upstreamCount());

            Map<String, CompletableFuture<double[]>> futures = new HashMap<>();
            futures.put("A", new CompletableFuture<>());
            futures.get("A").complete(new double[128 * 128]);
            NodeTask assembled = new NodeTaskFactory(futures).create(simple.node("B"), simple);
            assembled.call();
            eq("工厂装配出的 B 消费了 A 的输出", 16384L, assembled.upstreamElements());

            // 汇点 D 有两个上游（B 和 C），装配顺序应跟图的 predecessors 一致
            futures.put("B", new CompletableFuture<>());
            futures.put("C", new CompletableFuture<>());
            futures.get("B").complete(new double[128 * 128]);
            futures.get("C").complete(new double[128 * 128]);
            NodeTask sinkTask = new NodeTaskFactory(futures).create(simple.node("D"), simple);
            sinkTask.call();
            eq("汇点 D 的上游数", 2, sinkTask.upstreamCount());
            eq("汇点 D 的上游元素总数", 32768L, sinkTask.upstreamElements());
        } catch (Exception e) {
            fail("NodeTaskFactory 装配失败: " + e);
        }
    }

    // ==================================================================
    // §5 GraphExecutor：动态拓扑调度 + Future 发布顺序
    // ==================================================================

    private static void testExecutor() {
        section("§5 GraphExecutor");

        // ---- graph_simple：A(100) → B(50),C(50) → D(30) ----
        // 关键路径 100+50+30 = 180ms；如果 B、C 是串行的，会是 230ms。
        // 时间戳比较是判断「依赖被遵守」和「真并发」最直接的办法。
        PerformanceMonitor monitor = new PerformanceMonitor(false);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            ComputationalGraph simple = LOADER.load(Path.of("materials/graph_simple.json"));
            GraphExecutor executor = new GraphExecutor(simple, pool, 4, monitor);

            long before = System.currentTimeMillis();
            Map<String, Future<double[]>> outputs = executor.execute();
            long elapsed = System.currentTimeMillis() - before;

            eq("返回的 future 个数", 4, outputs.size());
            eq("全部完成后 finishedNodes", 4, monitor.finishedNodes());
            eq("结束时 activeThreads 归零", 0, monitor.activeThreads());
            eq("graph_simple 峰值并发为 2", 2, monitor.peakActiveThreads());
            for (String id : List.of("A", "B", "C", "D")) {
                eq(id + " 的输出元素数", 16384, outputs.get(id).get().length);
            }

            Map<String, NodeTiming> timings = executor.timings();
            NodeTiming a = timings.get("A");
            NodeTiming b = timings.get("B");
            NodeTiming c = timings.get("C");
            NodeTiming d = timings.get("D");

            // 依赖被遵守：A 结束后才有 B、C
            eq("A 在 B 开始前结束", true, a.endTimeMs() <= b.startTimeMs());
            eq("A 在 C 开始前结束", true, a.endTimeMs() <= c.startTimeMs());
            // 真并发：B、C 的时间窗有重叠，而不是一个跑完另一个才开始
            eq("B 与 C 时间窗重叠", true,
                    b.startTimeMs() < c.endTimeMs() && c.startTimeMs() < b.endTimeMs());
            eq("D 在 B 和 C 都结束后才开始", true,
                    d.startTimeMs() >= Math.max(b.endTimeMs(), c.endTimeMs()));
            // 总耗时应该贴着关键路径 180ms，而不是串行的 230ms
            eq("总耗时接近关键路径而不是串行总和", true, elapsed >= 170 && elapsed < 250);

            // Future 真的被消费了：计数与元素数都对得上
            eq("A 没有上游", 0, a.upstreamCount());
            eq("B 消费 1 个上游", 1, b.upstreamCount());
            eq("B 消费上游元素数", 16384L, b.upstreamElements());
            eq("D 消费 2 个上游", 2, d.upstreamCount());
            eq("D 消费上游元素数", 32768L, d.upstreamElements());
            eq("A 记录的 output_size", 16384, a.outputSize());
            eq("A 的耗时约 100ms", true, a.durationMs() >= 90 && a.durationMs() < 200);

            // execute() 只允许调一次：第二次进来时入度表已经被改成全 0，跑不出正确结果
            throwsException("execute 只能调用一次", IllegalStateException.class, executor::execute);
        } catch (Exception e) {
            fail("graph_simple 执行失败: " + e);
        } finally {
            pool.shutdownNow();
        }

        // ---- graph_high_parallel：4 个独立根节点，必须真的同时跑 ----
        // 这是验收条款「采样日志至少出现一次 active=4」的地基：
        // 峰值并发如果到不了 4，后面怎么采样都采不到。
        PerformanceMonitor parallelMonitor = new PerformanceMonitor(false);
        ExecutorService parallelPool = Executors.newFixedThreadPool(4);
        try {
            ComputationalGraph parallel = LOADER.load(Path.of("materials/graph_high_parallel.json"));
            new GraphExecutor(parallel, parallelPool, 4, parallelMonitor).execute();
            eq("high_parallel 峰值并发为 4", 4, parallelMonitor.peakActiveThreads());
            eq("high_parallel 完成 5 个节点", 5, parallelMonitor.finishedNodes());
        } catch (Exception e) {
            fail("graph_high_parallel 执行失败: " + e);
        } finally {
            parallelPool.shutdownNow();
        }

        // ---- graph_linear：链式图峰值并发只能是 1 ----
        // 这条防的是「过度并行」：如果工作线程退出计数的时机晚于下游启动，
        // 链式图也会虚报并发 2，利用率就会算出来 > 100%。
        PerformanceMonitor linearMonitor = new PerformanceMonitor(false);
        ExecutorService linearPool = Executors.newFixedThreadPool(4);
        try {
            ComputationalGraph linear = LOADER.load(Path.of("materials/graph_linear.json"));
            new GraphExecutor(linear, linearPool, 4, linearMonitor).execute();
            eq("linear_chain 峰值并发为 1", 1, linearMonitor.peakActiveThreads());
            eq("linear_chain 完成 5 个节点", 5, linearMonitor.finishedNodes());
        } catch (Exception e) {
            fail("graph_linear 执行失败: " + e);
        } finally {
            linearPool.shutdownNow();
        }

        // ---- abort()：对应 CLI 的 exit 命令，必须让 execute() 提前返回而不是干等 ----
        PerformanceMonitor abortMonitor = new PerformanceMonitor(false);
        ExecutorService abortPool = Executors.newFixedThreadPool(4);
        try {
            ComputationalGraph linear = LOADER.load(Path.of("materials/graph_linear.json"));
            GraphExecutor executor = new GraphExecutor(linear, abortPool, 4, abortMonitor);
            // 用 delayedExecutor 而不是在测试里自写睡眠：src/ 里不该出现任何自写的等待/随机数，
            // 计算负载一律走官方 TaskSimulator（验收条款 V5）
            CompletableFuture.delayedExecutor(120, TimeUnit.MILLISECONDS).execute(executor::abort);

            long before = System.currentTimeMillis();
            executor.execute();
            long elapsed = System.currentTimeMillis() - before;

            // 完整跑完需要 360ms，中止后应远早于此
            eq("abort 后 execute 提前返回", true, elapsed < 320);
            eq("abort 后并非所有节点都完成", true, abortMonitor.finishedNodes() < 5);
            eq("abort 后 activeThreads 归零", 0, abortMonitor.activeThreads());
        } catch (Exception e) {
            fail("abort 用例失败: " + e);
        } finally {
            abortPool.shutdownNow();
        }
    }

    // ==================================================================
    // §6 监控：采样曲线、指标汇总、内存记账
    // ==================================================================

    private static void testMonitor() {
        section("§6 PerformanceMonitor");

        // ---- 控制台日志格式（验收条款 V14）----
        // 单独抽成 static formatLine 就是为了能在这里逐字符断言，
        // 不用去劫持 System.out 抓输出。
        eq("日志行格式", "[time=0231ms] active=3 finished=12 peakMem=128MB",
                PerformanceMonitor.formatLine(231, 3, 12, 128));
        eq("毫秒补零到四位", "[time=0000ms] active=0 finished=0 peakMem=0MB",
                PerformanceMonitor.formatLine(0, 0, 0, 0));
        eq("超过 999ms 自然变长", "[time=1234ms] active=1 finished=2 peakMem=3MB",
                PerformanceMonitor.formatLine(1234, 1, 2, 3));

        // ---- MemoryLedger：引用计数式的内存记账（验收条款 V16）----
        // 记账只看节点输出的数组字节数，不碰 Runtime，所以跟 -Xmx 无关。
        MemoryLedger ledger = new MemoryLedger();
        eq("空账本 liveBytes", 0L, ledger.liveBytes());

        // A 的输出 131072 字节，被 B、C 两个下游消费
        ledger.registerOutput("A", 131072L, 2);
        eq("A 上市后 liveBytes", 131072L, ledger.liveBytes());
        eq("A 上市后 peakBytes", 131072L, ledger.peakBytes());
        eq("在册的输出个数", 1, ledger.outstandingOutputs());

        // B 开始消费：A 还有 1 个消费者，不能释放
        ledger.onConsume("A");
        eq("还剩一个消费者时 liveBytes 不变", 131072L, ledger.liveBytes());

        // C 开始消费：A 的消费者归零，释放
        ledger.onConsume("A");
        eq("最后一个消费者走后 liveBytes 归零", 0L, ledger.liveBytes());
        eq("释放后从账本里移除", 0, ledger.outstandingOutputs());
        // peak 是单调不减的，释放之后不能倒退
        eq("peakBytes 不因释放而下降", 131072L, ledger.peakBytes());

        // 重复消费不应把 liveBytes 减成负数
        ledger.onConsume("A");
        eq("对已释放的输出再消费不影响 liveBytes", 0L, ledger.liveBytes());

        // 峰值记录：两个大输出同时存活时应超过单个
        ledger.reset();
        ledger.registerOutput("X", 1_048_576L, 1);
        ledger.registerOutput("Y", 1_048_576L, 1);
        eq("两个输出同时存活时的 peakBytes", 2_097_152L, ledger.peakBytes());

        // ---- 采样与指标汇总 ----
        PerformanceMonitor monitor = new PerformanceMonitor(false);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            ComputationalGraph simple = LOADER.load(Path.of("materials/graph_simple.json"));
            GraphExecutor executor = new GraphExecutor(simple, pool, 4, monitor);
            executor.execute();
            MonitorResult result = executor.metrics();

            eq("采样点数量足够（180ms / 10ms）", true, result.sampleCount() >= 8);
            eq("曲线由 0 开始", 0, result.samples().get(0).finishedNodes());
            eq("曲线最后一点已全部完成", 4,
                    result.samples().get(result.sampleCount() - 1).finishedNodes());
            eq("max_concurrency 等于观测到的峰值并发", 2, result.maxConcurrency());
            eq("max_concurrency 不超过线程池大小", true, result.maxConcurrency() <= 4);
            eq("利用率格式是两位小数的百分数字符串", true,
                    result.avgThreadUtilization().matches("\\d+\\.\\d{2}%"));
            eq("利用率不超过 100%", true,
                    Double.parseDouble(result.avgThreadUtilization().replace("%", "")) <= 100.0);
            eq("总耗时与执行时间一致的量级", true, result.totalTimeMs() >= 150 && result.totalTimeMs() < 300);

            // 内存峰值：4 个节点各 128*128*8 = 131072 字节，汇点 D 不产生待消费输出，
            // 所以 peak 应当落在 131072..393216 之间（>0 是重点，说明记账真的在走）
            eq("peakMemoryBytes 大于 0", true, result.peakMemoryBytes() > 0);
            eq("peakMemoryBytes 不超过三个非汇点输出之和", true,
                    result.peakMemoryBytes() <= 3 * 131072L);
            // 128*128*8 = 0.125MB，整数截断后就是 0 —— 跟 sample_report.json 里的 0 一致
            eq("peakMemoryMB 是整数截断结果", 0, result.peakMemoryMB());

            // 采样时间戳必须单调不减
            boolean monotonic = true;
            long previous = -1;
            for (ParallelSample sample : result.samples()) {
                if (sample.timestampMs() < previous) {
                    monotonic = false;
                    break;
                }
                previous = sample.timestampMs();
            }
            eq("采样时间戳单调不减", true, monotonic);
        } catch (Exception e) {
            fail("监控用例失败: " + e);
        } finally {
            pool.shutdownNow();
        }

        // ---- 验收条款 V15 的地基：峰值并发必须真的能到 4 ----
        PerformanceMonitor parallelMonitor = new PerformanceMonitor(false);
        ExecutorService parallelPool = Executors.newFixedThreadPool(4);
        try {
            ComputationalGraph parallel = LOADER.load(Path.of("materials/graph_high_parallel.json"));
            GraphExecutor executor = new GraphExecutor(parallel, parallelPool, 4, parallelMonitor);
            executor.execute();
            MonitorResult result = executor.metrics();
            eq("high_parallel max_concurrency 为 4", 4, result.maxConcurrency());
            eq("high_parallel 峰值并发计数也为 4", 4, parallelMonitor.peakActiveThreads());
            eq("high_parallel 利用率不超过 100%", true,
                    Double.parseDouble(result.avgThreadUtilization().replace("%", "")) <= 100.0);
        } catch (Exception e) {
            fail("high_parallel 监控用例失败: " + e);
        } finally {
            parallelPool.shutdownNow();
        }
    }

    // ==================================================================
    // §7 ResultWriter + Main：报告结构与命令行契约
    // ==================================================================

    private static void testResultWriterAndMain() {
        section("§7 ResultWriter + Main");

        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("neuroflow-report-test-");

            // ---- ResultWriter：写出的 JSON 必须和 sample_report.json 同结构 ----
            ComputationalGraph simple = LOADER.load(Path.of("materials/graph_simple.json"));
            PerformanceMonitor monitor = new PerformanceMonitor(false);
            ExecutorService pool = Executors.newFixedThreadPool(4);
            GraphExecutor executor = new GraphExecutor(simple, pool, 4, monitor);
            executor.execute();
            Path report = ResultWriter.write(tempDir, simple, executor.timings(),
                    executor.metrics(), executor.aborted());

            eq("报告文件已创建", true, Files.exists(report));
            eq("文件名是 <graph_id>_<时间戳>.json", true,
                    report.getFileName().toString().matches("simple_parallel_\\d{8}_\\d{6}_\\d{3}\\.json"));

            JsonObject root = JsonParser
                    .parseString(Files.readString(report, StandardCharsets.UTF_8))
                    .getAsJsonObject();

            eq("顶层 graph_id", "simple_parallel", root.get("graph_id").getAsString());
            eq("顶层 total_time_ms 大于 0", true, root.get("total_time_ms").getAsLong() > 0);

            JsonArray order = root.getAsJsonArray("execution_order");
            eq("execution_order 有 4 条", 4, order.size());
            for (String field : List.of("node_id", "start_time_ms", "end_time_ms", "duration_ms", "output_size")) {
                eq("execution_order 条目含 " + field, true,
                        order.get(0).getAsJsonObject().has(field));
            }
            JsonObject firstEntry = order.get(0).getAsJsonObject();
            eq("第一条是 A", "A", firstEntry.get("node_id").getAsString());
            eq("output_size 是元素个数", 16384, firstEntry.get("output_size").getAsInt());
            // start_time_ms 必须是绝对 epoch 毫秒，不能是相对时间
            eq("start_time_ms 是绝对 epoch 毫秒", true,
                    firstEntry.get("start_time_ms").getAsLong() > 1_600_000_000_000L);
            eq("duration_ms 等于 end 减 start", firstEntry.get("end_time_ms").getAsLong()
                    - firstEntry.get("start_time_ms").getAsLong(), firstEntry.get("duration_ms").getAsLong());

            JsonObject metrics = root.getAsJsonObject("performance_metrics");
            for (String field : List.of("peak_memory_mb", "max_concurrency",
                    "avg_thread_utilization", "parallelism_curve")) {
                eq("performance_metrics 含 " + field, true, metrics.has(field));
            }
            eq("max_concurrency 为 2", 2, metrics.get("max_concurrency").getAsInt());
            // 这一条最容易写错：样例里它是字符串 "30.88%"，不是数字
            eq("avg_thread_utilization 是字符串", true,
                    metrics.get("avg_thread_utilization").getAsJsonPrimitive().isString());
            eq("avg_thread_utilization 形如 NN.NN%", true,
                    metrics.get("avg_thread_utilization").getAsString().matches("\\d+\\.\\d{2}%"));

            JsonArray curve = metrics.getAsJsonArray("parallelism_curve");
            eq("parallelism_curve 非空", true, curve.size() > 0);
            for (String field : List.of("timestamp_ms", "active_threads", "finished_nodes")) {
                eq("曲线点含 " + field, true, curve.get(0).getAsJsonObject().has(field));
            }

            JsonObject extensions = root.getAsJsonObject("extensions");
            eq("extensions.peak_memory_bytes 大于 0", true,
                    extensions.get("peak_memory_bytes").getAsLong() > 0);
            eq("extensions.aborted 为 false", false, extensions.get("aborted").getAsBoolean());
            eq("extensions 记录了 JSON 库版本", "Gson 2.13.2",
                    extensions.getAsJsonObject("toolchain").get("json_library").getAsString());

            // ---- Main：退出码契约 ----
            Path cliDir = tempDir.resolve("cli");

            eq("Main 正常执行返回 0", 0, Main.run(new String[]{
                    "--graph", "materials/graph_simple.json",
                    "--reportDir", cliDir.toString(), "--quiet"}));
            eq("Main 写出恰好一份报告", 1, countJson(cliDir));

            eq("缺少 --graph 返回 2", 2, Main.run(new String[]{
                    "--reportDir", cliDir.toString()}));
            eq("缺少 --reportDir 返回 2", 2, Main.run(new String[]{
                    "--graph", "materials/graph_simple.json"}));
            eq("未知选项返回 2", 2, Main.run(new String[]{
                    "--graph", "materials/graph_simple.json",
                    "--reportDir", cliDir.toString(), "--nope"}));
            eq("图文件不存在返回 1", 1, Main.run(new String[]{
                    "--graph", "materials/no_such_graph.json",
                    "--reportDir", cliDir.toString(), "--quiet"}));

            // 带环的图：ERROR + 退出码 1，且不该留下报告
            Path cycleGraph = tempDir.resolve("bad_cycle.json");
            Files.writeString(cycleGraph, """
                    {"graph_id": "cycle",
                     "nodes": [
                       {"id": "A", "task_type": "add", "output_dims": [8, 8], "compute_time_ms": 1},
                       {"id": "B", "task_type": "add", "output_dims": [8, 8], "compute_time_ms": 1}],
                     "edges": [{"from": "A", "to": "B"}, {"from": "B", "to": "A"}]}
                    """, StandardCharsets.UTF_8);
            Path cycleDir = tempDir.resolve("cycle-out");
            eq("有环的图返回 1", 1, Main.run(new String[]{
                    "--graph", cycleGraph.toString(), "--reportDir", cycleDir.toString(), "--quiet"}));
            eq("有环的图不写报告", 0, countJson(cycleDir));

            // 报告目录被一个普通文件占住 -> 写不进去 -> 退出码 3
            Path blockedDir = tempDir.resolve("blocked");
            Files.writeString(blockedDir, "not a directory", StandardCharsets.UTF_8);
            eq("报告目录不可用时返回 3", 3, Main.run(new String[]{
                    "--graph", "materials/graph_simple.json",
                    "--reportDir", blockedDir.toString(), "--quiet"}));
        } catch (Exception e) {
            fail("ResultWriter / Main 用例失败: " + e);
        } finally {
            deleteTree(tempDir);
        }
    }

    private static int countJson(Path dir) throws IOException {
        if (dir == null || !Files.isDirectory(dir)) {
            return 0;
        }
        try (var stream = Files.list(dir)) {
            return (int) stream.filter(p -> p.getFileName().toString().endsWith(".json")).count();
        }
    }

    private static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 清理失败不影响测试结论
                }
            });
        } catch (IOException ignored) {
            // 同上
        }
    }

    // ==================================================================
    // §8 图优化：① 释放优先调度 ② 节点融合
    // ==================================================================

    private static void testOptimizations() {
        section("§8 图优化");

        // ---- ① MemoryReleaseFirstPolicy：优先级队列的排序（纯逻辑，不涉时间）----
        try {
            ComputationalGraph pressure = LOADER.load(Path.of("materials/graph_memory_pressure.json"));
            MemoryReleaseFirstPolicy policy = new MemoryReleaseFirstPolicy(pressure);
            Map<String, Long> critical = pressure.criticalPathFromSink();

            // REL_i 一旦开始就能把 BIG_i 那 8MB 还掉；BIG_i 自己的输出只进不出
            eq("REL 的优先级高于 BIG", true,
                    policy.priority("REL1", critical) > policy.priority("BIG1", critical));
            eq("BIG 的优先级为 0（它的启动不释放任何上游）", 0.0, policy.priority("BIG1", critical));
            eq("priority 公式里用了关键路径做分母", true,
                    policy.priority("REL1", critical) > 0.0);

            BlockingQueue<String> queue = policy.createReadyQueue();
            for (String id : List.of("BIG1", "BIG2", "SM1", "REL1", "REL2")) {
                queue.offer(id);
            }
            List<String> drained = new ArrayList<>();
            String next;
            while ((next = queue.poll()) != null) {
                drained.add(next);
            }
            eq("就绪队列把会释放内存的节点排到前面",
                    List.of("REL1", "REL2", "BIG1", "BIG2", "SM1"), drained);

            // 同样的输入必须给出同样的出队顺序，否则 A/B 对比就没有可比性
            BlockingQueue<String> again = policy.createReadyQueue();
            for (String id : List.of("REL2", "SM1", "BIG2", "REL1", "BIG1")) {
                again.offer(id);
            }
            List<String> drainedAgain = new ArrayList<>();
            while ((next = again.poll()) != null) {
                drainedAgain.add(next);
            }
            eq("插入顺序不同、出队顺序相同（确定性）", drained, drainedAgain);

            // FIFO 基线：插入顺序即出队顺序
            BlockingQueue<String> fifo = new FifoPolicy().createReadyQueue();
            for (String id : List.of("BIG1", "SM1", "REL1")) {
                fifo.offer(id);
            }
            eq("FIFO 基线按插入顺序出队", "BIG1", fifo.poll());
            eq("FIFO 策略名为 none", "none", new FifoPolicy().name());
        } catch (Exception e) {
            fail("调度策略用例失败: " + e);
        }

        // ---- ② NodeFusionOptimizer ----
        try {
            ComputationalGraph linear = LOADER.load(Path.of("materials/graph_linear.json"));
            FusionResult fusion = new NodeFusionOptimizer().optimize(linear);

            eq("linear_chain 5 个节点融合后剩 4 个", 4, fusion.graph().nodeCount());
            eq("融合确实发生了", true, fusion.applied());
            eq("只融合了一对", 1, fusion.merges().size());

            FusionResult.Merge merge = fusion.merges().get(0);
            eq("融合的是 C(add) + D(relu)", "C", merge.addNodeId());
            eq("融合的是 C(add) + D(relu) 的 relu 侧", "D", merge.reluNodeId());
            eq("融合节点 id", "fused:C+D", merge.fusedId());
            eq("两段耗时分别保留", List.of(60, 60),
                    List.of(fusion.fusedParts().get("fused:C+D")[0], fusion.fusedParts().get("fused:C+D")[1]));

            Node fusedNode = fusion.graph().node("fused:C+D");
            eq("融合节点类型", TaskType.FUSED_ADD_RELU, fusedNode.taskType());
            eq("融合节点耗时是两段之和", 120, fusedNode.computeTimeMs());
            eq("融合节点输出维度不变", 512 * 512, fusedNode.outputElements());

            // 图结构被正确改写：A -> B -> fused:C+D -> E
            eq("融合节点的前驱是 B", List.of("B"), fusion.graph().predecessors("fused:C+D"));
            eq("融合节点的后继是 E", List.of("E"), fusion.graph().successors("fused:C+D"));
            eq("B 的后继变成融合节点", List.of("fused:C+D"), fusion.graph().successors("B"));
            eq("E 的前驱变成融合节点", List.of("fused:C+D"), fusion.graph().predecessors("E"));
            eq("融合后仍是无环合法图", List.of("A", "B", "fused:C+D", "E"),
                    fusion.graph().topologicalOrder());
            eq("融合后边数少了一条", 3, fusion.graph().edgeCount());

            // 阈值：add/relu 各 60ms，阈值 100 时不该融合
            eq("阈值不足时不融合", 5,
                    new NodeFusionOptimizer(100).optimize(linear).graph().nodeCount());

            // 另外三张图没有 add->relu 的单链结构，不该被改动
            eq("graph_simple 不融合", 4,
                    new NodeFusionOptimizer().optimize(LOADER.load(Path.of("materials/graph_simple.json")))
                            .graph().nodeCount());
            eq("graph_complex 不融合", 7,
                    new NodeFusionOptimizer().optimize(LOADER.load(Path.of("materials/graph_complex.json")))
                            .graph().nodeCount());
            eq("graph_memory_pressure 不融合（add 接的是 add 和 relu 链）", 33,
                    new NodeFusionOptimizer()
                            .optimize(LOADER.load(Path.of("materials/graph_memory_pressure.json")))
                            .graph().nodeCount());

            // 融合后的图必须真的能跑：fusedParts 要传进 NodeTask，否则两段耗时对不上
            PerformanceMonitor monitor = new PerformanceMonitor(false);
            ExecutorService pool = Executors.newFixedThreadPool(4);
            try {
                GraphExecutor executor = new GraphExecutor(fusion.graph(), pool, 4, monitor,
                        new FifoPolicy(), fusion.fusedParts());
                Map<String, Future<double[]>> outputs = executor.execute();
                eq("融合图执行后仍有 4 个输出", 4, outputs.size());
                eq("融合节点输出元素数", 262144, outputs.get("fused:C+D").get().length);
                eq("融合图全部节点完成", 4, monitor.finishedNodes());
            } finally {
                pool.shutdownNow();
            }
        } catch (Exception e) {
            fail("节点融合用例失败: " + e);
        }

        // ---- 优化前后对比：策略① 应该压低内存峰值 ----
        // 这张图是专门造的：8 条「8MB 大张量」分支 + 一条小张量长链。
        // FIFO 会先把 8 个大张量都算出来（它们的消费者排在线程池队列后面），
        // 释放优先则让每个大张量的消费者插队，把峰值压到 4 个并发左右。
        try {
            ComputationalGraph pressure = LOADER.load(Path.of("materials/graph_memory_pressure.json"));

            PerformanceMonitor fifoMonitor = new PerformanceMonitor(false);
            ExecutorService fifoPool = Executors.newFixedThreadPool(4);
            long fifoPeak;
            long fifoTime;
            try {
                GraphExecutor executor = new GraphExecutor(pressure, fifoPool, 4, fifoMonitor);
                executor.execute();
                fifoPeak = executor.metrics().peakMemoryBytes();
                fifoTime = executor.metrics().totalTimeMs();
            } finally {
                fifoPool.shutdownNow();
            }

            PerformanceMonitor optMonitor = new PerformanceMonitor(false);
            ExecutorService optPool = Executors.newFixedThreadPool(4);
            long optPeak;
            long optTime;
            try {
                GraphExecutor executor = new GraphExecutor(pressure, optPool, 4, optMonitor,
                        new MemoryReleaseFirstPolicy(pressure), Map.of());
                executor.execute();
                optPeak = executor.metrics().peakMemoryBytes();
                optTime = executor.metrics().totalTimeMs();
            } finally {
                optPool.shutdownNow();
            }

            eq("释放优先不增加内存峰值（FIFO " + fifoPeak / 1048576 + "MB -> 优化 "
                    + optPeak / 1048576 + "MB）", true, optPeak <= fifoPeak);
            eq("优化后总耗时没有明显变差（FIFO " + fifoTime + "ms -> 优化 " + optTime + "ms）",
                    true, optTime <= fifoTime * 2 + 200);
            eq("两者都跑完了全部 33 个节点", 33, optMonitor.finishedNodes());
            eq("两者峰值并发都是 4", fifoMonitor.peakActiveThreads(), optMonitor.peakActiveThreads());
        } catch (Exception e) {
            fail("优化对比用例失败: " + e);
        }
    }

    // ==================================================================
    // §9 A/B 多轮统计
    // ==================================================================

    private static void testAbMode() {
        section("§9 A/B 多轮统计");

        // 统计算法本身：10 / 20 / 30 这组数手算就能核对
        ReportJson.Stats stats = ResultWriter.stats(List.of(10L, 20L, 30L));
        eq("mean", 20.0, stats.mean());
        eq("min", 10L, stats.min());
        eq("max", 30L, stats.max());
        eq("samples 保留原始值", List.of(10L, 20L, 30L), stats.samples());
        // 总体标准差 sqrt(((10-20)^2 + 0 + (30-20)^2) / 3) = sqrt(200/3)
        eq("std 是总体标准差", true, Math.abs(stats.std() - Math.sqrt(200.0 / 3.0)) < 1e-9);
        // 只有一轮时 std 应为 0，而不是 NaN（报告里 n=1 也得能写出来）
        eq("单样本 std 为 0", 0.0, ResultWriter.stats(List.of(42L)).std());
        eq("空输入不炸", 0.0, ResultWriter.stats(List.of()).mean());

        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("neuroflow-ab-test-");

            int code = Main.run(new String[]{
                    "--graph", "materials/graph_simple.json",
                    "--reportDir", tempDir.toString(),
                    "--ab", "--rounds", "1", "--quiet"});
            eq("--ab 正常返回 0", 0, code);
            eq("--ab 只写一份聚合报告（不是每轮一份）", 1, countJson(tempDir));

            Path abFile;
            try (var stream = Files.list(tempDir)) {
                abFile = stream.filter(p -> p.getFileName().toString().startsWith("ab_"))
                        .findFirst().orElse(null);
            }
            eq("聚合报告文件名以 ab_ 开头", true, abFile != null && abFile.getFileName().toString()
                    .matches("ab_simple_parallel_\\d{8}_\\d{6}_\\d{3}\\.json"));

            JsonObject root = JsonParser
                    .parseString(Files.readString(abFile, StandardCharsets.UTF_8)).getAsJsonObject();
            eq("graph_id", "simple_parallel", root.get("graph_id").getAsString());
            eq("rounds 记录在报告里", 1, root.get("rounds").getAsInt());
            eq("线程池大小", 4, root.get("pool_size").getAsInt());

            JsonArray modes = root.getAsJsonArray("modes");
            eq("4 种配置", 4, modes.size());
            List<String> modeNames = new ArrayList<>();
            for (int i = 0; i < modes.size(); i++) {
                modeNames.add(modes.get(i).getAsJsonObject().get("mode").getAsString());
            }
            eq("配置顺序固定（便于报告制表）",
                    List.of("none", "fusion", "mem-release", "both"), modeNames);

            JsonObject firstMode = modes.get(0).getAsJsonObject();
            for (String key : List.of("peak_memory_bytes", "total_time_ms", "max_concurrency")) {
                eq("配置含统计块 " + key, true, firstMode.has(key));
                JsonObject block = firstMode.getAsJsonObject(key);
                for (String field : List.of("mean", "std", "min", "max", "samples")) {
                    eq(key + " 含 " + field, true, block.has(field));
                }
            }
            eq("samples 长度等于轮数", 1,
                    firstMode.getAsJsonObject("total_time_ms").getAsJsonArray("samples").size());
            eq("graph_simple 每轮 4 个节点", 4, firstMode.get("node_count").getAsInt());
            eq("graph_simple 每轮 4 条边", 4, firstMode.get("edge_count").getAsInt());
            eq("max_concurrency 均值", 2.0,
                    firstMode.getAsJsonObject("max_concurrency").get("mean").getAsDouble());

            // --rounds 的参数校验
            eq("--rounds 0 返回 2", 2, Main.run(new String[]{
                    "--graph", "materials/graph_simple.json",
                    "--reportDir", tempDir.toString(), "--rounds", "0"}));
            eq("--rounds 非数字返回 2", 2, Main.run(new String[]{
                    "--graph", "materials/graph_simple.json",
                    "--reportDir", tempDir.toString(), "--rounds", "abc"}));
            eq("--rounds 缺值返回 2", 2, Main.run(new String[]{
                    "--graph", "materials/graph_simple.json",
                    "--reportDir", tempDir.toString(), "--rounds"}));
        } catch (Exception e) {
            fail("A/B 用例失败: " + e);
        } finally {
            deleteTree(tempDir);
        }
    }

    // ==================================================================
    // §10 DOT 可视化
    // ==================================================================

    private static void testDotWriter() {
        section("§10 DOT 可视化");

        try {
            ComputationalGraph simple = LOADER.load(Path.of("materials/graph_simple.json"));
            PerformanceMonitor monitor = new PerformanceMonitor(false);
            ExecutorService pool = Executors.newFixedThreadPool(4);
            Map<String, NodeTiming> timings;
            try {
                GraphExecutor executor = new GraphExecutor(simple, pool, 4, monitor);
                executor.execute();
                timings = executor.timings();
            } finally {
                pool.shutdownNow();
            }

            String dot = DotWriter.toDot(simple, timings);
            eq("是 digraph", true, dot.startsWith("digraph neuroflow {"));
            eq("从左到右排布", true, dot.contains("rankdir=LR"));
            eq("括号配平", true, dot.chars().filter(c -> c == '}').count() == 1);
            for (String id : List.of("A", "B", "C", "D")) {
                eq("声明了节点 " + id, true, dot.contains("\"" + id + "\" [label="));
            }
            eq("画出了 4 条边", 4L, dot.lines().filter(l -> l.contains(" -> ")).count());
            eq("边 A -> B 存在", true, dot.contains("\"A\" -> \"B\";"));

            // 节点标签带实测耗时 + 相对起点偏移；A 是第一个跑的，偏移必然是 0
            String nodeLineA = dot.lines().filter(l -> l.startsWith("  \"A\" [")).findFirst().orElse("");
            eq("A 的标签含实测耗时与时间偏移", true, nodeLineA.matches(".*[0-9]+ms  @\\+0ms.*"));
            eq("A 的耗时数值是真实测量值", true, Long.parseLong(
                    nodeLineA.replaceAll(".*?\\\\n([0-9]+)ms.*", "$1")) >= 90);

            // 融合节点要用虚线样式 + 紫色，一眼能和普通节点区分开
            ComputationalGraph linear = LOADER.load(Path.of("materials/graph_linear.json"));
            FusionResult fusion = new NodeFusionOptimizer().optimize(linear);
            String fusedDot = DotWriter.toDot(fusion.graph(), Map.of());
            eq("融合节点用虚线样式", true, fusedDot.contains("style=\"dashed,filled\""));
            eq("融合节点是紫色", true, fusedDot.contains("#ede9fe"));
            eq("没有实测耗时时回退到 compute_time_ms", true, fusedDot.contains("120ms"));
            eq("融合节点的边被改写", true, fusedDot.contains("\"B\" -> \"fused:C+D\";"));

            Path tempDir = null;
            try {
                tempDir = Files.createTempDirectory("neuroflow-dot-test-");
                Path written = DotWriter.write(tempDir, simple, timings);
                eq("dot 文件已创建", true, Files.exists(written));
                eq("dot 文件名以 graph_id 开头", true, written.getFileName().toString()
                        .matches("simple_parallel_\\d{8}_\\d{6}_\\d{3}\\.dot"));
                eq("写出的内容与 toDot 一致", dot,
                        Files.readString(written, StandardCharsets.UTF_8));
            } finally {
                deleteTree(tempDir);
            }
        } catch (Exception e) {
            fail("DOT 用例失败: " + e);
        }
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
