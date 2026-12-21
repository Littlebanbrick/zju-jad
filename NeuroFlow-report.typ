// 实验报告 Typst 源文件
// 编译：.tools/typst-x86_64-unknown-linux-musl/typst compile NeuroFlow-report.typ
// 图片：figures/*.png（由程序输出的 .dot 经 graphviz dot -Tpng 渲染）

// ===== 全局样式 =====

// 代码块：浅灰底、小字号、等宽字体
#show raw.where(block: true): set block(
  fill: luma(250),
  inset: 6pt,
  radius: 3pt,
)
// 模板原字体含 Windows 专有字体，本机没有；换成 Noto Sans Mono CJK SC 覆盖中文。
#show raw.where(block: true): set text(
  size: 9pt,
  font: ("Courier New", "Noto Sans Mono CJK SC"),
)
#show raw.where(block: false): set text(
  font: ("Courier New", "Noto Sans Mono CJK SC"),
)
#show raw.where(block: true): set par(leading: 1.15em)

// 表格：统一边框、字号与行距
#show table: set table(stroke: 0.2pt)
#show table.cell: set text(size: 12pt)
#show table.cell: set par(leading: 0.3em, spacing: 0.5em)
#show table.cell.where(y: 0): set block(above: 0.5em, below: 0.5em)

// 公式：块级公式加浅灰底、降字号；行内公式仅降字号
#show math.equation.where(block: true): set text(size: 12pt)
#show math.equation.where(block: true): it => block(
  fill: luma(245),
  inset: 8pt,
  radius: 3pt,
)[#it]
#show math.equation.where(block: false): set text(size: 12pt)

// 页面：A4、页码、页眉页脚
#set page(
  paper: "a4",
  margin: (left: 2.6cm, right: 2.6cm, top: 2.4cm, bottom: 2.8cm),
  numbering: "1",
  number-align: bottom + center,
  header: context [
    #text(size: 12pt, fill: gray.darken(25%))[ZJU JAD]
    #h(1fr)
    #text(size: 12pt, fill: gray.darken(25%))[#datetime.today().display("[month repr:short] [day], [year]")]
  ],
  footer: context align(center)[
    #text(size: 11pt, fill: gray.darken(50%))[#counter(page).display()]
  ],
)

// 正文：字体、字号、段落
#set text(
  font: ("Times New Roman", "Georgia", "Noto Serif CJK SC"),
  size: 14pt,
  lang: "en",
)
#set par(
  justify: true,
  first-line-indent: 0em,
  leading: 0.75em,
  spacing: 1em,
)

// 标题层级：一级标题自动从新页开始
#set heading(numbering: "1.")
#show heading.where(level: 1): it => [
  #v(0.9em)
  #text(size: 20pt, weight: "bold", it.body)
  #v(0.35em)
]
#show heading.where(level: 2): it => [
  #v(0.55em)
  #text(size: 15pt, weight: "semibold", it.body)
  #v(0.25em)
]
#show heading.where(level: 3): it => [
  #v(0.35em)
  #text(size: 13pt, weight: "semibold", it.body)
  #v(0.15em)
]

// 图表标题：模板里四行分开写会被当作空格，收成一行避免出现「表 1 : 」的多余空格
#show figure.caption: it => {
  set text(size: 10pt, fill: gray.darken(40%))
  [#it.supplement#context it.counter.display(it.numbering)#it.separator#it.body]
}

// ===== 封面 =====
#align(center + horizon)[
  #v(0%)
  #text(size: 34pt, weight: "bold")[
    大程二
  ]
  #v(0.4em)
  #text(size: 34pt, weight: "bold")[
    NeuroFlow - \ 分布式 AI 训练图优化引擎
  ]
  #image("icon_ZJU.png", width: 30%)
  #v(1.6em)
  #text(size: 20pt)[作者：王传宇 3250102681]
  #v(0.5em)
  #text(size: 20pt)[时间：2026-12-21]
]

#pagebreak()

// ===== 正文从此处开始 =====

= 一、需求与目标

== 1.1 问题

一张计算图包含数百万个节点，训练一次要跑数周。研究员提交的图往往存在冗余的连续小算子，并行度低、内存访问冲突。
NeuroFlow 需要实现四项功能：解析计算图并校验其合法性（节点 ID 唯一、边端点存在、无环）；
在固定的 4 线程池中按依赖关系并发执行节点；实时采样并行度与内存占用；通过图优化降低内存峰值。

