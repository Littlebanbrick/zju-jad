package neuroflow;

import neuroflow.cli.ConsoleReader;
import neuroflow.exec.FifoPolicy;
import neuroflow.exec.GraphExecutor;
import neuroflow.exec.MemoryReleaseFirstPolicy;
import neuroflow.exec.SchedulingPolicy;
import neuroflow.graph.ComputationalGraph;
import neuroflow.graph.CycleDetectedException;
import neuroflow.graph.GraphLoader;
import neuroflow.io.DotWriter;
import neuroflow.io.ReportJson;
import neuroflow.io.ResultWriter;
import neuroflow.monitor.MonitorResult;
import neuroflow.monitor.PerformanceMonitor;
import neuroflow.optimize.FusionResult;
import neuroflow.optimize.NodeFusionOptimizer;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.MalformedInputException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class Main {

    private static final int EXIT_OK = 0;
    private static final int EXIT_FAILURE = 1;
    private static final int EXIT_USAGE = 2;
    private static final int EXIT_REPORT = 3;
    private static final int POOL_SIZE = 4;
    private static final int DEFAULT_ROUNDS = 5;

    private static final String OPTIMIZE_NONE = "none";
    private static final String OPTIMIZE_FUSION = "fusion";
    private static final String OPTIMIZE_MEM_RELEASE = "mem-release";
    private static final String OPTIMIZE_BOTH = "both";
    private static final Set<String> OPTIMIZE_MODES =
            Set.of(OPTIMIZE_NONE, OPTIMIZE_FUSION, OPTIMIZE_MEM_RELEASE, OPTIMIZE_BOTH);

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(args));
    }

    public static int run(String[] argv) {
        Path graphPath = null;
        Path reportDir = null;
        String optimizeMode = OPTIMIZE_NONE;
        boolean quiet = false;
        boolean ab = false;
        boolean dot = false;
        int rounds = DEFAULT_ROUNDS;

        for (int i = 0; i < argv.length; i++) {
            switch (argv[i]) {
                case "--graph" -> {
                    if (i + 1 >= argv.length) {
                        return usage("--graph 缺少参数值");
                    }
                    graphPath = Path.of(argv[++i]);
                }
                case "--reportDir" -> {
                    if (i + 1 >= argv.length) {
                        return usage("--reportDir 缺少参数值");
                    }
                    reportDir = Path.of(argv[++i]);
                }
                case "--optimize" -> {
                    if (i + 1 >= argv.length) {
                        return usage("--optimize 缺少参数值");
                    }
                    optimizeMode = argv[++i];
                    if (!OPTIMIZE_MODES.contains(optimizeMode)) {
                        return usage("未知的优化模式: " + optimizeMode
                                + "（可用: none / fusion / mem-release / both）");
                    }
                }
                case "--ab" -> ab = true;
                case "--dot" -> dot = true;
                case "--rounds" -> {
                    if (i + 1 >= argv.length) {
                        return usage("--rounds 缺少参数值");
                    }
                    String value = argv[++i];
                    try {
                        rounds = Integer.parseInt(value);
                    } catch (NumberFormatException e) {
                        return usage("--rounds 需要正整数: " + value);
                    }
                    if (rounds <= 0) {
                        return usage("--rounds 需要正整数: " + value);
                    }
                }
                case "--quiet" -> quiet = true;
                case "--help", "-h" -> {
                    printUsage(System.out);
                    return EXIT_OK;
                }
                default -> {
                    return usage("未知选项: " + argv[i]);
                }
            }
        }

        if (graphPath == null) {
            return usage("缺少必需参数 --graph");
        }
        if (reportDir == null) {
            return usage("缺少必需参数 --reportDir");
        }

        ComputationalGraph graph;
        try {
            graph = new GraphLoader().load(graphPath);
        } catch (CycleDetectedException | IllegalArgumentException e) {
            System.err.println("ERROR: " + e.getMessage());
            return EXIT_FAILURE;
        } catch (IOException e) {
            System.err.println("ERROR: 无法读取图文件 " + graphPath + ": " + describe(e));
            return EXIT_FAILURE;
        }

        if (ab) {
            return runAb(graph, reportDir, rounds, quiet);
        }

        boolean fuse = OPTIMIZE_FUSION.equals(optimizeMode) || OPTIMIZE_BOTH.equals(optimizeMode);
        boolean memRelease = OPTIMIZE_MEM_RELEASE.equals(optimizeMode) || OPTIMIZE_BOTH.equals(optimizeMode);

        FusionResult fusion = null;
        ComputationalGraph effective = graph;
        if (fuse) {
            fusion = new NodeFusionOptimizer().optimize(graph);
            effective = fusion.graph();
        }

        PerformanceMonitor monitor = new PerformanceMonitor(!quiet);
        ExecutorService pool = Executors.newFixedThreadPool(POOL_SIZE);
        SchedulingPolicy policy = memRelease
                ? new MemoryReleaseFirstPolicy(effective)
                : new FifoPolicy();
        GraphExecutor executor = new GraphExecutor(effective, pool, POOL_SIZE, monitor, policy,
                fusion == null ? Map.of() : fusion.fusedParts());

        System.out.println("NeuroFlow: graph=" + graph.graphId()
                + " nodes=" + effective.nodeCount()
                + " edges=" + effective.edgeCount()
                + " pool=" + POOL_SIZE
                + " optimize=" + optimizeMode);

        ConsoleReader.start(executor, monitor);
        executor.execute();

        Throwable failure = executor.firstFailure();
        if (failure != null) {
            System.err.println("ERROR: 节点执行失败: " + failure);
        }

        MonitorResult metrics = executor.metrics();
        Path report;
        try {
            report = ResultWriter.write(reportDir, effective, executor.timings(), metrics,
                    executor.aborted(), describeOptimizations(graph, fusion, policy, memRelease));
        } catch (IOException e) {
            System.err.println("ERROR: 写报告失败: " + e.getMessage());
            return EXIT_REPORT;
        }

        if (dot) {
            try {
                Path dotPath = DotWriter.write(reportDir, effective, executor.timings());
                System.out.println("DOT: " + dotPath);
            } catch (IOException e) {
                System.err.println("ERROR: 写 DOT 失败: " + e.getMessage());
                return EXIT_REPORT;
            }
        }

        System.out.println("结果: 总耗时 " + metrics.totalTimeMs()
                + "ms, 最大并发 " + metrics.maxConcurrency()
                + ", 平均利用率 " + metrics.avgThreadUtilization()
                + ", 内存峰值 " + metrics.peakMemoryBytes() + " bytes (" + metrics.peakMemoryMB() + "MB)");
        System.out.println("报告: " + report);

        return failure == null ? EXIT_OK : EXIT_FAILURE;
    }

    private static int runAb(ComputationalGraph graph, Path reportDir, int rounds, boolean quiet) {
        List<ReportJson.ModeResult> modes = new ArrayList<>();

        for (String mode : List.of(OPTIMIZE_NONE, OPTIMIZE_FUSION, OPTIMIZE_MEM_RELEASE, OPTIMIZE_BOTH)) {
            boolean fuse = OPTIMIZE_FUSION.equals(mode) || OPTIMIZE_BOTH.equals(mode);
            boolean memRelease = OPTIMIZE_MEM_RELEASE.equals(mode) || OPTIMIZE_BOTH.equals(mode);

            FusionResult fusion = fuse ? new NodeFusionOptimizer().optimize(graph) : null;
            ComputationalGraph effective = fusion == null ? graph : fusion.graph();
            Map<String, int[]> fusedParts = fusion == null ? Map.of() : fusion.fusedParts();

            List<Long> peaks = new ArrayList<>();
            List<Long> times = new ArrayList<>();
            List<Long> concurrencies = new ArrayList<>();

            for (int round = 0; round < rounds; round++) {
                PerformanceMonitor monitor = new PerformanceMonitor(false);
                ExecutorService pool = Executors.newFixedThreadPool(POOL_SIZE);
                SchedulingPolicy policy = memRelease
                        ? new MemoryReleaseFirstPolicy(effective)
                        : new FifoPolicy();
                GraphExecutor executor = new GraphExecutor(effective, pool, POOL_SIZE, monitor,
                        policy, fusedParts);
                executor.execute();

                if (executor.firstFailure() != null) {
                    System.err.println("ERROR: 节点执行失败: " + executor.firstFailure());
                    return EXIT_FAILURE;
                }
                MonitorResult metrics = executor.metrics();
                peaks.add(metrics.peakMemoryBytes());
                times.add(metrics.totalTimeMs());
                concurrencies.add((long) metrics.maxConcurrency());
            }

            ReportJson.ModeResult result = new ReportJson.ModeResult(
                    mode,
                    effective.nodeCount(),
                    effective.edgeCount(),
                    ResultWriter.stats(peaks),
                    ResultWriter.stats(times),
                    ResultWriter.stats(concurrencies));
            modes.add(result);

            if (!quiet) {
                System.out.printf(Locale.ROOT,
                        "  %-12s 峰值内存 %8.1f ± %6.1f MB   总耗时 %8.1f ± %6.1f ms   最大并发 %.1f  节点数 %d%n",
                        mode,
                        result.peakMemoryBytes().mean() / 1048576.0,
                        result.peakMemoryBytes().std() / 1048576.0,
                        result.totalTimeMs().mean(),
                        result.totalTimeMs().std(),
                        result.maxConcurrency().mean(),
                        result.nodeCount());
            }
        }

        ReportJson.AbReport report = new ReportJson.AbReport(graph.graphId(), rounds, POOL_SIZE, modes);
        Path path;
        try {
            path = ResultWriter.writeAb(reportDir, report);
        } catch (IOException e) {
            System.err.println("ERROR: 写报告失败: " + e.getMessage());
            return EXIT_REPORT;
        }
        System.out.println("A/B 报告: " + path + "（" + modes.size() + " 种配置 × " + rounds + " 轮）");
        return EXIT_OK;
    }

    private static ReportJson.Optimizations describeOptimizations(ComputationalGraph input,
                                                                  FusionResult fusion,
                                                                  SchedulingPolicy policy,
                                                                  boolean memRelease) {
        ComputationalGraph effective = fusion == null ? input : fusion.graph();
        List<ReportJson.MergeInfo> merges = new ArrayList<>();
        if (fusion != null) {
            for (FusionResult.Merge merge : fusion.merges()) {
                merges.add(new ReportJson.MergeInfo(merge.fusedId(), merge.addNodeId(),
                        merge.reluNodeId(), merge.addMs(), merge.reluMs()));
            }
        }
        return new ReportJson.Optimizations(
                new ReportJson.NodeFusionInfo(fusion != null && fusion.applied(),
                        input.nodeCount(), effective.nodeCount(), merges),
                new ReportJson.MemoryReleaseFirstInfo(memRelease, policy.name(),
                        memRelease ? MemoryReleaseFirstPolicy.PRIORITY_FORMULA : ""));
    }

    private static String describe(IOException e) {
        if (e instanceof NoSuchFileException) {
            return "文件不存在";
        }
        if (e instanceof AccessDeniedException) {
            return "没有读取权限";
        }
        if (e instanceof MalformedInputException) {
            return "文件不是合法的 UTF-8 文本";
        }
        return e.toString();
    }

    private static int usage(String message) {
        System.err.println("ERROR: " + message);
        printUsage(System.err);
        return EXIT_USAGE;
    }

    private static void printUsage(PrintStream out) {
        out.println("用法: java -jar NeuroFlow.jar --graph <file> --reportDir <dir>"
                + " [--optimize none|fusion|mem-release|both] [--ab] [--rounds <n>] [--quiet] [--help]");
        out.println();
        out.println("  --graph <file>     计算图 JSON 文件（DAG 描述）");
        out.println("  --reportDir <dir>  报告输出目录，不存在时自动创建");
        out.println("  --optimize <mode>  图优化策略，默认 none");
        out.println("                     none        基线，不优化");
        out.println("                     fusion      节点融合（连续无分支的 add+relu 合并）");
        out.println("                     mem-release 释放内存优先调度");
        out.println("                     both        两者都启用");
        out.println("  --ab               A/B 多轮对比：对 4 种优化配置各跑 N 轮，写聚合报告");
        out.println("  --rounds <n>       A/B 的轮数，默认 5");
        out.println("  --dot              额外输出 Graphviz DOT 文件（执行顺序可视化）");
        out.println("  --quiet            不打印采样日志（曲线仍写入报告）");
        out.println("  --help             显示本帮助");
        out.println();
        out.println("交互命令: status 打印监控快照 / exit 优雅中止并写报告");
        out.println("退出码: 0 成功 / 1 加载或执行失败 / 2 参数错误 / 3 报告写入失败");
    }
}
