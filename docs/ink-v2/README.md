# 随心一写 · 书写引擎实施计划（原评审稿）

> 2026-12-27 更新：本人已确认合并开发。本文保留原评审边界，已实施内容与未验证项见[联测记录](../../README.md)。

2026-12-27，基于安卓工程提交 `86ac09d`、电脑 PDF 直写插件和本机《StarNote 1.5.5 笔迹数据与书写引擎技术方案》1.0。参考方案是工程分析，不能代表官方产品规格。本次只交付计划及合成数据，不改应用、插件、仓库、已安装版本或现有笔迹。

**建议只批准第一阶段 S0–S3。** 先锁定输入与旧笔迹，再修身份，独立验证钢笔 V2 全量轮廓，最后在隔离副本里接上两端。S4 增量绘制、S5 圆珠笔、S6 荧光笔各自验收。只要新笔在电脑或 MCP 中不能正确重放，就保持试验开关关闭。保留原有界面布局。

## 1. 先固定输入与验收

[输入夹具](input-cases.json) 为 18 组、821 个合成事件。[笔宽样例](width-examples.json) 含 9 个标量结果、4 个窗口边界。均为拟议测试输入与预期，未运行新引擎。测试配置便于手算，不能当成华为出厂笔参数。

每条事件依次为动作、指针 ID、事件毫秒、归一化 x/y、压力。默认手写笔，fingerIds 标出手指。进入一笔后时间相对该笔 DOWN 重置。页面宽 1000 U，高 1400 U。真实文档高为 1000 × PDF 页高 / 页宽。U 是页面单位，宽度均为直径。所有阈值是建议的首轮验收线，需用真笔复核。

| 用例 ID | 断言 | 阶段 |
|---|---|---|
| straight、circle | 直线最大法向偏差 ≤ 0.05 U，恒压直线中段不振荡。圆的半径最大偏差 ≤ 2 U、首尾距离 ≤ 0.1 U | S2 |
| fast-cursive、slow-jitter、return | 快写保留主要转折（原轨迹显著度 ≥ 10 U 的峰谷数量一致）。慢写中间 80% 的法向均方根 ≤ 输入的 80%。折返最远点 x ≥ 258 U | S2 |
| pressure-ramp、zero-pressure、same-position-pressure | 关闭收笔修饰测宽度。递增递减不反转，峰值落在第 58–62 号输入附近（从 0 计）。零压不当缺值，宽度 ≥ 0.4 U。同坐标压力峰 0.92 保留，无零长法向除零 | S1–S2 |
| single-dot、same-time、out-of-order | 单点一个圆点，同毫秒合法，倒序点留诊断、计算只接收 [0,9,16]。输出禁止 NaN、无穷和负半径 | S1–S2 |
| cancel-resume、split-contact、held-finger | 取消不提交，重复 UP 不二次收尾。两次接触形成两笔，不能连线。仅笔指针 1 产生笔迹 | S1 |
| outlier-return | 孤立远跳后立即回归时保留原始记录，中心线 x ≤ 125 U。与快速连写、折返配对，禁止仅凭距离删除笔画 | S2 |
| dpi-replay、no-time-division | 同一笔分别用 160/240/320/400/480 dpi、0.75/1/2/4 倍显示。每组几何必须一致。与 straight 只差事件间隔，比较修饰前的逐点局部宽度 | S2–S3 |
| profile-switch | 第 7 号事件前选择下一笔荧光笔。本笔仍是钢笔，保存 t=pen、w=2，下一笔才用新配置 | S1 |

另补参数化用例。压力缺失、负值、非有限、超量程分别测试，不向 JSON 写非法数值。单笔逐点、整批、随机分包（固定种子 20261227）重放相同输入。异常跳点和起收笔判定均属自研，允许先关闭单独测量。

### 两端比较方法

1. 同一输入、相同页面比例、同一冻结配置。先比笔数、顺序、断笔位置、点笔标志与笔型，任何一项不同直接失败。输出未平滑压力、滤后压力、局部宽度和最终几何，逐层定位。
2. 局部公式用双精度与 [数值样例](width-examples.json) 比较，绝对误差 ≤ 1e-6 U。中心线按归一化弧长重采样 257 点，保留端点和转折，单点另比圆心和直径。中心线最大欧氏偏差 ≤ 0.10 U，直径最大误差 ≤ max(0.03 U，参考直径 × 2%)。
3. 对轮廓按 ≤ 0.02 U 弦误差展平，比较双向最大点至线段距离 ≤ 0.15 U。另验封闭、朝向、分段数量、包围盒与填充规则，避免折返处挖空。比较的是绘制前几何，抗锯齿仅作视觉复核。初版基准须经人工审查并固定版本，禁止用被测端实时生成自己的预期。
4. 同一新笔在平板、电脑、非活动页批改视图分别重开，核对页号、ID、笔型、点序列及几何。现有 `.pdf.ink.json` 为唯一权威交换文件。未触及的笔、其他页、saved、scratch、未知字段保持原值。旧笔按原版基线回归，无须强制旧版与新钢笔同形。
5. 真实回归只用隔离副本。数心 PDF 5、6 页，2000 题 PDF 257、258 页，加一份约 56 MB 笔迹。按完整路径区分同名文件。第 993 题需核对区域内笔迹 ID 和范围，整页计数无法替代。禁止在原讲义落测试笔，禁止把同步中的仓库当试验目录。