本项目的实现完全离线，唯一的外部依赖是
`materials/gson-2.13.2.jar`。节点上的计算负载只能通过官方 `TaskSimulator` 产生，
工程里没有自写的 `Thread.sleep` 或随机数。

== 1.2 验收条款与实现的对应关系

#table(
  columns: (0.4fr, 3.1fr, 2.3fr),
  table.header([\#], [验收条款], [满足方式]),
  [V1], [输入 `*.json` DAG 描述文件], [`GraphLoader.load`],
  [V2], [节点 ID 唯一], [`GraphLoader` 抛 `IllegalArgumentException`],
  [V3], [边指向的节点存在], [`GraphLoader`、`ComputationalGraph`],
  [V4], [无环，抛 `CycleDetectedException`], [Kahn 拓扑排序，走不完即有环],
  [V5], [计算只调 `TaskSimulator.*`，禁止自写 sleep/随机数], [`NodeTask.call` 是唯一出口],
  [V6], [固定 4 线程池], [`Executors.newFixedThreadPool(4)`],
  [V7], [入度 0 立即 submit；完成回调减入度], [`GraphExecutor` 调度环],
  [V8], [`ConcurrentHashMap<String,Integer>` 入度 + `CountDownLatch`], [`GraphExecutor` 字段],
  [V9], [共享写无锁或 `java.util.concurrent` 原语], [全程无 `synchronized` 保护业务数据],
  [V10], [返回 `Map<String,Future<double[]>>`], [`GraphExecutor.execute()`],
  [V11], [`volatile int` 三个字段], [`PerformanceMonitor`],
  [V12], [采样周期 10 ms，禁止加锁], [采样循环内无锁],
  [V13], [监控线程独立], [daemon 线程 `nf-monitor`],
  [V14], [控制台格式 `[time=0231ms] ...`], [`PerformanceMonitor.formatLine`],
  [V15], [日志至少出现一次 `active=4`], [`high_parallel` 图共 13 帧],
  [V16], [peakMem 与 `-Xmx` 无关], [自建字节账本],
  [V17], [至少一种图优化], [释放优先调度 + 节点融合],
  [V18], [输出 `results/<graph_id>_<timestamp>.json`], [`ResultWriter`],
  [V19], [格式参考 `sample_report.json`], [逐字段对齐],
  [V20], [启动参数 `--graph` / `--reportDir`], [`Main`],
  [V21], [交互命令 `status` / `exit`], [`ConsoleReader`],
  [V22], [异常 → `ERROR: <msg>` + 非 0 退出码], [`Main` 退出码 0/1/2/3],
  [V23], [脚本自动跑 3 个图，无人工干预], [§9 的三条命令],
)

== 1.3 交付物

#table(
  columns: (1.5fr, 3.8fr),
  table.header([交付物], [说明]),
  [`src/neuroflow/*`], [完整源码，24 个文件：`cli` / `graph` / `exec` / `monitor` / `optimize` / `io` / `test`],
  [`NeuroFlow.jar`], [可执行 fat jar（内嵌 Gson，运行时只需 JRE）],
  [`results/`], [11 份 JSON 报告 + 2 份采样日志],
  [`build.sh` / `test.sh`], [编译打包 / 跑 273 项自测],
  [`materials/`], [4 张图、Gson、`TaskSimulator`， `graph_memory_pressure.json`],
  [`figures/`], [5 张执行顺序图（DOT 渲染）+ 5 份 `.dot` 源],
)

#pagebreak()

= 二、系统架构

== 2.1 包结构

```text
src/neuroflow/
├── Main.java      CLI entry point, the only System.exit
├── cli/           1 file   stdin thread: status / exit / EOF
├── graph/         5 files  graph model, JSON loading and validation
├── exec/          7 files  task wrapper and the concurrent scheduler
├── monitor/       4 files  counters, sampling thread and the memory ledger
├── optimize/      2 files  node fusion
├── io/            3 files  JSON report and Graphviz DOT output
└── test/          1 file   assertions
```

== 2.2 单一依赖方向

```
cli → exec → {graph, monitor, optimize}
io    → reads the output of exec / monitor / graph only
graph ← produced by GraphLoader; optimize depends on graph only
```

