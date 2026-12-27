# 六科学科中心

[分支导航](../README.md) · SUB-01 · [原入口方案](../../subject-entry/README.md)

书库和阅读页共用一个入口。当前数据来自已授权目录下的本地文件，索引构建见 [VaultIndex](../../../app/src/main/java/local/poyi/handnote/VaultIndex.java)，筛选与定位见 [SubjectCatalog](../../../app/src/main/java/local/poyi/handnote/SubjectCatalog.java)，面板见 [SubjectPanel](../../../app/src/main/java/local/poyi/handnote/SubjectPanel.java)。

| 科目 | 功能 | 本轮限制 |
| --- | --- | --- |
| [语文](语文.md) | 篇目与新篇安排 | 未实现排期算法和评分 |
| [数学](数学.md) | 按题跳转、错题、笔记 | 错题只读，未同步评分 |
| [英语](英语.md) | 词族、预习词汇、题册 | 没有回写单词熟悉度 |
| [物理](物理.md) | 讲义、笔记 | 未连接课程平台 |
| [化学](化学.md) | 学习与做题索引 | 打开不计完成轮次 |
| [生物](生物.md) | 原文与做题入口 | 尚未迁移完整导图和复习队列 |

## 共用验收

- 读索引期间书库仍可用。索引缺失、解析失败、目标文件待同步与无匹配分别可辨识。资料更新后重新扫描。
- 按完整仓库路径找题，以物理页落位。横竖屏、同页多题、同名讲义与缺页均测试。无可靠来源时不根据标题自动判定已经学习。
- 书写中不抢笔，离页前保护本地修改。保存失败时停在原页。跨科返回核对讲义、页码、缩放与视口。
- 入口实际可用不等于原插件完整迁移。正式进度写回需要各科系统分别定义动作、去重、授权和回执。测试操作不进入个人学习记录。

回归见 [SubjectCatalogTest](../../../app/src/test/java/local/poyi/handnote/SubjectCatalogTest.java)。
