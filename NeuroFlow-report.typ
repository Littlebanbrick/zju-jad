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
  #pagebreak(weak: true)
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
  #text(size: 25pt, weight: "bold")[
    NeuroFlow
  ]
  #v(0.2em)
  #text(size: 17pt)[
    分布式 AI 训练图优化引擎
  ]
  #image("icon_ZJU.png", width: 30%)
  #v(1.6em)
  #text(size: 20pt)[作者：王传宇 3250102681]
  #v(0.5em)
  #text(size: 20pt)[指导教师：翁恺]
  #v(0.5em)
  #text(size: 20pt)[时间：2026-12-17]
]

#pagebreak()

// ===== 正文从此处开始 =====

= 一、需求与目标

== 1.1 问题

近未来的 AI 训练中心里，一张计算图包含数百万个节点，训练一次要跑数周。研究员提交的图往往是「脏」的：
存在冗余的连续小算子、并行度低、内存访问冲突。NeuroFlow 要做的是把这张图*读懂*（解析成 DAG、
校验合法性）、*跑起来*（在固定 4 线程的池子里按依赖关系并发执行）、*测出来*（实时采样并行度与内存）、
并且*跑得更好*（图优化）。

本项目的实现完全离线：不使用 Maven / Gradle，不使用数据库，唯一的外部依赖是老师提供的
`materials/gson-2.13.2.jar`；节点上的计算负载*只能*通过官方 `TaskSimulator` 产生，
工程里没有一处自写的 `Thread.sleep` 或随机数（`grep -rn "Thread.sleep\|Math.random\|new Random" src/`
只命中了采样线程那一个必需的 10 ms 周期，见 §6.1）。

整个工程 24 个源文件、3248 行（其中 1186 行是自测），`javac --release 17 -Xlint:all,-classfile` 零警告，
273 项断言全绿。

== 1.2 验收条款与实现的对应关系

题目正文里的验收条件散落在各节，先把它们全部提取成硬指标，再逐条指明由哪段逻辑满足。
这张表同时是最终的自查清单。

#table(
  columns: (0.5fr, 3.1fr, 2.3fr),
  table.header([\#], [验收条款], [满足方式]),
  [V1], [输入 `*.json` DAG 描述文件], [`GraphLoader.load`],
  [V2], [节点 ID 唯一], [`GraphLoader` → 重复时抛 `IllegalArgumentException`],
  [V3], [边指向的节点存在], [`GraphLoader` / `ComputationalGraph`],
  [V4], [无环，抛 `CycleDetectedException`], [Kahn 拓扑排序，走不完即有环],
  [V5], [计算只调 `TaskSimulator.*`，禁止自写 sleep/随机数], [`NodeTask.call` 是唯一出口],
  [V6], [固定 4 线程池], [`Executors.newFixedThreadPool(4)`],
  [V7], [入度 0 立即 submit；完成回调减入度], [`GraphExecutor` 调度环],
  [V8], [`ConcurrentHashMap<String,Integer>` 入度 + `CountDownLatch`], [`GraphExecutor` 字段],
  [V9], [共享写无锁或 `java.util.concurrent` 原语], [全程无 `synchronized` 保护业务数据],
  [V10], [返回 `Map<String,Future<double[]>>`], [`GraphExecutor.execute()`],
  [V11], [`volatile int` 三个字段], [`PerformanceMonitor`],
  [V12], [采样周期 10 ms，禁止加锁], [采样循环内无锁，见 §6.1],
  [V13], [监控线程独立], [daemon 线程 `nf-monitor`],
  [V14], [控制台格式 `[time=0231ms] ...`], [`PerformanceMonitor.formatLine`],
  [V15], [*日志至少出现一次 `active=4`*], [`high_parallel` 图共 13 帧，见 §8.2],
  [V16], [*peakMem 与 `-Xmx` 无关*], [自建字节账本，见 §8.3],
  [V17], [至少一种图优化], [释放优先调度 + 节点融合，见 §7],
  [V18], [输出 `results/<graph_id>_<timestamp>.json`], [`ResultWriter`],
  [V19], [格式参考 `sample_report.json`], [逐字段对齐，见 §9.2],
  [V20], [启动参数 `--graph` / `--reportDir`], [`Main`],
  [V21], [交互命令 `status` / `exit`], [`ConsoleReader`],
  [V22], [异常 → `ERROR: <msg>` + 非 0 退出码], [`Main` 退出码 0/1/2/3],
  [V23], [脚本自动跑 3 个图，无人工干预], [§9.1 的三条命令],
)

== 1.3 交付物

#table(
  columns: (1.5fr, 3.8fr),
  table.header([交付物], [说明]),
  [`src/neuroflow/*`], [完整源码，24 个文件：`cli` / `graph` / `exec` / `monitor` / `optimize` / `io` / `test`],
  [`NeuroFlow.jar`], [可执行 fat jar（内嵌 Gson，运行时只需 JRE）],
  [`results/`], [11 份 JSON 报告 + 2 份采样日志],
  [`build.sh` / `test.sh`], [编译打包 / 跑 273 项自测],
  [`materials/`], [老师给的 4 张图、Gson、`TaskSimulator`，外加自造的 `graph_memory_pressure.json`],
  [`figures/`], [5 张执行顺序图（DOT 渲染）+ 5 份 `.dot` 源],
)