`exec` 不依赖 `io`：写报告是 `Main` 在执行结束后调用 `ResultWriter` 完成的。
由此 `GraphExecutor` 可以被自测单独驱动。测试里不需要碰任何文件系统。

== 2.3 数据模型与 JSON 格式

`Node` 是 record，构造器里做全部校验并 `clone()` 数组分量：

```java
public record Node(String id, TaskType taskType, int[] outputDims, int computeTimeMs) {
    public Node {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("node id must not be blank");
        if (outputDims == null || outputDims.length != 2)
            throw new IllegalArgumentException("output_dims must contain exactly 2 values: " + id);
        if (outputDims[0] <= 0 || outputDims[1] <= 0)
            throw new IllegalArgumentException("output_dims must be positive: " + id);
        outputDims = outputDims.clone();
    }
    @Override public int[] outputDims() { return outputDims.clone(); }
    public int  outputElements() { return outputDims[0] * outputDims[1]; }
    public long outputBytes()    { return (long) outputElements() * Double.BYTES; }
}
```

`outputElements()` / `outputBytes()` 需要区分：报告 JSON 的 `output_size` 要的是元素个数
（`128 × 128 = 16384`），内存账本要的是字节数（`16384 × 8 = 131072`）。

JSON 解析用`FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES`。DTO 也是 record（Gson 2.10 起原生支持），外层字段用 `Integer computeTimeMs`。

`ComputationalGraph` 是严格不可变的，并且不持有可变入度表：

```java
private final Map<String, Node> nodes;               // LinkedHashMap, keeps the JSON order
private final Map<String, List<String>> successors;  // read-only view
private final Map<String, List<String>> predecessors;
private final Map<String, Integer> inDegree;         // snapshot of the initial in-degrees
private final List<String> topologicalOrder;         // computed while loading
```

入度之所以只存快照，是因为多轮 A/B 要能重置状态：每一轮 `GraphExecutor` 自己持有一份
`ConcurrentHashMap<String,Integer>`，从快照复制而来。

#pagebreak()

= 三、核心设计决策

== 3.1 为什么必须有独立的调度线程

调度有两条路：完成回调里减入度、为 0 就直接 `pool.execute`；或者把新就绪的节点放进就绪队列，
由唯一的调度线程按策略出队提交。本项目采用后者，理由：

+ 优化①要求「优先执行释放内存多的节点」。
+ 提交点变成单线程，重复提交从原理上不可能发生。
+ 优化开关就是换一个 `SchedulingPolicy` 实现，业务代码零改动。

代价是多一个线程。对 4 线程池 + 百级节点来说，一次 `poll` 是微秒级，开销可忽略。

== 3.2 Future 的发布顺序：先 complete，再调度下游

需求要求下游通过 `Future.get()` 取上游数据，而线程池只有 4 个线程。如果某个 worker 阻塞在 `get()` 上等一个还没完成、且其任务还排在池队列里的上游，就会造成线程池饥饿死锁。解决办法是先发布值、后调度下游：

```java
pool.execute(() -> {
    monitor.enter();                       // counted inside the worker
    long start = System.currentTimeMillis();
    try {
        for (String previous : graph.predecessors(id)) monitor.consumeUpstream(previous);
        task = taskFactory.create(node, graph);
        data = task.call();
        monitor.registerOutput(id, node.outputBytes(), graph.successors(id).size());
    } catch (Throwable t) { ... }
    finally {
        monitor.exit();                    // leave the counter first (see 3.5)
        workerSlots.release();
    }
    if (failure == null) future.complete(data);            // then publish the value
    else future.completeExceptionally(failure);
});

future.whenComplete((data, error) -> onNodeDone(id));      // only then decrement in-degrees
```

节点 $v$ 被 `submit` 时，其所有前驱 $u$ 都满足 `futures.get(u).isDone()`：
根节点没有前驱，平凡成立；$v$ 只在入度降到 0 时入队，而入度递减发生在
`onNodeDone(u)` 内，该回调由 `cf_u.whenComplete` 触发，位于 `cf_u.complete()` 之后。于是 `NodeTask` 里每次 `get()` 都立即返回，线程池不会出现饥饿死锁。线程利用率的上限因此只由 DAG 的结构并行度决定，与调度实现无关。

同时工程里另加了一道检查，把潜在的挂死变成立即失败：

