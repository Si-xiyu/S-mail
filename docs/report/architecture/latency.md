# 本机分析链路端到端计时

应用基线 2a53769，测试与启动器 8cd36d1。仅使用合成邮件、临时 SQLite 文件库和回环 HTTP。测试保留默认调度及事务，禁用外部 LLM。一次预热后，连续三轮各十条，轮内每次创建后暂停约 3 ms，上一轮全部读回后启动下一轮。

在项目根目录使用已安装 agent/requirements.txt 依赖的 Python、JDK 23 及缓存好离线依赖的 Maven 3.9 运行 `python scripts/architecture/latency.py`。结果写入 backend/target/latency.csv，归档快照不会自动被覆盖。使用 Matplotlib 和微软雅黑运行 `python scripts/architecture/latency_plot.py` 可复算归档数据并重绘图 14。

- burst=0 为预热，其余按 burst 和 slot 分组，mail_id 关联任务及结果。每条从 createTask 调用前计到 JDBC 读回结果 JSON 后，解析与断言不计入该条总时延。
- enqueue_ms 为入队，queue_ms 为入队返回至 processOne 入口（含轮询、查询及批内排队），process_ms 含请求准备、HTTP 与事务写回，read_ms 含观察线程等待和读库。计时采用同一 JVM 的 System.nanoTime。
- 各轮前五条及十条的 P95 候选预算分别为 12、22 秒，取最近秩。三轮不代表随机到达稳态。未覆盖邮件接收、外部大模型和浏览器刷新，插桩与读回会增加开销。