= 二、系统架构

== 2.1 包结构

```text
src/neuroflow/
├── Main.java                  CLI 入口，唯一 System.exit 出口
├── cli/ConsoleReader.java     stdin 线程：status / exit / EOF
├── graph/
│   ├── TaskType.java          MATRIX_MULTIPLY / RELU / ADD / SOFTMAX / FUSED_ADD_RELU
│   ├── Node.java              record：id, taskType, outputDims, computeTimeMs
│   ├── ComputationalGraph.java 不可变图：前驱/后继/入度快照/拓扑序/关键路径
│   ├── GraphLoader.java       Gson 解析 + 格式校验
│   └── CycleDetectedException.java
├── exec/
│   ├── NodeTask.java          唯一的 TaskSimulator 调用点
│   ├── NodeTaskFactory.java   按前驱装配上游 Future
│   ├── GraphExecutor.java     动态拓扑调度（231 行，全工程最核心）
│   ├── SchedulingPolicy.java  就绪队列策略接口
│   ├── FifoPolicy.java        基线
│   ├── MemoryReleaseFirstPolicy.java  策略①
│   └── NodeTiming.java        一次执行的起止时间与规模
├── monitor/
│   ├── PerformanceMonitor.java  三把 volatile + 10 ms 采样线程
│   ├── MemoryLedger.java        引用计数式内存账本
│   ├── MonitorResult.java       指标汇总
│   └── ParallelSample.java      单个采样点
├── optimize/
│   ├── NodeFusionOptimizer.java 策略②
│   └── FusionResult.java
├── io/
│   ├── ReportJson.java        与 sample_report.json 对齐的 DTO
│   ├── ResultWriter.java      写 results/*.json
│   └── DotWriter.java         Graphviz DOT
└── test/SelfTest.java         273 项断言
```

== 2.2 单一依赖方向

```
cli → exec → {graph, monitor, optimize}
io  → 只读 exec/monitor/graph 的产物
graph ← 由 GraphLoader 产出；optimize 只依赖 graph
```

`exec` *不*依赖 `io`：写报告是 `Main` 在执行结束后调用 `ResultWriter` 完成的。
这条边界让 `GraphExecutor` 可以被自测单独驱动——测试里不需要碰任何文件系统。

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

两个 `outputElements()` / `outputBytes()` 必须分开：报告 JSON 的 `output_size` 要的是*元素个数*
（`128 × 128 = 16384`，和样例一致），内存账本要的是*字节数*（`16384 × 8 = 131072`）。

JSON 解析用 Gson 2.13.2 的 `FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES`，
让 `graph_id` / `task_type` / `output_dims` / `compute_time_ms` 自动映射到驼峰字段，
不需要写任何 `@SerializedName`。DTO 也是 record（Gson 2.10 起原生支持），
外层字段用 `Integer computeTimeMs` 而不是 `int`——缺字段时能报出
「节点 A 缺 compute_time_ms」，而不是静默变成 0（那会让一个节点变成瞬间跑完）。

`ComputationalGraph` 是严格不可变的，并且*不持有可变入度表*：

```java
private final Map<String, Node> nodes;               // LinkedHashMap，保 JSON 顺序
private final Map<String, List<String>> successors;  // 不可变视图
private final Map<String, List<String>> predecessors;
private final Map<String, Integer> inDegree;         // 初始入度快照
private final List<String> topologicalOrder;         // 加载时算好
```

入度之所以只存快照，是因为多轮 A/B 要能重置状态：每一轮 `GraphExecutor` 自己持有一份
`ConcurrentHashMap<String,Integer>`，从快照复制而来。

= 三、核心设计决策

== 3.1 为什么必须有独立的调度线程

调度有两条路：完成回调里减入度、为 0 就直接 `pool.execute`；或者把新就绪的节点放进*就绪队列*，
由*唯一的调度线程*按策略出队提交。选了后者，有三个原因：

+ 需求里的优化①要求「优先执行释放内存多的节点」——必须有「在就绪集合里挑一个」的机会，
  直接 submit 是「谁完成谁立刻占坑」，没有挑选余地。
+ 提交点变成单线程，重复提交从原理上不可能发生。
+ 优化开关就是换一个 `SchedulingPolicy` 实现，业务代码零改动——这是 A/B 对比能做干净的前提。

代价是多一个线程。对 4 线程池 + 百级节点来说，一次 `poll` 是微秒级，完全可忽略。

== 3.2 Future 的发布顺序：先 complete，再调度下游

*这是全工程最容易写出「偶发挂死」的地方。* 需求要求下游通过 `Future.get()` 取上游数据，
而线程池只有 4 个线程。如果某个 worker 阻塞在 `get()` 上等一个还没完成、且其任务还排在池队列里的上游，
就是经典的线程池饥饿死锁：4 个线程全部阻塞，没人能推进上游，永久挂起。

唯一的正确形状是*先发布值、后调度下游*：

