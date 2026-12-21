# NeuroFlow

声明：此 README 为 AIGC。

把一张计算图（JSON 描述的 DAG）解析、校验，在固定 4 线程的线程池里按依赖关系并发执行，
实时采样并行度与内存占用，并执行图优化策略。完全离线运行：不使用 Maven / Gradle，
不使用数据库，唯一的第三方依赖是题目提供的 `materials/gson-2.13.2.jar`。

## 1. 运行要求

- **JDK 17 或更高**（源码用 `javac --release 17` 编译，字节码是 Java 17 版本；开发机为 JDK 25）
- **JSON 库：Gson 2.13.2**（`materials/gson-2.13.2.jar`，编译期使用，运行期已内嵌进 `NeuroFlow.jar`）
- 可选：Graphviz（只有想把 `--dot` 输出的 `.dot` 渲染成图片时才需要，运行程序本身不需要）

## 2. 直接运行

```bash
java -jar NeuroFlow.jar --graph materials/graph_simple.json --reportDir results
```

`--reportDir` 指定的目录不存在时会自动创建。一次运行会打印采样日志与一行结果摘要，
并在报告目录下写出 `results/<graph_id>_<timestamp>.json`。

指定优化策略（默认 `none`）：

```bash
java -jar NeuroFlow.jar --graph materials/graph_memory_pressure.json --reportDir results --optimize mem-release
```

做 A/B 多轮对比（4 种优化配置各跑 N 轮，写一份聚合报告，默认 5 轮）：

```bash
java -jar NeuroFlow.jar --graph materials/graph_memory_pressure.json --reportDir results --ab --rounds 5
```

额外输出 Graphviz DOT（执行顺序可视化）：

```bash
java -jar NeuroFlow.jar --graph materials/graph_simple.json --reportDir results --dot
dot -Tpng -o simple.png results/simple_parallel_<timestamp>.dot
```

### 命令行参数

| 参数 | 说明 |
|---|---|
| `--graph <file>` | 计算图 JSON 文件（必填） |
| `--reportDir <dir>` | 报告输出目录，不存在时自动创建（必填） |
| `--optimize <mode>` | `none`（默认）/ `fusion`（节点融合）/ `mem-release`（释放内存优先调度）/ `both` |
| `--ab` | A/B 多轮对比，此时忽略 `--optimize` |
| `--rounds <n>` | A/B 的轮数，默认 5 |
| `--dot` | 额外输出 Graphviz DOT 文件 |
| `--quiet` | 不打印采样日志（曲线仍写入报告） |
| `--help` | 打印用法 |

### 交互命令

程序运行期间可以在控制台输入（EOF 等价于「没有交互」，不会中止执行）：

| 命令 | 作用 |
|---|---|
| `status` | 打印当前监控快照（已耗时、活跃线程、完成节点数、内存峰值、峰值并发） |
| `exit` | 优雅中止当前执行，**仍然写出报告**（报告中 `extensions.aborted` 为 `true`） |

### 退出码

| 码 | 含义 |
|---|---|
| 0 | 成功（含 `exit` 主动中止后仍成功写出报告） |
| 1 | 图加载 / 校验 / 执行失败（环、格式错误、节点抛异常） |
| 2 | 命令行参数错误 |
| 3 | 报告写入失败 |

任何异常都会向 stderr 打印一行 `ERROR: <msg>`，并以非 0 退出码结束。

## 3. 从源码构建与测试

```bash
./build.sh      # 编译 + 打包出 NeuroFlow.jar（零警告）
./test.sh       # 编译 + 运行全部自测（273 项断言）
```

两条脚本都用 `javac --release 17 -encoding UTF-8 -Xlint:all,-classfile` 编译。
`-classfile` 单独关掉是因为 Gson 的 class 文件引用了不在 classpath 上的可选注解，
JDK 会对着第三方 class 报 `Cannot find annotation`，与项目源码无关。

`build.sh` 会把 `materials/simulator/TaskSimulator.java` 一并编译，并把 Gson 解包进 jar，
因此 `java -jar NeuroFlow.jar` 不依赖任何外部 classpath。

测试入口是 `neuroflow.test.SelfTest`（**不是** `Main`）：

```bash
java -cp out:materials/gson-2.13.2.jar neuroflow.test.SelfTest
```

