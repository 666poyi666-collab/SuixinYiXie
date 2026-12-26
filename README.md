# HandNote 原生手写客户端

这是平板手写体验的第一版 Android 原型。电脑继续使用 Obsidian，平板端通过系统 PDF 渲染器打开 PDF，并读取、追加、擦除同目录的 `文件名.pdf.ink.json`。

## 当前已实现

- 通过系统目录权限选择 Obsidian 仓库
- 递归列出仓库中的 PDF
- 使用 `PdfRenderer` 渲染页面
- 手写笔输入，保存兼容现有 v3 笔迹格式的 `id`、压力、时间和归一化坐标
- 手指平移和双指缩放
- 按笔迹擦除
- 翻页和保存状态显示
- 保存前读取旁车文件，按 `stroke.id` 做三方合并，保留一端独立新增或擦除

## 构建

```powershell
cd 'C:\Users\16408\Desktop\开发\s\handnote-android'
.\gradlew.bat :app:assembleDebug --no-daemon
```

APK 位于 `app\build\outputs\apk\debug\app-debug.apk`。

## 这版的边界

目前是验证书写链路的原型。它还没有套索、分段橡皮、笔刷设置、AI 批改层、草稿区 UI 和后台同步服务。大体积旁车文件当前使用 `JSONObject` 整体解析，单文件超过 32 MB 会明确拒绝打开，避免平板因内存不足崩溃。正式使用大文件前，需要换成按页读取和按页写回的流式协议。

## 验收顺序

1. 在华为或联想平板上选择 `Documents/poyi` 的仓库目录。
2. 打开《数心第四册必刷题.pdf》或 2000 题 PDF。
3. 在页面写一笔，等待状态变成“已保存”。
4. 在电脑 Obsidian 中擦除或追加，再回到客户端检查是否能保留两端独立修改。
5. 用现有 MCP 读取同一页，确认笔迹仍能渲染。

生产仓库没有被本项目直接写入。调试安装和测试应优先使用仓库副本。