```java
pool.execute(() -> {
    monitor.enter();                       // 在 worker 内计数
    long start = System.currentTimeMillis();
    try {
        for (String previous : graph.predecessors(id)) monitor.consumeUpstream(previous);
        task = taskFactory.create(node, graph);
        data = task.call();
        monitor.registerOutput(id, node.outputBytes(), graph.successors(id).size());
    } catch (Throwable t) { ... }
    finally {
        monitor.exit();                    // 先退出计数（见 §3.5）
        workerSlots.release();
    }
    if (failure == null) future.complete(data);            // 再发布值
    else future.completeExceptionally(failure);
});

future.whenComplete((data, error) -> onNodeDone(id));      // 最后才减入度
```

由此得到一个可以证明的不变式：

> 节点 $v$ 被 `submit` 的时刻，其所有前驱 $u$ 都满足 `futures.get(u).isDone()`。
>
> 归纳：初始 roots 无前驱，平凡成立；$v$ 仅在 `inDegree(v)` 降到 0 时入队，
> 而入度递减只发生在 `onNodeDone(u)`，该回调由 `cf_u.whenComplete` 触发，
> 只可能在 `cf_u.complete()` 之后 ⇒ 所有前驱已完成。#sym.square.filled

所以 `NodeTask` 里的每一次 `get()` 都立即返回，不存在线程池饥饿死锁。
这条推理带来一个可验证的性能结论：线程利用率的上限只由 DAG 的*结构并行度*决定，
不由调度实现决定。这也解释了为什么 `linear_chain` 的利用率必然很低（§8.1）——那是图的客观属性。

工程里另外加了一道护栏，把「偶发挂死」变成「立刻报错」：

```java
if (!future.isDone()) {
    throw new IllegalStateException("upstream of node '" + node.id()
            + "' is not completed yet; submission order is broken");
}
```

按上面的不变式这行永远不该触发；一旦触发，报错直接指向「提交顺序写错了」，
而不是让人对着一个卡住的进程猜。

== 3.3 入度递减的原子性

`inDegree` 用 `ConcurrentHashMap<String,Integer>`（V8 的字面要求），但递减*不能*写成 `get` + `put`：

```java
Integer remaining = inDegree.compute(next, (key, value) -> value == null ? null : value - 1);
if (remaining != null && remaining == 0) ready.offer(next);
```

`compute` 是原子的读-改-写。如果写成两步，两个上游同时完成会丢一次递减，
该节点的入度永远停在 1，`CountDownLatch` 永远归不了零，进程无声挂死。

与之配套的是加载期的*重复边去重*：JSON 里 `A->B` 写两遍会让 B 的初始入度变成 2，
而完成时只会递减一次，同样归不了零。`ComputationalGraph` 用 `LinkedHashSet` 存邻接关系，
去重后 `edgeCount` 也按去重后的条数算（自测 T6 专门盯这一条）。

== 3.4 volatile 只提供可见性，不提供原子性

需求点名要 `volatile int activeThreads / finishedNodes / peakMemoryMB`。但直接写

```java
volatile int finishedNodes;
finishedNodes++;          // 不是原子操作！
```

是错的：`++` 是读-改-写三步，4 个 worker 交错执行会丢计数。丢日志数字事小，
但 `finishedNodes` 同时是采样线程的*停止条件*（`finishedNodes == totalNodes`），
一旦偏小，采样线程就永远等不到，进程不退出。

所以计数真相放在 `AtomicInteger` 里，`volatile` 字段只是「对外可见的镜像」：

```java
private final AtomicInteger atomicFinished = new AtomicInteger();
private volatile int finishedNodes;

public void finishNode() { finishedNodes = atomicFinished.incrementAndGet(); }
```

读方（采样线程、`status` 命令）只读 volatile 字段，无锁，读到的必然是某次已完成自增的完整值。

== 3.5 先退出计数，再发布值

上面 §3.2 的代码里 `monitor.exit()` 在 `future.complete()` *之前*，这个顺序不是随便排的。
一开始写反了，在线性图上测出「峰值并发 = 2」——一条链式图不可能有两个节点同时在跑。
原因是 `complete()` 会同步触发 `whenComplete`，把下游塞进就绪队列，另一个 worker 立刻执行 `enter()`，
而*上游的 `exit()` 还没执行*。顺序调过来之后，`linear_chain` 的峰值并发稳定为 1（自测专门有一条守它）。

== 3.6 内存记账不用 `Runtime`

需求明确要求「peakMem 与 `-Xmx` 无关，仅统计已分配数组大小」。`Runtime.totalMemory()`
报的是堆的已提交/已用字节，直接随 `-Xmx` 与 GC 时机变化，违反要求。

所以自己记账：`MemoryLedger` 用两个 `AtomicLong`（live / peak）加上一个
`ConcurrentHashMap<String, long[]>` 做引用计数。节点输出上市时按 `len × 8` 累加，
等*所有下游都开始消费*后再减：