## 2. 定位与接口

安卓基目录 A 为 `app/src/main/java/local/poyi/handnote/`，测试基目录 T 为 `app/src/test/java/local/poyi/handnote/`。电脑端 D 为同级工程树 `../obsidian_plugins/pdf-ink/`，共享库 L 为 `../obsidian_plugins/handnote-linked/src/ink/`。

- A/ReaderScreen.java 第 56、138 行把普通笔写成“钢笔”，A/PdfInkView.java 第 213 行把所有非荧光笔写为 ballpoint。第 130–159 行预览和回放均用恒定宽度。第 252–253 行仅比较坐标，丢失原地增压。
- D/src/main.cjs 的 inkPixelWidth 和 brushStroke 用书写区域的像素宽度折算 zoom。A/PdfInkView.java 第 216 行只存相对缩放手势倍数。D/src/ink-engine.js 的 inkSample、penOf、retainPressurePeak 已支持页宽 1000、按笔型配置及同位置压力峰。L/stroke-builder.ts 已有稳定前段与尾部逻辑，优先复用接口，不能假定其数值等同参考公式。
- Android 当前把倾角和方向存进 tx/ty，历史样本写 0。电脑库按两轴倾角使用。首轮宽度关闭倾角，把旧槽原样透传，不猜测参考文件 A/B 的意义，不把弧度直接当作角度。

### 拟议接口（伪签名，Java 兼容普通不可变类）

```text
PenProfile(kind, colorARGB, widthU, tuningKey)      // 唯一活动配置
ToolState(activePen, interaction)                 // 橡皮为交互模式
PenSpec(kind) -> (labelResource, wireType, algorithm)
freeze(activePen, capture) -> StrokeSpec          // DOWN 时冻结，含颜色、宽度、标定版本
decodeV3(stroke, page) -> (StrokeSpec, Sample[], legacyPolicy)
encodeV3(id, StrokeSpec, acceptedSamples) -> V3Stroke
Capture(pageHeightU, surfaceWidthPx, densityDpi, displayScaleX, displayScaleY)
Sample(xU, yU, tMs, pressure?, aux1?, aux2?)
Config(w, m, sP, sV, a, I, L, U, smoothLevel, start, end, outlierPolicy)
build(Sample[], StrokeSpec, Config, phase) -> Geometry
Geometry(sampleIndex[], pressure[], localWidthU[], centerXY[], diameterU[],
         outlineXY[], commands[], bounds, dot, diagnostics[])
Command = MoveTo | LineTo | Close | Fill | Circle
append(state, batch, phase) -> (nextState, stableThrough, replaceFrom, tailGeometry)
```

build 对相同输入给出相同输出，不读时钟、Android、偏好、JSON、Canvas 或随机 ID。phase 区分 LIVE、FINAL。输入层处理 DOWN/MOVE/UP/CANCEL 与多指事件，适配层负责坐标、单位、缺省值和序列化。计算层只返回几何和无平台绘制指令，颜色及混合模式由绘制适配器应用。宽度与中心线通过 sampleIndex 对回采样点。

**笔型唯一映射**。钢笔 → pen → FountainV2；圆珠笔 → ballpoint → 自研 Ballpoint；荧光笔 → highlighter → ConstantMarker。后两种沿用现有兼容路径直到各自阶段。橡皮不生成笔。工具栏、当前笔宽、预览、写回都读同一份冻结配置，擦除后恢复原笔。历史 ballpoint 不批量改为 pen。未知类型只读保留并提示，禁止猜映射。

**版本与单位约束**。保持 v3 字段集合和 engine/input 既有语义。先在副本统计 penProfile 取值及读写保留情况。暂定试验由独立开关和固定配置驱动，不在正式仓库启用。若现有字段不能唯一识别算法版本，需单独确认是否允许给已有 penProfile 字段增加命名值并由双端识别。未确认前不扩展字段和值域，不用当前设备偏好重画历史笔迹。未确认持久化版本前，不开放逐笔可变的压力参数。

## 3. 书写计算边界

### 参考方案第 5.3 节可复核的局部关系

