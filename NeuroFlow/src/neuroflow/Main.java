package neuroflow;

import neuroflow.cli.ConsoleReader;
import neuroflow.exec.GraphExecutor;
import neuroflow.graph.ComputationalGraph;
import neuroflow.graph.CycleDetectedException;
import neuroflow.graph.GraphLoader;
import neuroflow.io.ResultWriter;
import neuroflow.monitor.MonitorResult;
import neuroflow.monitor.PerformanceMonitor;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.MalformedInputException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class Main {

    private static final int EXIT_OK = 0;
    private static final int EXIT_FAILURE = 1;
    private static final int EXIT_USAGE = 2;
    private static final int EXIT_REPORT = 3;
    private static final int POOL_SIZE = 4;

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(args));
    }

    public static int run(String[] argv) {
        Path graphPath = null;
        Path reportDir = null;
        boolean quiet = false;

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

        PerformanceMonitor monitor = new PerformanceMonitor(!quiet);
        ExecutorService pool = Executors.newFixedThreadPool(POOL_SIZE);
        GraphExecutor executor = new GraphExecutor(graph, pool, POOL_SIZE, monitor);

        System.out.println("NeuroFlow: graph=" + graph.graphId()
                + " nodes=" + graph.nodeCount()
                + " edges=" + graph.edgeCount()
                + " pool=" + POOL_SIZE);

        ConsoleReader.start(executor, monitor);
        executor.execute();

        Throwable failure = executor.firstFailure();
        if (failure != null) {
            System.err.println("ERROR: 节点执行失败: " + failure);
        }

        MonitorResult metrics = executor.metrics();
        Path report;
        try {
            report = ResultWriter.write(reportDir, graph, executor.timings(), metrics, executor.aborted());
        } catch (IOException e) {
            System.err.println("ERROR: 写报告失败: " + e.getMessage());
            return EXIT_REPORT;
        }

        System.out.println("结果: 总耗时 " + metrics.totalTimeMs()
                + "ms, 最大并发 " + metrics.maxConcurrency()
                + ", 平均利用率 " + metrics.avgThreadUtilization()
                + ", 内存峰值 " + metrics.peakMemoryBytes() + " bytes (" + metrics.peakMemoryMB() + "MB)");
        System.out.println("报告: " + report);

        return failure == null ? EXIT_OK : EXIT_FAILURE;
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
        out.println("用法: java -jar NeuroFlow.jar --graph <file> --reportDir <dir> [--quiet] [--help]");
        out.println();
        out.println("  --graph <file>     计算图 JSON 文件（DAG 描述）");
        out.println("  --reportDir <dir>  报告输出目录，不存在时自动创建");
        out.println("  --quiet            不打印采样日志（曲线仍写入报告）");
        out.println("  --help             显示本帮助");
        out.println();
        out.println("交互命令: status 打印监控快照 / exit 优雅中止并写报告");
        out.println("退出码: 0 成功 / 1 加载或执行失败 / 2 参数错误 / 3 报告写入失败");
    }
}