```java
public void registerOutput(String nodeId, long bytes, int consumers) {
    if (bytes <= 0 || consumers <= 0) return;              // 汇点输出没人消费，不计入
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

`peakBytes` 单调不减（`accumulateAndGet(now, Math::max)`），所以释放时不用回头改它。
语义在报告里说清楚：只算张量有效载荷 `len × 8` 字节，不算 `TaskSimulator` 的临时数组、
对象头、`Future` 包装对象。

== 3.7 模拟器的签名决定了数据流是「假」的

`TaskSimulator` 四个方法的签名都是 `(int[] dims, int ms) -> double[]`，
*不接受上游输入*。这意味着需求里「下游通过 `Future.get()` 获取输入数据」在本作业中
只能是*同步屏障语义*：`get()` 保证上游确实跑完，返回值不参与计算。

既不因此自写 sleep 去「补」真实数据流（那直接违反 V5），也不让 `get()` 变成「取了就扔」。
做法是让 Future 的使用*可观测*：`NodeTask` 记录从上游取到的张量元素总数，
写进 `NodeTiming`，进而进报告：

```java
for (Future<double[]> future : upstream) {
    double[] data = future.get();
    count++;
    elements += data.length;       // → upstreamElements
}
```

`graph_simple` 上 B 报 16384、汇点 D 报 32768，自测就是靠这两个数字断言「Future 真的被消费了」。
这样「下游确实用过上游数据」从口头声明变成了可核对的数。

= 四、图校验与加载

校验分工：*格式问题*在 `GraphLoader`（`graph_id` 是否空、`task_type` 是否认识、
`compute_time_ms` 是否缺），*结构问题*在 `ComputationalGraph` 构造器
（ID 重复、边端点不存在、有环、重复边去重）。这样图自己就是自己结构的唯一权威，
不会有两份推导逻辑打架。

环检测直接由拓扑排序承担——反正必须算拓扑序，Kahn 走不完就等于有环：

```java
if (order.size() < nodes.size()) {
    List<String> stuck = new ArrayList<>();
    for (Map.Entry<String, Integer> entry : remaining.entrySet())
        if (entry.getValue() > 0) stuck.add(entry.getKey());
    throw new CycleDetectedException("graph '" + graphId + "' contains a cycle, involving " + stuck);
}
```

`stuck` 是*环上节点 + 被环阻塞的下游节点*的并集，不是最小环，这一点在 §10 里如实注明。

异常层次很浅：`CycleDetectedException extends RuntimeException`，
`GraphLoader` 的格式问题一律 `IllegalArgumentException`，文件读不到抛 `IOException`。
`Main` 顶层统一接住，打 `ERROR: <msg>` 到 stderr 并给出对应退出码。

= 五、并发执行引擎

一次执行的骨架是：

```text
roots 入就绪队列 → 调度线程 poll → （等一个空闲工作位）→ submit
submit: new CompletableFuture → pool.execute(worker)
worker: enter → 消费上游 → task.call() → 记账 → exit → release
        → future.complete(data)
future.whenComplete → finishNode → inDegree.compute(dep, v-1) == 0 → ready.offer(dep)
                     → done.countDown()