```text
P = clamp(validPressure, 0, 1)
B = max(w * P^(2*sP), m)
d = (160 / dpi) * hypot(dx / displayScaleX, dy / displayScaleY)
Gv = 1 - 0.6 * sV * atan(0.06 * max(0, d - U))
Ga = (a > 0 && L > 0 && I < d && d <= L) ? 1 + a * (1 - d/L) : 1
W = clamp(B * Gv * Ga, m, (1+a) * max(w,m))
N = clamp(trunc(smoothLevel * 50), 1, 50)
```

假设 U ≥ 0，sP、sV、a、smoothLevel 在 [0,1]，0 ≤ I ≤ L，w > 0，0 < m ≤ w，dpi 与缩放为正。角度使用弧度。d 是归一化相邻位移，不除以时间。首点 d=0。N 只给窗口点数，无法推出滤波权重。这里的 Marker 三档规则不用于荧光笔。产品 type 与内核 type 分开处理。

### 随心一写拟议规则，待标定

- 把坐标归一化后转为页单位，x 乘 1000，y 乘页面高。新笔在 DOWN 固定书写面宽度及坐标变换。可复现实验先用虚拟参考面 dpi=160、两个缩放为 1，dx、dy 取页单位差，保证重放与显示设备无关。设备标定单独实验，记录所有输入。真实 dpi 与屏幕缩放只用于采集适配，不能让当前查看设备改变历史笔宽。先对照电脑 zoom 定义，暂不改原文件。
- 零压力保留，缺压用单独标记和可配缺省值，sP=0 规定压力因子为 1，避免零的零次幂歧义。相同坐标变压保留压力序列，构轮廓时合并零长段。首版可关闭压力滤波，单测先核对局部数值，再验证滤波和过渡。
- 全量路径先做有限邻域的对称加权平滑，偶数 N 固定左少右多，端点截断并重新归一化。折返点与首尾锚定。连续相同点压缩后无有效切线则画圆点。中心线左右按半径偏移并做圆连接、圆端帽，锐角限制外扩，回折分段取并集，避免零长法向及内侧破洞。首轮不引入未标定样条预测。
- 起收笔只预留 start/end 的长度、强度和开关。自研候选用端部距离的 smoothstep 插值，限制在最多 8 个采样内，强度为 0 时恒等。短笔、单点关闭，修饰后仍夹在宽度上下界。平滑权重、异常点阈值、端部曲线各自独立测试。只对立即回归的孤立远跳尝试暂缓一个采样，未经验证不自动删原点。
- 圆珠笔 S5 自研候选。令 q=clamp(P,0,1)，s 为压力灵敏度，v 为速度灵敏度，M=w×(1+最大增宽比例)，m 为最小宽度。低于中压时 C=w−(w−m)×(1−2q)，高于中压时 C=w+(M−w)×(2q−1)。最终宽度 clamp(((1−s)×w+s×C)×(1−0.25×v×d/(d+8)), m, M)。s、v 在 [0,1]，d 沿用归一化位移。0.25 和 8 是待测设计值。覆盖轻中重压、开关归零、单调与界限，不声称复刻参考圆珠笔。
- 荧光笔 S6 采用等宽、圆端帽、单笔统一透明度。电脑现有 opacity=0.32、批改视图 multiply，安卓当前 82/255。先对齐混合方式与同一笔自交只合成一次，两笔交叠独立合成。验证印刷黑字可读和重复渲染不变深。

## 4. 按文件分步交付

列为新增的文件在批准后才建立。所有步骤均可单独撤回，回退代码和开关，不回滚用户笔迹。