```java
if (!future.isDone()) {
    throw new IllegalStateException("upstream of node '" + node.id()
            + "' is not completed yet; submission order is broken");
}
```

理论上这行永远不会触发。一旦触发，它直接指出提交顺序有误，
不需要对着卡住的进程排查。

== 3.3 入度递减的原子性

`inDegree` 用 `ConcurrentHashMap<String,Integer>`，但递减不能写成 `get` + `put`：

```java
Integer remaining = inDegree.compute(next, (key, value) -> value == null ? null : value - 1);
if (remaining != null && remaining == 0) ready.offer(next);
```

如果写成两步，两个上游同时完成会丢一次递减，`CountDownLatch` 无法归零，进程挂死。

与之配套的是加载期的重复边去重：JSON 里 `A->B` 写两遍会让 B 的初始入度变成 2，
而完成时只会递减一次。`ComputationalGraph` 用 `LinkedHashSet` 存邻接关系，
去重后 `edgeCount` 也按去重后的条数算。

== 3.4 volatile 只提供可见性，不提供原子性

需求中要求了 `volatile int activeThreads / finishedNodes / peakMemoryMB`。但直接写

```java
volatile int finishedNodes;
finishedNodes++;          // not atomic!
```

是错的：`++` 是读-改-写三步，4 个 worker 交错执行会丢计数。其一会丢日志数字，
其二会导致采样线程等不到`finishedNodes == totalNodes`，进程不退出。

所以计数真相放在 `AtomicInteger` 里，`volatile` 字段只是对外可见的镜像：

```java
private final AtomicInteger atomicFinished = new AtomicInteger();
private volatile int finishedNodes;

public void finishNode() { finishedNodes = atomicFinished.incrementAndGet(); }
```

读方（采样线程、`status` 命令）只读 volatile 字段，无锁，读到的必然是某次已完成自增的完整值。

== 3.5 先退出计数，再发布值

上面 §3.2 的代码里 `monitor.exit()` 在 `future.complete()` 之前，这个顺序不能调换。
若把 `exit()` 写在 `complete()` 之后，`complete()` 会同步触发 `whenComplete`，把下游塞进就绪队列，
另一个 worker 随即执行 `enter()`，而上游的 `exit()` 尚未执行，链式图就会测出峰值并发 2，
与链式图并行度上限为 1 的事实矛盾。按现在的顺序，`linear_chain` 的峰值并发恒为 1。

== 3.6 内存记账不用 `Runtime`

需求明确要求 peakMem 与 `-Xmx` 无关。`Runtime.totalMemory()`
报的是堆的已提交/已用字节，直接随 `-Xmx` 与 GC 时机变化，违反要求。

所以自己记账：`MemoryLedger` 用两个 `AtomicLong`（live / peak）加上一个`ConcurrentHashMap<String, long[]>` 做引用计数。节点输出上市时按 `len × 8` 累加，等所有下游都开始消费后再减：

```java
public void registerOutput(String nodeId, long bytes, int consumers) {
    if (bytes <= 0 || consumers <= 0) return;              // sink output has no consumer
    pending.put(nodeId, new long[]{bytes, consumers});
    peakBytes.accumulateAndGet(liveBytes.addAndGet(bytes), Math::max);
}

public void onConsume(String upstreamId) {
    long[] released = {0};
    pending.computeIfPresent(upstreamId, (key, slot) -> {
        if (--slot[1] <= 0) { released[0] = slot[0]; return null; }
        return slot;
    });
    if (released[0] > 0) liveBytes.addAndGet(-released[0]);
}
```

`peakBytes` 单调不减（`accumulateAndGet(now, Math::max)`），所以释放时不用回头更改。语义在报告里说清楚：只算张量有效载荷 `len × 8` 字节，不算 `TaskSimulator` 的临时数组、对象头、`Future` 包装对象。

== 3.7 模拟器的签名决定了数据流是「假」的

`TaskSimulator` 四个方法的签名都是 `(int[] dims, int ms) -> double[]`，不接受上游，因此推测输入需求里「下游通过 `Future.get()` 获取输入数据」只能是同步屏障语义：`get()` 保证上游确实跑完，返回值不参与计算。

做法是让 Future 的使用可观测：`NodeTask` 记录从上游取到的张量元素总数，写进 `NodeTiming`，进而进报告：