主线程：done.await() → 停调度线程 → pool.shutdown() → awaitTermination → monitor.end()
```

几个细节：

+ *调度线程用 `poll(5ms)` 而不是 `take()`*：`take()` 在最后一次取空后会永久阻塞，
  得靠哨兵对象或 interrupt 才能退；`poll` 加 `done.getCount() == 0` 自检更简单，
  5 ms 的延迟对 100 ms 级任务无影响。
+ *`abort()` 给所有未完成的 future 补一个异常完成*，并把 latch 强制压到 0，
  否则 `exit` 命令会让主线程永远等。
+ *`execute()` 收尾时 `pool.awaitTermination(2s)`*：让「`execute()` 返回时所有业务线程已退出计数」
  成为一条真正成立的不变量，而不是碰运气。
+ *`execute()` 只能调一次*，用 `AtomicBoolean` 守住——第二次进来时入度表已经被改成全 0。

= 六、监控、采样与指标

== 6.1 采样线程

```java
private void samplingLoop() {
    sample();                                   // t≈0 先采一帧
    while (running) {
        try { Thread.sleep(SAMPLE_INTERVAL_MS); } catch (InterruptedException e) { break; }
        sample();
        if (finishedNodes >= totalNodes) break;  // 全部完成即停
    }
}
```

`SAMPLE_INTERVAL_MS = 10`。`Thread.sleep` 是*采样线程*的周期，这是 §4.4 明确要求的；
它不在节点计算路径上，V5 禁止的是节点里自写 sleep/随机数。节点那条路径仍然只调 `TaskSimulator`。

控制台格式抽成一个 `static` 方法，这样自测能逐字符断言，不用去劫持 `System.out`：

```java
public static String formatLine(long timeMs, int active, int finished, int peakMemory) {
    return String.format(Locale.ROOT, "[time=%04dms] active=%d finished=%d peakMem=%dMB",
            timeMs, active, finished, peakMemory);
}
```

*这里踩过一个坑*：一开始写成 `%03d`，对 231 ms 输出的是 `231`，
而题目给的样例是 `[time=0231ms]`——是*四位*补零。改成 `%04d` 之后与样例逐字符一致。
这种错肉眼 review 不出来，只能靠断言格式。

`Locale.ROOT` 也是必需的：某些区域设置会把小数点变成逗号，让
`avg_thread_utilization` 变成 `30,88%`，JSON 里的字符串就烂了。

== 6.2 指标的定义从样例反推

题目没给 `avg_thread_utilization` 的公式，只给了 `sample_report.json`。
拿样例里 17 个采样点的 `active_threads` 反推：`0 + 1×8 + 2×5 + 1×3 = 21`，
`21 / 17 / 4 = 0.3088` -> `30.88%`，与样例完全吻合。于是公式是

$ "avg_thread_utilization" = ("active_threads 之和") / ("采样帧数" times "线程池大小") times 100% $

注意分母是*线程池大小 4*，不是「观测到的最大并发」。`max_concurrency`
则是采样点里 `active_threads` 的最大值——与样例里 `max_concurrency: 2`、
且 B、C 的时间窗重叠这两点都自洽。

`peak_memory_mb` 是整数截断：`128 × 128 × 8 = 131072` 字节 = 0.125 MB，截断成 0——
这也是样例里那个 `peak_memory_mb: 0` 的来源。为了能讲内存的故事，
真正的字节数另放在报告的 `extensions.peak_memory_bytes` 里。

= 七、图优化

== 7.1 策略① 释放内存优先调度

调度策略是一个接口，就绪队列由策略决定：

```java
public interface SchedulingPolicy {
    String name();
    BlockingQueue<String> createReadyQueue();
}
```

优先级函数：

$ "priority"(n) = ("releasedOnStartBytes"(n)) / (1 + "criticalPathFromSink"(n)) $

`releasedOnStartBytes(n)` 是「$n$ 一启动就能立刻还给内存多少字节」——
即所有*只有 $n$ 一个消费者*的前驱的输出字节数之和。分母是从 $n$ 到汇点的最长剩余耗时
（一次逆拓扑 DP 算好），起惩罚作用：把关键路径上的长尾节点往后推会拉长总时间。

排序是全序，最后一级用 id 字典序兜底：

```java
Comparator<String> order = (left, right) -> {
    int byPriority = Double.compare(priority(right, criticalPath), priority(left, criticalPath));
    if (byPriority != 0) return byPriority;
    int byOutDegree = Integer.compare(graph.successors(right).size(), graph.successors(left).size());
    if (byOutDegree != 0) return byOutDegree;
    return left.compareTo(right);
};
```

最后一级不能省：没有它，同优先级节点在 `PriorityBlockingQueue` 里顺序不确定，
A/B 就变成「两次运行的调度方案本来就不同」，结论不可比。

*这里也有一处重要修正。* 最初的优先级是 `outputBytes(n) / (1 + cp)`，
把「大输出的节点」排在前面——实测反而*提高*了内存峰值：大张量产出后要等人来消费，
越早产出就占用得越久。真正该优先的是*它们的消费者*。这个结论来自实测数据，不是纸上推演。

=== 7.1.1 一个真缺陷：线程池的内部队列会吃掉优先级

实现完策略①，实测 `mem-release` 的峰值 56 MB，比基线的 54 MB 还高。先验证比较器是对的
（直接 drain 队列确实是 `[REL1, REL2, BIG1, BIG2, ...]`），再看执行期的 live 字节曲线，
发现它一路上涨到 48 MB——说明消费者根本没插队。

根因在 `GraphExecutor`：*调度线程跑得比线程池快*。它一口气把就绪队列里 8 个大张量节点
全部 `submit` 了，而线程池内部是 `LinkedBlockingQueue`（FIFO）。等 `BIG1` 完成、
高优先级的 `REL1` 被取出时，它排在线程池自己的队列里、`BIG5..BIG8` 后面。
*优先级队列的排序被线程池的队列彻底吃掉了。*

修法是给提交点加节流——用一个 `Semaphore(poolSize)`，调度线程必须拿到空闲工作位才能 submit：

```java
workerSlots.acquire();          // 等一个空闲 worker
submit(id);
...  // worker 的 finally 里 workerSlots.release();
```

线程池内部队列永远是空的，优先级顺序才真正生效。修完 5 轮实测：

#table(
  columns: (1.4fr, 2.2fr, 2.2fr),
  table.header([配置], [峰值内存 (MB)], [总耗时 (ms)]),
  [`none`（FIFO）], [56, 56, 56, 56, 48 -> *54.4*], [145, 146, 145, 145, 145 -> 145],
  [`mem-release`], [32, 32, 32, 24, 32 -> *30.4*], [145, 145, 147, 148, 146 -> 146],
)

峰值降 44%，总耗时不变。这条改动只加了 4 行代码，但没有它，整个策略①形同虚设。

== 7.2 策略② 节点融合

融合规则是四条*全部满足*才动手：

+ `outDegree(add) == 1`，即 add 的输出只被 relu 消费（有别的分支就不能融）
+ `inDegree(relu) == 1`，即 relu 只依赖这个 add
+ 两者形状相同（`outputElements()` 相等），才能原地融合
+ `addMs + reluMs <= 200`，对应需求原文的「连续无分支*小操作*」

融合产物是 `FUSED_ADD_RELU` 类型的新节点，id 形如 `fused:C+D`，
耗时是两段之和；*两段原始耗时不能对半切*——`FusionResult` 把它记成
`Map<String,int[]>`，经 `NodeTaskFactory` 传给 `NodeTask`，后者的 `fused()` 按原值分别调用
`TaskSimulator.add(dims, addMs)` 和 `TaskSimulator.relu(dims, reluMs)`。
构造器强制校验 `addMs + reluMs == computeTimeMs`，对不上直接抛异常。
对半切会改变负载语义，A/B 前后就不再是同一个负载了。

迭代到不动点（并加 64 轮上限防实现 bug 死循环）。融合后会重新走一遍
`ComputationalGraph` 的完整校验（ID 唯一、端点存在、无环）——融合实现写错会产出非法图，
这道复查是必需的，自测里有专门一条。

`graph_linear` 上实际只发生了一次融合：

```text
5 节点: A → B(relu) → C(add) → D(relu) → E(softmax)
4 节点: A → B → fused:C+D → E
merges: [{ fused_id: "fused:C+D", add_node_id: "C", relu_node_id: "D", add_ms: 60, relu_ms: 60 }]
```

另外三张老师给的图都没有 `add → relu` 的单链结构，不会被误改（自测断言了这一点）。

== 7.3 两种策略的作用点

两者的作用位置不同，可以自由叠加：

```text
加载 ──► [NodeFusionOptimizer：改图结构] ──► 执行时 [SchedulingPolicy：改调度顺序]
```

所以 `--optimize` 有四种取值：`none` / `fusion` / `mem-release` / `both`（默认 `none`，
这样默认输出与输入图 1:1 对应）。报告里记录了实跑的是哪种配置、节点数前后、以及每一次融合。

= 八、实验结果与分析

== 8.1 五个基准图

`results/` 下的基线报告（`--optimize none`，固定 4 线程）：

#figure(
  table(
    columns: (1.5fr, 0.6fr, 0.6fr, 0.9fr, 0.8fr, 1.0fr, 1.2fr),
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

三条可以从表里读出来的结论：

+ `linear_chain` 的最大并发是 1、利用率 23.78%——链式图在结构上就没有并行度，
  这不是实现不足（§3.2 已经论证过利用率上限由 DAG 决定）。
+ `high_parallel` 的利用率 73.86% 是五个图里最高的，因为它有 4 个互不依赖的根节点。
+ `simple_parallel` 的内存峰值 262144 B = 2 × 131072：A 的输出有 B、C 两个消费者，
  按引用计数要等两者都启动才释放，所以峰值时账上同时存着两份 128 KB 的输出；
  汇点 D 的输出没人消费，按规则不计入账本。

还要注意一个只有真并发才会出现的现象：`complex_dag` 的执行顺序是

```text
A, B, C, D, F, E, G
```

而不是拓扑序 `A, B, C, D, E, F, G`。因为 D 完成后 F 就先启动了——E 还在等 C。
串行执行一定会给出 `E, F`，这个顺序反过来就是并发的证据。图上也能直接看出来：

#figure(
  image("figures/complex_dag.png", width: 96%),
  caption: [complex_dag 的执行顺序（节点标签是实测耗时与相对起点偏移）],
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
...（共 13 帧 active=4）...
[time=0208ms] active=0 finished=5 peakMem=2MB
```

