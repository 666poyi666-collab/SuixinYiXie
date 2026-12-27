# Obsidian AI Bridge 0.2.0

电脑端插件，配合 PDF 直写 0.5.31 使用。按仓库路径与 PDF 物理页生成只读批改快照。服务与个人凭据沿用本机配置。批改写入、错题重做与翻阅原书各用独立操作。读取不会启动恢复、写入笔迹或切页。

## 读取方式

- 优先传完整仓库相对路径，页码从 1 开始。仅只读渲染允许唯一短文件名。重名时使用返回的候选路径，根目录写作 `./文件.pdf`。不能按印刷页码自动推测 PDF 页码。
- `render_page` 返回图片及文字元数据，`render_page_image` 返回纯图片并在 MCP 元数据附带 pageInfo，`render_page_card` 返回同一张图片和卡片数据。大图避免额外复制。需要诊断请用第一个入口。
- `get_active_view` 只查询当前视图。指定别的页面时直接调用上述三种工具。使用同一版本、尺寸、格式与质量才能比较图片字节。
- 可选参数 `inkRegion` 使用左上角为原点的归一化坐标，统计中心线与矩形相交的笔及其中的单点，图片仍保留整页。若调用端还未更新参数列表，先看全页和十段纵向分布。分段计数会重复包含跨段的笔。须看图核实，不能根据笔数判定作答。

```json
{
  "path": "books/lab.pdf",
  "page": 1,
  "width": 1200,
  "inkRegion": {"x0": 0.1, "y0": 0.1, "x1": 0.9, "y1": 0.4}
}
```

## 快照规则

[快照模块](src/ink-snapshot.ts) 每次读目标旁车，按内容摘要和物理页复用解析结果，上限 16 页及约 8 MiB 序列化文本。未提交的有效电脑编辑优先，其次取待保存文档，再取磁盘。擦除后的空页同样有效。先后核对 PDF、旁车、批改层、在途编辑与已知版本要求，未知副本不会合并回去。平板尚未发送的修改无法从电脑获知。

[合成队列](src/ink-review.ts) 同时接纳最多 6 个请求，串行渲染。每次尝试前检查 12.5 秒等待预算，短暂错误最多尝试 3 次。该预算不限制已开始的单次渲染。底图来源由 source 与 backdropSource 表示，笔迹来源看 inkSource。禁止仅凭 source 判断是否有手写。

| 观测项 | 意义 |
| --- | --- |
| documentId、pageIndex | 仓库内路径摘要、从 0 开始的页索引。移动文件会改变标识 |
| inkRevision、pageInkHash | 文档版本或目标页摘要、目标页记录摘要。修改后即使笔数相同也要检查后者 |
| inkUpdatedAt、renderedAt | 磁盘修改时间与合成时间。未落盘或无来源时前者为空 |
| persistedStrokeCount、liveStrokeCount、renderedStrokeCount | 磁盘、已加载内存、实际叠加的笔数。不可观测值为空 |
| inkLoadStatus、inkSyncStatus | loaded、empty_page、no_sidecar 分别表示有笔、已读空页、没有主旁车。matched 仅代表匹配已知请求，unknown 与 unconfirmed 不能保证远端最新，local_pending 代表电脑还有未提交编辑 |
| cacheHit、backdropCacheHit | 旁车解码页复用、PDF 底图复用，均不能证明远端同步完成 |
| attempts、queueMs、elapsedMs、imageBytes | 服务器尝试次数、排队与总处理毫秒数、图片字节数，不含公网传输 |

同名返回 ink_ambiguous，页码错误返回 ink_page，区域错误返回 ink_region。写入未稳返回 ink_sync_pending，分歧或证据不足返回 ink_conflict、ink_unconfirmed。无效笔迹、文件异常、插件离线、渲染失败和缺笔分别返回 ink_invalid、ink_read_failed、ink_unavailable、ink_render、ink_partial。队列过载返回 ink_busy。出错时不返回空白答案图。

## 构建和隔离回归

先依照[项目构建说明](../../docs/构建与验证.md)生成 PDF 直写隔离包。然后在本目录运行以下命令。使用项目锁文件，装包前确认所在目录为开发副本。

```powershell
npm ci
npm run typecheck
npm test
npm run build
node --check dist/main.js
python -X utf8 tests/prepare-lab.py --help
```

[测试生成器](tests/prepare-lab.py) 接收一个尚不存在的实验目录，可选 --app 指定本机对应的 Obsidian 应用归档，--maths 与 --exercises 接收带配套旁车的两份已知 PDF 副本，--large 接收较大旁车副本。省略真实样本仍可跑合成回归。真实样本的预期值锁定在本次基线，换样本后需要重新核验。

通过独立应用数据目录启动实验实例，只载入生成的 ReviewLab。隔离服务禁用公网。检查 ReviewLab/.obsidian/test-results.json 最后一步 PASS。测试插件会修改合成页，绝不能放进正式库。勿提交实验目录、完整请求、带授权的图片链接、插件设置或真实笔迹。

[本次部署与结果](../../docs/验证/电脑插件-0.2.0.md) · [恢复步骤](../../docs/发布与恢复.md)