```java
for (Future<double[]> future : upstream) {
    double[] data = future.get();
    count++;
    elements += data.length;       // → upstreamElements
}
```

`graph_simple` 上 B 报 16384、汇点 D 报 32768，自测就是靠这两个数字断言 Future 真的被消费了。这样，我们可以核对下游确实用过上游数据的事实。

#pagebreak()

= 四、图校验与加载

校验分工：格式问题在 `GraphLoader`（`graph_id` 是否空、`task_type` 是否认识、`compute_time_ms` 是否缺），结构问题在 `ComputationalGraph` 构造器（ID 重复、边端点不存在、有环、重复边去重）。这样不会有推导逻辑冲突。

环检测直接由拓扑排序承担，Kahn 走不完就等于有环：

```java
if (order.size() < nodes.size()) {
    List<String> stuck = new ArrayList<>();
    for (Map.Entry<String, Integer> entry : remaining.entrySet())
        if (entry.getValue() > 0) stuck.add(entry.getKey());
    throw new CycleDetectedException("graph '" + graphId + "' contains a cycle, involving " + stuck);
}
```

其中`stuck` 是环上节点与被环阻塞的下游节点的并集，不是最小环。

异常层次很浅：`CycleDetectedException extends RuntimeException`，
`GraphLoader` 的格式问题一律 `IllegalArgumentException`，文件读不到抛 `IOException`。
`Main` 顶层统一接住，打 `ERROR: <msg>` 到 stderr 并给出对应退出码。

#pagebreak()

= 五、并发执行引擎

一次执行分三段。

*初始化* `GraphExecutor` 把每个节点的初始入度从图复制进自己的 `ConcurrentHashMap`，
按节点数建 `CountDownLatch`，启动调度线程 `nf-scheduler`，然后把所有入度为 0 的根节点放进就绪队列。

*调度与执行* 调度线程从就绪队列取一个节点，等线程池出现空闲工作位之后才提交。提交时先为这个节点
建一个 `CompletableFuture` 记进共享表，再交给 `pool.execute` 运行它的 `NodeTask`。

工作线程先把活跃线程数加一，然后消费上游输出，这一步决定上游张量何时释放。接着调用
`task.call()` 取出张量并登记耗时，再退出计数、归还工作位。这些都做完之后它才 `complete()`
这个 future。顺序不能颠倒，因为 `complete()` 会同步触发 `whenComplete`，下游节点随即被调度。

`whenComplete` 负责剩下的收尾：完成节点数加一，对每个后继用 `compute` 把入度减一，
减到零的放进就绪队列，最后把 latch 减一。

*收尾* 主线程在 `done.await()` 上等到 latch 归零，随即停掉调度线程、`pool.shutdown()`
并 `awaitTermination`，最后调用 `monitor.end()` 停止采样。

\

另外四处实现取舍：

+ 调度线程用带超时的 `poll(5ms)` 取节点。`take()` 在最后一次取空后会永久阻塞，需要哨兵对象或 interrupt 才能退出。
+ `abort()` 为所有未完成的 future 补一个异常完成，并把 latch 强制压到 0，否则 `exit` 会让主线程一直等待。
+ `execute()` 收尾时 `pool.awaitTermination(2s)`，保证它返回时所有业务线程都已退出计数。
+ `execute()` 只能调用一次（`AtomicBoolean` 守卫），第二次进来时入度表已被改成全 0。

#pagebreak()

= 六、监控、采样与指标

== 6.1 采样线程

```java
private void samplingLoop() {
    sample();                                   // first frame at t≈0
    while (running) {
        try { Thread.sleep(SAMPLE_INTERVAL_MS); }
        catch (InterruptedException e) { break; }
        sample();
        if (finishedNodes >= totalNodes) break;  // stop once every node is done
}}
```

`SAMPLE_INTERVAL_MS = 10`。`Thread.sleep` 是采样线程的周期，它不在节点计算路径上，因此自写 sleep 。

控制台格式抽成一个 `static` 方法，这样自测能逐字符断言：

```java
public static String formatLine(long timeMs, int active, int finished, int peakMemory) {
    return String.format(Locale.ROOT, "[time=%04dms] active=%d finished=%d peakMem=%dMB", timeMs, active, finished, peakMemory);}
```

注意：格式串必须是 `%04d`。`Locale.ROOT` 也是必需的。