`active=4` 在 21 帧里出现了 13 次。这是结构决定的：`high_parallel` 有 4 个入度为 0 的根节点，
各自 100 ms，调度一开始 4 个 worker 同时进入，窗口持续约 100 ms，10 ms 采样必然抓到多帧。

#figure(
  image("figures/high_parallel.png", width: 60%),
  caption: [high_parallel 的四路并行（四个根节点同时进入执行）],
  supplement: [图],
)

反过来看一个对照组：`results/experiments/logs/graph_complex.log` 里 `active=4` *出现 0 次*，
因为 `complex_dag` 的第二层只有 B、C、D 三条分支，并发峰值在结构上就是 3。
这条反证比正面证据更有意思——它说明 `active=4` 不是采样运气，而是图结构的直接后果。

== 8.3 双 -Xmx 对照（V16）

同一个图、同一份 `compute_time_ms`，只改堆上限：

#figure(
  table(
    columns: (1.2fr, 1.6fr, 1.3fr, 1fr, 1.2fr),
    table.header([运行], [`peak_memory_bytes`], [`peak_memory_mb`], [总耗时], [最大并发]),
    [`-Xmx256m`], [1572864], [1], [259 ms], [3],
    [`-Xmx2g`], [*1572864*], [1], [258 ms], [3],
  ),
  caption: [堆上限放大 8 倍，账本记下的峰值字节数逐字节相同],
  supplement: [表],
)

记账只依赖 `node.outputBytes()`，碰都不碰 `Runtime`，所以两次必然相同。
这是 V16 最直接的证据。

== 8.4 A/B 多轮统计（V17）

`--ab` 对四种配置各跑 5 轮，写一份聚合报告（`mean / std / min / max`，并保留每轮原始值）。
`memory_pressure`（8 条 8 MB 大张量分支 + 一条 16 节点小张量链，专门为策略①造的图）：

#figure(
  table(
    columns: (1.1fr, 1.7fr, 1.7fr, 0.8fr),
    table.header([配置], [峰值内存 (MB)], [总耗时 (ms)], [节点数]),
    [`none`], [54.4 ± 6.0], [128.2 ± 14.4], [33],
    [`fusion`], [51.2 ± 3.9], [121.2 ± 0.4], [33],
    [`mem-release`], [*19.2 ± 3.9*], [121.8 ± 0.7], [33],
    [`both`], [22.4 ± 6.0], [121.8 ± 0.7], [33],
  ),
  caption: [memory_pressure 上四种配置的 5 轮统计],
  supplement: [表],
)

峰值 *54.4 -> 19.2 MB（−65%）*，总耗时持平。

