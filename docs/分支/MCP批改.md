# ChatGPT 与 Obsidian MCP 批改

[分支导航](README.md) · AI-01、AI-02 · [正式回归](../验证/电脑插件-0.2.0.md) · [接口与错误码](../../plugin/obsidian-ai-bridge/README.md)

目标是按完整路径和指定 PDF 物理页读取最近可验证的答案。桌面 AI Bridge、桌面 PDF 插件与平板写入处于不同进程，平板未同步的内存笔迹无法由电脑直接读取。

## 回归场景

| 文件 | 目标 | 要验证的异常 |
| --- | --- | --- |
| 数心第四册必刷题 | 物理 5、6 页，第 8、9 题 | 非当前页曾得到零笔，区分原文正常和手写层读取失败 |
| 2000 题整册合订本 | 物理 257、258 页，对应书本 250、251 页 | 第 993 与 995 题同页，分别核对两块区域。不能只看整页计数 |
| 化学课后作业 | 测试副本物理第 1 页 | 检查跨科后同一页面编号不读到其他文件 |

1. 每次选择相同版本的副本，记录源端最后提交、目标端文件版本及视图状态。测试同名路径、当前页、非当前页、文档关闭和同步未到达。
2. 对照 `get_active_view` 和 `render_page`、`render_page_image`、`render_page_card`。不能要求用户切到目标页。分别新增、擦除、修改后重读，按实际笔 ID 和区域判断。题号锚点只能用于定位，不能把它当成答案区域边界。
3. 记录来源 `pdf-ink-view`、`pdf-ink-native-review` 或缓存路径。比对当前画布与底图是否同一版本，识别已写入 PDF 的笔以避免重复合成。
4. 真空白、加载失败、源版本较新但目标未到达、版本不可知分别返回。RPC 出错记录请求类型、页、尺寸、耗时和重试结果，不把偶发错误直接归因于图像体积。

## 正式链路

2026-12-27 起，正式 AI Bridge 0.2.0 与 PDF 直写 0.5.31 使用 reviewProtocol 3。先看文件完整路径、物理页码、inkSource 与 inkLoadStatus，接着核对 inkRevision、pageInkHash、inkSyncStatus。source 是渲染来源，不能单独证明笔迹是否新鲜。

- [路径解析](../../plugin/obsidian-ai-bridge/src/path-resolution.ts) 只为只读入口展开唯一文件名。重名需完整路径，仓库根目录可写 ./文件.pdf。文档按路径识别，物理页从 1 开始，诊断 pageIndex 从 0 开始。
- [版本选择](../../plugin/obsidian-ai-bridge/src/ink-snapshot.ts) 使用有效的电脑未保存编辑或待保存文档，否则重新读磁盘并按内容摘要复用解码页。检查文件状态、当前笔、写入事务、历史副本、冲突与版本证据，合成后再核一遍。不把历史笔并回当前页。
- [批改合成](../../plugin/obsidian-ai-bridge/src/ink-review.ts) 给 PDF 插件提供只含目标页的快照，避免旧画布上的底图或标记决定笔迹来源。核对页码与合成笔数。当前视图、三种渲染入口和图片读取共用处理。
- [区域诊断](../../plugin/obsidian-ai-bridge/src/ink-region.ts) 支持可选 inkRegion 与十个纵区。旧调用端可能尚未显示新参数，此时可直接用整页图像。单点、区域外书写、相邻题共用草稿区均需看图识别。
- [离线脚本](../../desktop/review_test.py)、[独立实例测试](../../plugin/obsidian-ai-bridge/tests/fixture-plugin.cjs)和正式线上读取分别留证。失败时保留请求时间、参数、错误码和重试结果。不得保存授权链接和原始响应。