== 6.2 指标的定义

`avg_thread_utilization` 的定义可由 `sample_report.json` 反推。样例的 17 个采样点里，
`active_threads` 之和为 `21`，除以帧数与线程池大小 4 得 `0.3088`，
与样例一致。记采样帧数为 $N$、线程池大小为 $P$：

$ "avg_thread_utilization" = 1/(N P) sum_(t=1)^N "active_threads"(t) times 100% $

分母取线程池大小 $P$，与观测到的最大并发无关。`max_concurrency`
则是采样点里 `active_threads` 的最大值——与样例里 `max_concurrency: 2`、
且 B、C 的时间窗重叠这两点都自洽。

`peak_memory_mb` 是整数截断。为保留精度，真正的字节数放在报告的 `extensions.peak_memory_bytes` 里。

#pagebreak()

= 七、图优化

== 7.1 策略① 释放内存优先调度

就绪队列由策略决定（`SchedulingPolicy.createReadyQueue()`），优先级为

$ "priority"(n) = ("releasedOnStartBytes"(n)) / (1 + "criticalPathFromSink"(n)) $

`releasedOnStartBytes(n)` 是 $n$ 一启动就能立刻还给内存的字节数，即所有只有 $n$ 一个消费者的
前驱的输出字节数之和；分母是从 $n$ 到汇点的最长剩余耗时（一次逆拓扑 DP 算出），起惩罚作用，
避免把关键路径上的长尾节点往后推。排序以 id 字典序兜底，保证同优先级节点的出队顺序固定。若改为优先大输出的节点，内存峰值反而更高，因为大张量产出后要等下游消费，产出越早等待越久。

=== 7.1.1 一处缺陷：线程池的内部队列会覆盖优先级顺序

只启用优先级队列时，`mem-release` 的峰值是 56 MB，高于基线的 54 MB，执行期 live 字节涨到
48 MB，说明消费者没有被优先调度。原因在 `GraphExecutor`：调度线程的提交速度快于线程池的
消费速度，它在极短时间内把就绪队列里 8 个大张量节点全部 `submit`，而线程池内部是 FIFO 的
`LinkedBlockingQueue`；等 `BIG1` 完成、高优先级的 `REL1` 被取出时，它排在线程池自己的
队列里、`BIG5..BIG8` 后面。

解决办法是给提交点加节流：用一个 `Semaphore(poolSize)`，调度线程必须先 `acquire()` 拿到
闲工作位才能 `submit`，工作线程在 `finally` 里 `release()`。线程池内部队列因此始终为空，优先级顺序才真正生效。5 轮实测：

#table(
  columns: (1.4fr, 2.2fr, 2.2fr),
  table.header([配置], [峰值内存 (MB)], [总耗时 (ms)]),
  [`none`（FIFO）], [56, 56, 56, 56, 48 → 54.4], [145, 146, 145, 145, 145 → 145],
  [`mem-release`], [32, 32, 32, 24, 32 → 30.4], [145, 145, 147, 148, 146 → 146],
)

峰值降 44%，总耗时不变。

\

\

== 7.2 策略② 节点融合

四个条件：

+ `outDegree(add) == 1`，即 add 的输出只被 relu 消费
+ `inDegree(relu) == 1`，即 relu 只依赖这个 add
+ `outputElements()` ，即相等两者形状相同
+ `addMs + reluMs <= 200`，连续无分支小操作

融合产物是 `FUSED_ADD_RELU` 类型的新节点，id 形如 `fused:C+D`，
耗时是两段之和。`FusionResult` 把原始耗时记成
`Map<String,int[]>`，经 `NodeTaskFactory` 传给 `NodeTask`，后者的 `fused()` 按原值调用`TaskSimulator`。构造器也会强制校验 `addMs + reluMs == computeTimeMs`。

融合后会重新走一遍 `ComputationalGraph` 完整校验，以防止融合实现写错。

`graph_linear` 上实际只发生了一次融合：

```text
5 nodes: A -> B(relu) -> C(add) -> D(relu) -> E(softmax)
4 nodes: A -> B -> fused:C+D -> E
merges: [{ fused_id: "fused:C+D", add_node_id: "C", relu_node_id: "D", add_ms: 60, relu_ms: 60 }]
```

== 7.3 两种策略的作用点