同一批数据里有个必须说清楚的点：`fusion` 在这张图上是 51.2 MB、`none` 是 54.4 MB，
但融合在那张图上*什么都没做*（两者都是 33 个节点、`merges` 为空）。
这 3.2 MB 的差纯粹是 σ ≈ 4–6 MB 的噪声。*不要*把它当成收益——
这条正好是「为什么必须报 mean ± std 而不是单次结果」的实证。

融合真正生效的是 `linear_chain`：

#figure(
  table(
    columns: (1.1fr, 1.7fr, 1.7fr, 0.8fr),
    table.header([配置], [峰值内存 (MB)], [总耗时 (ms)], [节点数]),
    [`none`], [2.0 ± 0.0], [391.7 ± 11.6], [5],
    [`fusion`], [2.0 ± 0.0], [384.3 ± 0.5], [*4*],
    [`mem-release`], [2.0 ± 0.0], [383.3 ± 0.5], [5],
    [`both`], [2.0 ± 0.0], [384.0 ± 0.8], [*4*],
  ),
  caption: [linear_chain 上 fusion 把节点数从 5 降到 4],
  supplement: [表],
)

== 8.5 执行顺序可视化

`--dot` 输出 Graphviz 的 DOT 文本，渲染成图片放在报告里（程序本身只写 `.dot`，
运行时不调用 `dot`，助教机器上只要有 JRE 就能跑）。节点标签带*实测耗时*与*相对起点偏移*，
颜色按任务类型区分，融合节点用虚线框。

#figure(
  image("figures/linear_chain.png", width: 100%),
  caption: [linear_chain 融合前：A(100) → B(60) → C(60) → D(60) → E(80)],
  supplement: [图],
)

#figure(
  image("figures/linear_chain_fused.png", width: 88%),
  caption: [linear_chain 融合后：C+D 合并成虚线框的 fused:C+D（120 ms = 60 + 60）],
  supplement: [图],
)

#figure(
  image("figures/simple_parallel.png", width: 78%),
  caption: [simple_parallel：B 与 C 的起点偏移只差 1 ms，同时启动],
  supplement: [图],
)

= 九、测试与验证

== 9.1 自测框架

题目没有禁止测试库，但为了和上一份作业保持一致（也为了零第三方测试依赖），
测试框架仍然是手写的断言计数器：`eq` / `fail` / `throwsException` / `throwsWithMessage`，
出口是 `neuroflow.test.SelfTest`（不是 `Main`）。

```text
./build.sh     # javac --release 17 -Xlint:all,-classfile，零警告
./test.sh      # 编译 + 跑 273 项断言
...
总计 273 项断言，失败 0 项
```

十条命令跑三个图，全程无人工干预（stdin 接 `/dev/null`）：

```bash
java -jar NeuroFlow.jar --graph materials/graph_simple.json        --reportDir results </dev/null
java -jar NeuroFlow.jar --graph materials/graph_high_parallel.json --reportDir results </dev/null
java -jar NeuroFlow.jar --graph materials/graph_complex.json       --reportDir results </dev/null
```

退出码约定：`0` 成功 / `1` 加载或执行失败 / `2` 参数错误 / `3` 报告写入失败。

== 9.2 断言集中在哪些地方

测试按模块分十节：真图加载、坏图拦截、`Node` 不变量、`NodeTask`、`GraphExecutor`、
`PerformanceMonitor`、`ResultWriter` + `Main`、图优化、A/B 统计、DOT。
刻意覆盖的都是「编译器不报错但行为错」的地方：

#table(
  columns: (2.0fr, 3.5fr),
  table.header([易错点], [断言怎么抓]),
  [重复边让入度变成 2], [去重后 `edgeCount == 1`、`initialInDegree("B") == 1`],
  [坏 JSON 被包成 RuntimeException], [断言抛出的是 `IllegalArgumentException`],
  [`output_dims` 少一维], [构造 `Node` 必须抛异常],
  [数组分量被外部改写], [改原数组、改访问器返回值后，节点内部都不变],
  [上游 Future 未完成就提交下游], [必须*立刻*抛 `IllegalStateException`（耗时 < 500 ms），而不是阻塞],
  [依赖被违反], [`A.end <= B.start`（用时间戳断言，不看总耗时）],
  [并发是假的], [`B`、`C` 时间窗重叠：`B.start < C.end` 且 `C.start < B.end`],
  [过度并行], [`linear_chain` 峰值并发必须恰好是 1],
  [取消路径留下悬挂计数], [`abort()` 返回后 `activeThreads == 0`],
  [日志格式写错], [`[time=0231ms] active=3 finished=12 peakMem=128MB` 逐字符比对],
  [`avg_thread_utilization` 类型错], [断言它是 JSON *字符串*且形如 `NN.NN%`],
  [`max_concurrency` 超过线程池], [任意图都断言 `<= poolSize`],
  [内存记账泄漏], [refcount 归零后 `liveBytes == 0`；peak 不因释放而下降],
  [峰值并发到不了 4], [`high_parallel` 的 `maxConcurrency == 4`（V15 的地基）],
  [融合把图改坏], [融合后图重新通过完整校验；边数与前后驱都对得上],
  [优先级顺序不确定], [插入顺序不同、出队顺序相同],
  [报告字段名写错], [把写出的 JSON 回读，逐字段断言],
  [退出码错], [`Main.run` 的 8 个用例覆盖 0 / 1 / 2 / 3],
)

