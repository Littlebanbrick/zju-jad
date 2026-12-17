package neuroflow.cli;

import neuroflow.exec.GraphExecutor;
import neuroflow.monitor.PerformanceMonitor;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class ConsoleReader {

    private ConsoleReader() {
    }

    public static void start(GraphExecutor executor, PerformanceMonitor monitor) {
        Thread thread = new Thread(() -> loop(executor, monitor), "nf-console");
        thread.setDaemon(true);
        thread.start();
    }

    public static String describeStatus(PerformanceMonitor monitor) {
        return String.format(Locale.ROOT,
                "[status] elapsed=%dms active=%d finished=%d/%d peakMem=%dMB maxConcurrent=%d",
                monitor.elapsedMs(),
                monitor.activeThreads(),
                monitor.finishedNodes(),
                monitor.totalNodes(),
                monitor.peakMemoryMB(),
                monitor.peakActiveThreads());
    }

    private static void loop(GraphExecutor executor, PerformanceMonitor monitor) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String command = line.trim().toLowerCase(Locale.ROOT);
                if (command.isEmpty()) {
                    continue;
                }
                switch (command) {
                    case "status" -> System.out.println(describeStatus(monitor));
                    case "exit", "quit" -> {
                        executor.abort();
                        return;
                    }
                    default -> System.out.println("未知命令: " + line.trim() + "（可用: status / exit）");
                }
            }
        } catch (IOException ignored) {
            // stdin 不可读时忽略：EOF 等价于「没有交互」，绝不能因此中止执行
        }
    }
}