| 步骤 | 文件与修改点 | 主要风险和验收 |
|---|---|---|
| S0a 名称 | 新增 app/src/main/res/values/strings.xml 的 app_name。AndroidManifest.xml、A/LibraryScreen.java、A/MainActivity.java 统一引用“随心一写”，README 更新。保留包名、签名、已有偏好与目录 | 升级后检查桌面名称、书库栏、错误弹窗，原目录授权、星标、最近阅读仍在。独立于引擎提交 |
| S0b 基线 | 新增 T/FixtureReplayTest.java、D/tests/sxxy-baseline.cjs，读取本目录两份 JSON。对照 D/src/ink-engine.js 的 geometry、inkAppearance 及 L/stroke-builder.ts、outline.ts 生成旧版几何快照 | 冻结旧样本和预期，避免把原有差异当成新回归。记录旧笔显示、同页顺序、缺压、页高及 zoom 差异 |
| S1 身份和采样 | 新增 A/ink/PenProfile.java、PenSpec.java、StrokeSpec.java、InputSession.java、A/InkV3Adapter.java。A/ReaderScreen.java 去掉重复笔型名称与配置判断。A/PdfInkView.java 只转交触控和显示，不硬编码 t。A/ReaderSession.java 管理活动笔与冻结时机。T/PenIdentityTest.java、InputSessionTest.java | 新钢笔存 pen，旧 ballpoint 原样，橡皮不写入。profile-switch、held-finger、断触、同坐标增压、历史样本时序。S1 暂保留原先恒宽绘制，和 S2 分开定位 |
| S2 纯计算 | 新增 A/ink/Sample.java、EngineConfig.java、FountainV2.java、Centerline.java、Outline.java、Geometry.java。新增 T/FountainV2Test.java、GeometryTest.java。只实现钢笔全量 build | 9 组数值、4 个窗口、输入夹具、锐角、短笔、零压力、异常值。压力/位移单变量改变，逐层记录误差。禁止在纯计算包依赖 Android 或 JSON |
| S3 接入和跨端 | 新增 A/InkPainter.java 将轮廓转成 Canvas 指令。A/PdfInkView.java 预览与回放调用同一 build。A/InkPage.java、InkStore.java 只核查原值保留。电脑侧先用 D/tests/sxxy-geometry.cjs 和独立模块 D/src/sxxy-fountain.js 做对照。D/src/ink-engine.js 仅在已确认可识别新笔时接入。D/src/pdf-review.js 和 pdf-review-native.js 核查视图和非活动页路径 | 回放时不重复施加压感，撤销重做、擦除命中、裁切、放大缩小与重新打开一致。验证不同 DPI 和完整工作流。跨端识别方式不明确时停止生产接入 |
| S4 增量渲染 | 新增 A/ink/IncrementalStroke.java、T/IncrementalParityTest.java，调整 A/InkPainter.java 和 A/PdfInkView.java；对照 L/stroke-builder.ts 的稳定前段及 D/src/ink-engine.js 的 liveSvgUpdate | 从整笔重算切到尾部更新，单点、随机分包和整批结果对照 S2。抬笔后无整字跳动，另测延迟 |
| S5 圆珠笔 | 新增 A/ink/Ballpoint.java、T/BallpointTest.java，扩充 PenSpec、ReaderScreen 和电脑试验适配 | 独立参数，不套用钢笔。验证 min/max、灵敏度、不同 DPI、快速连写，旧圆珠笔保持原样 |
| S6 荧光笔 | 新增 A/ink/ConstantMarker.java、T/MarkerTest.java，调整 InkPainter，复核 D/src/ink-engine.js、pdf-review.js 的透明合成 | 不随压力变化，端帽、自交、跨笔叠加和重开后颜色一致 |
| 延后 | 可再生二进制缓存、分段橡皮、套索、图层、识别 | 不在本轮写入第二份业务数据。日后删除缓存后仍能仅由 v3 文件恢复 |

## 5. 增量绘制单独验收

冻结笔型、页面变换和算法配置。把已完成轮廓与可修正尾段分离，最新原始落点先显示临时段。每次仅修订受影响的中心线、宽度和连接处。保留原始输入供验证，不在每帧反序列化整页或重画全部已完成笔迹。

- 初定尾段上界 K=N+2+8+1，分别覆盖平滑、相邻切线、端部和待确认跳点。N=10 时 K=21，最大 61 个采样。有限窗口以外存在依赖时必须重新推导上界。端点、回折和自交另测。
- 采用维护前缀和或滑动加权和的有限窗口。每批 b 个新点的目标工作量 O(b+K+新增轮廓顶点数)，单个新点额外工作区 O(K)，整笔输入和已定几何 O(n)。逐帧记录实际访问点数、尾部起点、重建原因。若实现逐点扫描整个窗口，按真实 O((b+K)N) 报告。
- 仅在历史点被改、笔配置或计算坐标系变更、版本变化、编辑导致缓存失效或增量状态校验失败时整笔重建。单纯显示缩放复用页几何。UP 正常只修尾部，CANCEL 丢弃未提交预览。断触不跨段连接。
- 固定 128、1024、8192 点三种长度，每种预热后 30 轮，记录 p50/p95/p99。华为真机目标为单点计算加尾部几何更新 p95 ≤ 1 ms，千点后无与总笔长线性增长的重算，事件到首个含该点的应用帧提交 p95 ≤ 1 个实测刷新周期，p99 ≤ 2 个周期。提交耗时与笔尖到屏幕发光延迟分开报告，后者须用高速摄影测量。模拟器只验功能与复杂度。
- 对每个前缀比较增量与全量 LIVE，结束后与全量 FINAL 比较。冻结区不改动，同平台几何偏差 ≤ 1e-4 U。未达标时保留全量对照路径，不宣称达成低延迟。

## 6. 审批范围

建议优先确认 S0–S3 的隔离验证，名称变更独立提交。保留原包名和 v3 文件。跨端算法版本识别须在启用正式写入前单独核实。未确认前不修改任何书写引擎、不发布插件、不安装新版本。