一个具体的例子说明了「断言格式」的价值：`%03d` 那个 bug 只有把样例
`[time=0231ms]` 当成*精确期望值*去比对才会暴露出来。

== 9.3 `sample_report.json` 逐字段核对

报告的输出格式直接对齐老师给的样例，八个易错字段逐一核过：

#table(
  columns: (1.8fr, 1.1fr, 3.0fr),
  table.header([字段], [类型], [容易写错成什么]),
  [`start_time_ms` / `end_time_ms`], [long], [相对时间（样例是 13 位绝对 epoch 毫秒）],
  [`duration_ms`], [long], [算成 `end - start + 1`],
  [`output_size`], [int], [字节数（样例 `128×128 → 16384`，是*元素个数*）],
  [`total_time_ms`], [long], [把关键路径当成总耗时],
  [`peak_memory_mb`], [int], [写成小数（样例是 `0`，说明是整数截断）],
  [`avg_thread_utilization`], [String], [写成数字（样例是 `"30.88%"`）],
  [`parallelism_curve[].timestamp_ms`], [long], [写成绝对时间],
  [`node_id` 排序], [—], [按 id 排（应按 `start_time_ms` 升序、同值再按 id）],
)

新加的信息全部收在同级的 `extensions` 对象里（`peak_memory_bytes` / `pool_size` /
`sample_count` / `aborted` / `optimizations` / `toolchain`），不污染机检要读的两层字段。
`toolchain.json_library` 写的是 `Gson 2.13.2`。

= 十、已知限制与取舍

#table(
  columns: (0.3fr, 1.9fr, 2.0fr, 2.4fr),
  table.header([\#], [限制], [影响], [为什么接受]),
  [1], [`TaskSimulator` 不接收上游输入], [「数据流」只是同步屏障，不做真实张量运算],
  [模拟器的签名是题目给定的；自测靠 `upstreamElements` 让 Future 的使用可观测],
  [2], [融合省不掉数组分配], [收益只在任务数与中间 Future 上，实测耗时几乎不变],
  [模拟器每次都 `new double[]` 且自填随机数，调用方无法控制],
  [3], [环检测只给候选集], [`stuck` 是环上节点与受阻下游的并集，不是最小环],
  [Kahn 走不完只能得到剩余集合；定位到最小环要多遍 DFS，收益不值],
  [4], [采样周期是下界], [`Thread.sleep(10)` 实测间隔 11–13 ms],
  [JVM 定时精度；换成补偿式定时要引入额外状态，得不偿失],
  [5], [小图上优化差异淹没在噪声里], [4–7 节点、4 线程的图，A/B 差值可与 σ 同量级],
  [所以另造了 33 节点的 `graph_memory_pressure.json`，小图只作正确性证据],
  [6], [`memory_pressure` 是人工图], [不代表真实训练负载],
  [老师给的 4 张图太小，看不到调度对内存峰值的影响],
  [7], [`peak_memory_mb` 精度只有 1 MB], [小图恒为 0],
  [为与样例保持一致只能这样；真实值在 `extensions.peak_memory_bytes`],
  [8], [DOT 渲染不随程序走], [报告里的图需要手工跑一次 `dot -Tpng`],
  [让 jar 依赖 Graphviz 会在没装的机器上失败；渲染是报告构建期的事],
  [9], [`exit` 中止后 `execution_order` 不完整], [只包含已完成节点],
  [中止是用户主动行为；报告里 `extensions.aborted` 为 `true` 标明],
  [10], [只支持单机单进程], [没有分布式调度],
  [题目要求的是线程池并发，不是跨机],
)

= 十一、生成式 AI 工具使用声明

本次实验在实施与报告撰写过程中使用了大型语言模型作为辅助工具，以下按工具概况与具体辅助作用分述。

== 11.1 使用工具概况

*实验执行、代码编写与报告撰写*：DeepSeek Harness，模型为 deepseek-v4-flash，
在本地工作目录中交互，贯穿实验全过程。

== 11.2 具体辅助作用

+ 与实验者讨论并确定系统架构：调度线程模型、Future 发布顺序、并发安全方案、内存记账口径。
+ 完成了 `graph`（`Node` / `TaskType` 之外的 `ComputationalGraph`、`GraphLoader`）、
  `exec`、`monitor`、`io` 与 `test` 模块的编写。
+ 定位并修复了两处并发缺陷：线程池内部队列吃掉优先级（§7.1.1）、
  `monitor.exit()` 晚于 `future.complete()` 导致的虚假并发（§3.5）。
+ 在编码过程中提供了必要的 Java 知识讲解（Gson API、`CompletableFuture` 的发布语义、
  `volatile` 与 `AtomicInteger` 的分工）。
+ 完成了实验报告主体部分的编写。

== 11.3 补充说明

以上所有 AI 工具生成的技术方案与代码均经过实验者的实际操作验证：
每一次设计选择都通过编译（`javac --release 17 -Xlint:all,-classfile` 零警告）
与 273 项自动化测试确认，关键行为另外做了端到端手动验收
（三图无交互运行、双 `-Xmx` 对照、`exit` 中止、错误退出码）。
所有实验操作的实施、数据的采集与分析、以及最终结论的得出，均由实验者本人独立完成。
