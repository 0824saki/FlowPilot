# FlowPilot · 01 单机工作流引擎

用 IDEA 打开本目录，选择 JDK 17。双击 start.cmd，看到 Started FlowPilot 后打开 http://127.0.0.1:8097 。已运行时直接访问即可，用 Ctrl+C 停止自己启动的进程。

本机 target/lib 中预放了运行依赖，脚本每次会重新编译两个主类。清理 target 后需要 Maven 能正常下载依赖和插件，可用 mvn test 和 mvn spring-boot:run。当前环境的 Maven 离线插件不齐，已用 javac 同时编译引擎与测试类，再运行 EngineTest.main 验证。也可以在 IDEA 里直接运行 EngineTest 和 FlowPilot.main。

## 第一次实验

1. 点击「运行工作流」，展开 merge，观察两个来源共有的「Java 线程池实践」只保留一条。最终 digest 应有两条。
2. 把 pick 的 text 改成 Redis。结果应只有「Redis 缓存设计」。从执行记录下拉菜单切回第一次运行作比较。
3. 把 merge 的 needs 改为 ["feedA","digest"]。此时 digest 间接依赖自己，后端拒绝整张图。点击「恢复示例」。
4. 尝试对调 feedA 和 feedB 在 JSON 中的顺序，再对调 merge.needs 的顺序，比较输出。汇合时采用 needs 的次序。

## 从哪里读代码

- src/main/resources/static/demo.json 是请求样例。POST /api/runs 提交节点数组，同步返回执行结果。GET /api/runs 获取最近完成的 20 次运行，重启清空。单个节点失败请看 steps 中的状态。
- src/main/java/flow/Engine.java 的 plan 先统计入度和下游邻接表，再从零入度节点开始逐层消除依赖。处理数量小于总数就存在环。时间复杂度 O(V+E)。
- run 按拓扑序创建 future。allOf 只等待当前节点的直接上游，thenApplyAsync 让就绪节点进入四线程共享池。execute 负责输入合并和节点计算。上游失败只跳过依赖它的分支。
- src/test/java/flow/EngineTest.java 中的 parallelBranches 利用屏障验证两个任务能同时执行。试着把测试线程池改成单线程，观察为什么失败，然后恢复。
- src/main/java/flow/FlowPilot.java 提供 HTTP 入口、并发上限、历史和本地模型适配。一次最多 32 个节点，同时最多处理 4 个工作流。仅供本机学习，未实现鉴权、持久化、调度、自动重试或整条工作流超时。

## 可选 AI 节点

如已有本地 Ollama 服务，在启动前设置环境变量 FLOWPILOT_MODEL 为已安装的模型名。把示例最后一个节点替换为下面的对象。服务只向本机 11434 端口提交上游文本，单次等待上限 45 秒。没有配置时该节点会标记为 FAILED。真实模型尚未联调。

```json
{"id":"digest","type":"AI","needs":["pick"],"text":"只根据输入标题写一句简报，不补充外部事实。"}
```

当前由人编写 DAG，AI 只参与节点计算。后续可以让模型按自然语言生成候选 JSON，经 plan 校验并由用户确认后再运行。

## 第一次自己提交代码

新增 LIMIT 节点，将 text 解释为正整数，只取上游前 N 行。先写测试，再补 Type 和 execute 的分支。验收用例包括 N=1、N 大于总行数、N=0 和非数字。非法参数应让该节点失败，下游跳过，其他分支正常完成。

下一阶段可按顺序做节点处理器接口、MySQL 保存运行及节点快照、可重试错误分类与幂等、自然语言生成候选工作流。
