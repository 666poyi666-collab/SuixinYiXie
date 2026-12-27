# ChatGPT 与 Obsidian MCP 批改

[分支导航](README.md) · AI-01、AI-02 · [联测记录](../验证/0.4.0.md)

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

建议诊断字段为 `documentId`、`pageIndex`、`inkRevision`、`inkUpdatedAt`、`renderedAt`、`persistedStrokeCount`、`liveStrokeCount`、`renderedStrokeCount`、`cacheHit`、`inkLoadStatus`、`inkSource`。这些是目标字段。现有[离线脚本](../../desktop/review_test.py) 验证本地渲染函数，未经过线上 RPC。