自测不依赖 JUnit，用手写的断言计数器（`eq` / `fail` / `throwsException` / `throwsWithMessage`）
加非零退出码。`./test.sh` 需要在 `NeuroFlow/` 目录下执行，因为测试会读 `materials/` 下的图。

## 4. 验收运行

题目要求的验收方式：三个图，全程无人工干预（stdin 接 `/dev/null`），退出码 0 且生成全部文件。

```bash
java -jar NeuroFlow.jar --graph materials/graph_simple.json        --reportDir results </dev/null
java -jar NeuroFlow.jar --graph materials/graph_high_parallel.json --reportDir results </dev/null
java -jar NeuroFlow.jar --graph materials/graph_complex.json       --reportDir results </dev/null
```

## 5. 输出报告

每次运行写出 `results/<graph_id>_<timestamp>.json`，格式对齐 `materials/results/sample_report.json`：

```json
{
  "graph_id": "simple_parallel",
  "total_time_ms": 198,
  "execution_order": [
    { "node_id": "A", "start_time_ms": 1797491125939, "end_time_ms": 1797491126042,
      "duration_ms": 103, "output_size": 16384 }
  ],
  "performance_metrics": {
    "peak_memory_mb": 0,
    "max_concurrency": 2,
    "avg_thread_utilization": "28.75%",
    "parallelism_curve": [
      { "timestamp_ms": 0, "active_threads": 0, "finished_nodes": 0 }
    ]
  },
  "extensions": { "peak_memory_bytes": 262144, "pool_size": 4 }
}
```

几处容易写错的字段约定：

- `start_time_ms` / `end_time_ms` 是**绝对 epoch 毫秒**，`duration_ms` 是两者之差
- `output_size` 是**元素个数**（`128 × 128 = 16384`），不是字节数
- `avg_thread_utilization` 是**字符串**（如 `"28.75%"`），分母是线程池大小
- `peak_memory_mb` 做整数截断；真实字节数在 `extensions.peak_memory_bytes`
- `execution_order` 按 `start_time_ms` 升序、同值再按 `node_id` 排序
- 新增信息全部收在同级的 `extensions` 对象里，不改动机检要读的两层字段

`--ab` 会另外写出一份聚合报告 `results/ab_<graph_id>_<timestamp>.json`，
含每种配置的 `mean / std / min / max` 与每轮原始值。

`results/` 下的组织方式：

```
results/
├── <graph_id>_<timestamp>.json      每次运行的报告
├── <graph_id>_<timestamp>.dot       --dot 的执行顺序图（可选）
├── ab_<graph_id>_<timestamp>.json   --ab 的聚合报告
└── experiments/
    ├── xmx/                         双 -Xmx 对照（证明 peakMem 与 -Xmx 无关）
    └── logs/                        采样日志原文与它引用的报告
```

## 6. 目录结构

```text
src/neuroflow/
├── Main.java               CLI 入口
├── cli/                    stdin 线程：status / exit / EOF
├── graph/                  图模型、JSON 加载与校验
├── exec/                   任务封装与并发调度（含两种调度策略）
├── monitor/                计数器、10 ms 采样线程、内存账本
├── optimize/               节点融合
├── io/                     JSON 报告与 Graphviz DOT 输出
└── test/SelfTest.java      273 项断言

materials/                  题目提供的材料：4 张图、Gson 2.13.2、TaskSimulator、
                            sample_report.json；外加自造的 graph_memory_pressure.json
```

## 7. 已知限制

- `TaskSimulator` 的方法签名是 `(int[] dims, int ms)`，**不接收上游输入**。
  因此 `Future.get()` 在本项目中是同步屏障语义，返回值不参与计算；
  自测用 `upstreamElements` 记录从上游取到的张量元素数，让 Future 的使用可观测。
- 节点融合省不掉数组分配（模拟器每次都 `new double[]` 并自填随机数，调用方无法控制），
  收益体现在任务数与中间 Future 上。
- 环检测抛出的是「环上节点 + 被环阻塞的下游节点」的候选集合，不是最小环。
- 采样周期 `Thread.sleep(10)` 的实测间隔为 11–13 ms，是下界语义。
- 内存账本只统计张量有效载荷（`len × 8` 字节），不含 `TaskSimulator` 的临时数组与对象开销。
- `--dot` 只输出 `.dot` 文本，渲染成图片需要另跑 `dot -Tpng`；程序运行时不依赖 Graphviz。