融合改图结构（`NodeFusionOptimizer`），调度策略改执行顺序（`SchedulingPolicy`），两者可叠加。
`--optimize` 因此有 `none` / `fusion` / `mem-release` / `both` 四种取值，默认 `none`，
使默认输出与输入图一一对应；报告里记录实跑的是哪种配置、节点数前后以及每一次融合。

#pagebreak()

= 八、实验结果与分析

== 8.1 五个基准图

`results/` 下的基线报告（`--optimize none`，固定 4 线程）：

#figure(
  table(
    columns: (auto, auto, auto, auto, auto, auto, auto),
    table.header([图], [节点], [边], [总耗时], [最大并发], [平均利用率], [内存峰值]),
    [`simple_parallel`], [4], [4], [198 ms], [2], [28.75%], [262144 B (0 MB)],
    [`linear_chain`], [5], [4], [408 ms], [1], [23.78%], [2097152 B (2 MB)],
    [`high_parallel`], [5], [4], [217 ms], [4], [73.86%], [2097152 B (2 MB)],
    [`complex_dag`], [7], [8], [267 ms], [3], [36.11%], [1572864 B (1 MB)],
    [`memory_pressure`], [33], [32], [157 ms], [4], [45.31%], [67108864 B (64 MB)],
  ),
  caption: [五个基准图的基线指标],
  supplement: [表],
)

结论：

+ `linear_chain` 的最大并发是 1、利用率 23.78%——链式图在结构上就没有并行度，
  这并不是实现上的缺陷。
+ `high_parallel` 的利用率 73.86% 是五个图里最高的，因为它有 4 个互不依赖的根节点。
+ `simple_parallel` 的内存峰值 262144 B = 2 × 131072：A 的输出有 B、C 两个消费者，
  按引用计数要等两者都启动才释放，所以峰值时账上同时存着两份 128 KB 的输出；
  汇点 D 的输出没被消费，按规则不计入账本。

还要注意一个只有并发才会出现的现象：`complex_dag` 的执行顺序是

```text
A, B, C, D, F, E, G
```

并非拓扑序 `A, B, C, D, E, F, G`。因为 D 完成后 F 就先启动了，而 E 还在等 C。图上的证据：

#figure(
  image("figures/complex_dag.png", width: 60%),
  caption: [complex_dag 的执行顺序],
  supplement: [图],
)

== 8.2 采样日志里的 active=4（V15）

`results/experiments/logs/graph_high_parallel.log` 的原文片段：

```text
NeuroFlow: graph=high_parallel nodes=5 edges=4 pool=4 optimize=none
[time=0000ms] active=0 finished=0 peakMem=0MB
[time=0014ms] active=4 finished=0 peakMem=0MB
[time=0025ms] active=4 finished=0 peakMem=0MB
[time=0035ms] active=4 finished=0 peakMem=0MB
[time=0045ms] active=4 finished=0 peakMem=0MB
...   (13 frames with active=4 omitted)   ...
[time=0208ms] active=0 finished=5 peakMem=2MB
```

`active=4` 在 21 帧里出现了 13 次。这是因为 `high_parallel` 有 4 个入度为 0 的根节点，
各自 100 ms，调度起始时 4 个 worker 同时进入，窗口持续约 100 ms，10 ms 采样必然抓到多帧。

#figure(
  image("figures/high_parallel.png", width: 25%),
  caption: [high_parallel 的四路并],
  supplement: [图],
)

一个对照组：`results/experiments/logs/graph_complex.log` 里 `active=4` 出现 0 次，因为 `complex_dag` 的第二层只有 B、C、D 三条分支，并发峰值在结构上就是 3。
== 8.3 双 -Xmx 对照（V16）

同一个图、同一份 `compute_time_ms`，只改堆上限：

#figure(
  table(
    columns: (1.2fr, 1.6fr, 1.3fr, 1fr, 1.2fr),
    table.header([运行], [`peak_memory_bytes`], [`peak_memory_mb`], [总耗时], [最大并发]),
    [`-Xmx256m`], [1572864], [1], [259 ms], [3],
    [`-Xmx2g`], [1572864], [1], [258 ms], [3],
  ),
  caption: [堆上限放大 8 倍，账本记下的峰值字节数逐字节相同],
  supplement: [表],
)

记账只依赖 `node.outputBytes()`，碰都不碰 `Runtime`，所以两次必然相同。
这是 V16 最直接的证据。

