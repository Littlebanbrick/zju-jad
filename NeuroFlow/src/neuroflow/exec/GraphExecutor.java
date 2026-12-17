package neuroflow.exec;

import neuroflow.graph.ComputationalGraph;
import neuroflow.graph.Node;
import neuroflow.monitor.MonitorResult;
import neuroflow.monitor.PerformanceMonitor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class GraphExecutor {

    private static final long POLL_TIMEOUT_MS = 5;

    private final ComputationalGraph graph;
    private final ExecutorService pool;
    private final int poolSize;
    private final PerformanceMonitor monitor;

    private final ConcurrentHashMap<String, Integer> inDegree = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<double[]>> futures = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, NodeTiming> timings = new ConcurrentHashMap<>();
    private final BlockingQueue<String> ready;
    private final CountDownLatch done;
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicReference<Throwable> firstFailure = new AtomicReference<>();
    private final NodeTaskFactory taskFactory;
    private final SchedulingPolicy policy;
    private final Semaphore workerSlots;

    private volatile boolean abortRequested;
    private volatile MonitorResult metrics;
    private final AtomicBoolean abortSignal = new AtomicBoolean();

    public GraphExecutor(ComputationalGraph graph, ExecutorService pool, int poolSize,
                         PerformanceMonitor monitor) {
        this(graph, pool, poolSize, monitor, new FifoPolicy(), Map.of());
    }

    public GraphExecutor(ComputationalGraph graph, ExecutorService pool, int poolSize,
                         PerformanceMonitor monitor, SchedulingPolicy policy,
                         Map<String, int[]> fusedParts) {
        if (graph == null) {
            throw new IllegalArgumentException("graph must not be null");
        }
        if (poolSize <= 0) {
            throw new IllegalArgumentException("poolSize must be positive");
        }
        this.graph = graph;
        this.pool = Objects.requireNonNull(pool, "pool");
        this.poolSize = poolSize;
        this.monitor = Objects.requireNonNull(monitor, "monitor");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.ready = policy.createReadyQueue();
        this.workerSlots = new Semaphore(poolSize);
        this.taskFactory = new NodeTaskFactory(futures, fusedParts == null ? Map.of() : fusedParts);
        this.done = new CountDownLatch(graph.nodeCount());
        for (Node node : graph.nodes()) {
            inDegree.put(node.id(), graph.initialInDegree(node.id()));
        }
    }

    public SchedulingPolicy policy() {
        return policy;
    }

    public Map<String, Future<double[]>> execute() {
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("execute() may only be called once per GraphExecutor");
        }
        monitor.begin(graph.nodeCount(), poolSize);

        Thread scheduler = new Thread(this::schedulingLoop, "nf-scheduler");
        scheduler.setDaemon(true);
        scheduler.start();

        for (String root : graph.roots()) {
            ready.offer(root);
        }

        try {
            done.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            abort();
        }

        abortRequested = true;
        scheduler.interrupt();
        pool.shutdown();
        try {
            pool.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        metrics = monitor.end();

        Map<String, Future<double[]>> outputs = new LinkedHashMap<>();
        for (Node node : graph.nodes()) {
            CompletableFuture<double[]> future = futures.get(node.id());
            if (future != null) {
                outputs.put(node.id(), future);
            }
        }
        return Collections.unmodifiableMap(outputs);
    }

    public void abort() {
        abortSignal.set(true);
        abortRequested = true;
        pool.shutdownNow();
        for (CompletableFuture<double[]> future : futures.values()) {
            future.completeExceptionally(new CancellationException("execution aborted"));
        }
        while (done.getCount() > 0) {
            done.countDown();
        }
    }

    public Map<String, NodeTiming> timings() {
        return Map.copyOf(timings);
    }

    public Throwable firstFailure() {
        return firstFailure.get();
    }

    public MonitorResult metrics() {
        return metrics;
    }

    public boolean aborted() {
        return abortSignal.get();
    }

    private void schedulingLoop() {
        while (!abortRequested) {
            String id;
            try {
                id = ready.poll(POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (id == null) {
                if (done.getCount() == 0) {
                    return;
                }
                continue;
            }
            try {
                workerSlots.acquire();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            try {
                submit(id);
            } catch (Throwable t) {
                workerSlots.release();
                firstFailure.compareAndSet(null, t);
                done.countDown();
            }
        }
    }

    private void submit(String id) {
        Node node = graph.node(id);
        CompletableFuture<double[]> future = new CompletableFuture<>();
        futures.put(id, future);

        pool.execute(() -> {
            monitor.enter();
            long start = System.currentTimeMillis();
            double[] data = null;
            NodeTask task = null;
            Throwable failure = null;
            try {
                for (String previous : graph.predecessors(id)) {
                    monitor.consumeUpstream(previous);
                }
                task = taskFactory.create(node, graph);
                data = task.call();
                monitor.registerOutput(id, node.outputBytes(), graph.successors(id).size());
            } catch (Throwable t) {
                failure = t;
                firstFailure.compareAndSet(null, t);
            } finally {
                if (task != null) {
                    timings.put(id, new NodeTiming(id, start, System.currentTimeMillis(),
                            node.outputElements(), task.upstreamCount(), task.upstreamElements()));
                }
                monitor.exit();
                workerSlots.release();
            }
            if (failure == null) {
                future.complete(data);
            } else {
                future.completeExceptionally(failure);
            }
        });

        future.whenComplete((data, error) -> onNodeDone(id));
    }

    private void onNodeDone(String id) {
        monitor.finishNode();
        for (String next : graph.successors(id)) {
            Integer remaining = inDegree.compute(next, (key, value) -> value == null ? null : value - 1);
            if (remaining != null && remaining == 0) {
                ready.offer(next);
            }
        }
        done.countDown();
    }
}