== 8.4 A/B 多轮统计

`--ab` 对四种配置各跑 5 轮，产出聚合报告。
`memory_pressure` 如下所示：

#figure(
  table(
    columns: (1.1fr, 1.7fr, 1.7fr, 0.8fr),
    table.header([配置], [峰值内存 (MB)], [总耗时 (ms)], [节点数]),
    [`none`], [54.4 ± 6.0], [128.2 ± 14.4], [33],
    [`fusion`], [51.2 ± 3.9], [121.2 ± 0.4], [33],
    [`mem-release`], [19.2 ± 3.9], [121.8 ± 0.7], [33],
    [`both`], [22.4 ± 6.0], [121.8 ± 0.7], [33],
  ),
  caption: [memory_pressure 上四种配置的 5 轮统计],
  supplement: [表],
)

峰值 54.4 → 19.2 MB，降低了 65%，总耗时持平。融合的收益则体现在 `linear_chain` 上：

#figure(
  table(
    columns: (1.1fr, 1.7fr, 1.7fr, 0.8fr),
    table.header([配置], [峰值内存 (MB)], [总耗时 (ms)], [节点数]),
    [`none`], [2.0 ± 0.0], [391.7 ± 11.6], [5],
    [`fusion`], [2.0 ± 0.0], [384.3 ± 0.5], [4],
    [`mem-release`], [2.0 ± 0.0], [383.3 ± 0.5], [5],
    [`both`], [2.0 ± 0.0], [384.0 ± 0.8], [4],
  ),
  caption: [linear_chain 上 fusion 把节点数从 5 降到 4],
  supplement: [表],
)

== 8.5 执行顺序可视化

`--dot` 输出 Graphviz 的 DOT 文本。节点标签带实测耗时与相对起点偏移，融合节点用虚线框。

#figure(
  image("figures/linear_chain.png", width: 70%),
  caption: [linear_chain 融合前：A(100) → B(60) → C(60) → D(60) → E(80)],
  supplement: [图],
)

#figure(
  image("figures/linear_chain_fused.png", width: 55%),
  caption: [linear_chain 融合后：C+D 合并成虚线框的 fused:C+D（120 ms = 60 + 60）],
  supplement: [图],
)

#figure(
  image("figures/simple_parallel.png", width: 42%),
  caption: [simple_parallel：B 与 C 的起点偏移只差 1 ms，同时启动],
  supplement: [图],
)

#pagebreak()

= 九、验收与自测

验收按题中方式跑三个图，全程无人工干预，例如：

```bash
java -jar NeuroFlow.jar --graph materials/graph_simple.json \
     --reportDir results </dev/null
```

退出码：`0` 成功 / `1` 加载或执行失败 / `2` 参数错误 / `3` 报告写入失败。报告字段与 `sample_report.json` 逐一对齐。除验收之外，项目另写了一套完整自测用于开发期自检，比如针对融合后图结构合法性的测试可以保证融合算法的正确性。


= 十、已知限制与取舍

*`TaskSimulator` 不接收上游输入* 数据流只是同步屏障，不做真实张量运算。签名由题目给定，自测用 `upstreamElements` 让 Future 的使用可观测。

*融合省不掉数组分配* 收益只在任务数与中间 Future 上，实测耗时几乎不变。模拟器每次都 `new double[]` 并自填随机数，调用方无法控制。

*环检测只给候选集* `stuck` 是环上节点与受阻下游的并集，并非最小环。Kahn 走不完只能得到剩余集合，定位最小环要多遍 DFS，收益不值。

*采样周期是下界* `Thread.sleep(10)` 实测间隔 11–13 ms。这是 JVM 定时精度所致，改补偿式定时要引入额外状态，得不偿失。

*小图上优化差异淹没在噪声里* 4–7 节点、4 线程的图，A/B 差值可与 σ 同量级。因此另造了一张大图，小图只作正确性证据。

*`memory_pressure` 是人工图* 不代表真实训练负载。题中示例的 4 张图太小，看不到调度对内存峰值的影响。

*`peak_memory_mb` 精度只有 1 MB* 小图恒为 0，为与样例保持一致只能这样。

*`exit` 中止后 `execution_order` 不完整* 只包含已完成节点。中止是用户主动行为，
报告里以 `extensions.aborted: true` 标明。
