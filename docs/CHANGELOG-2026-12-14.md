# XVideoDownloader 变更说明

**变更范围**：`4843dcf` → `dbb7925`（7 次提交）
**变更日期**：2026-12-14
**影响模块**：`TweetParser`（解析器）、`VideoCard`（卡片 UI）、`VideoDownloader`（下载器）、`MainActivity`（剪贴板/接线）

---

## 一、功能总览

本次迭代完成三大块：

1. **解析能力扩展**：内置第 4 解析通道（cobalt）、支持静态图片（原图直链）、支持"音频推文"（波形视频，天然兼容，无需改动）
2. **卡片 UI 重构**：图片/视频统一方形网格、全屏浮窗预览（图片大图 + 视频播放器）、底部行统一为「分辨率选择（左）+ 下载按钮（右）」
3. **下载体验**：单图/批量/混合一键下载，聚合进度显示，按所选分辨率下载

---

## 二、分提交明细

### 1. `4843dcf` 内置 cobalt 通道 + 剪贴板历史去重

**TweetParser.kt**
- 内置公共实例 `cobaltapi.cjs.nz` 作为默认第 4 通道，与 fxtwitter / vxtwitter 并行竞争（`select` 最先成功者胜），零配置生效
- 设置页自定义 cobalt 后端改为**叠加通道**（与内置实例同时竞争）
- 修复竞争循环错误归因 bug：通道被取消后索引错位导致失败信息张冠李戴（`attempts[idx]` → `pending[idx].first`）

**MainActivity.kt**
- 新增解析历史持久化（DataStore `parsed_history`，上限 200 条，成功/失败都记）
- 修复「打开 app 自动解析剪贴板残留链接」：双重去重（本会话 links + 历史集合）
- 修复两个冷启动竞态：
  - 窗口焦点钩子早于 DataStore 历史加载 → 历史加载完成后**补查一次**剪贴板
  - `rememberUpdatedState` 需重组后才更新，同步调用读到旧值 → 去重判断**直读状态变量**

> ⚠️ 开发注意：Compose 中「LaunchedEffect 内同步调用回调 + rememberUpdatedState」是隐蔽坑，回调需直读状态变量。

### 2. `863f967` 支持静态图片下载

**TweetParser.kt**
- `ParseResult` 新增 `photos: List<PhotoItem>` 字段
- 四通道全部收集 `photo` 类型媒体，URL 升级原图直链（`?name=orig`）
- 纯图片推文不再抛「没有可下载的视频」，返回图片结果；图文混合两者都返回
- cobalt picker 响应中的 photo 类型也识别

**VideoDownloader.kt**
- 新增 `downloadPhoto` / `downloadPhotos`：存 `Pictures/XVideoDownloader/`，扩展名自动识别（jpg/png/webp），文件名 `X图片_<tweetId>_<序号>.<ext>`
- `DownloadUi` 新增 `location` 字段 + `ids` 多任务列表

**VideoCard.kt**
- 图片网格渲染（按原始宽高）、每张独立下载角标

### 3. `8a90cab` 一键下载全部图片

- `downloadPhotos` 批量入队 DownloadManager
- `DownloadUi` 支持多任务 id 列表，`queryStatus(List<Long>)` 聚合：**平均进度，任一失败即失败，全部完成才算完成**
- 保留 `DownloadUi(id, ...)` 单任务次构造兼容视频路径

### 4. `b526459` 方形网格 + 浮窗预览

**VideoCard.kt（布局重构）**
- 图片改为**方形缩略图一行 3 个**网格（`chunked(3)` 补空位等宽），卡片高度大幅缩小
- 点缩略图弹**全屏大图浮窗**（`ContentScale.Fit` 完整比例，9:16 竖图不再被裁切），浮窗内可直接下载原图
- 视频播放从卡片内嵌 ExoPlayer 改为**全屏浮窗播放器**（自动播放、退出即释放），封面区仅保留海报 + 播放键 + 时长

### 5. `2897b1a` 图文混合统一网格

- 混合推文（视频+图片）不再用「大封面 + 图片小节」两段布局，改为 `MixedGrid`：**视频是第一个方形格子**（海报 + 居中播放键 + 时长角标），与图片格并列一行 3 个
- 点视频格 → 视频浮窗；点图片格 → 大图浮窗
- 纯视频推文保持大封面（`CoverArea`），纯图片保持 `PhotoGrid`

### 6. `192de7f` 下载入口合并 + 视频格角标

- 混合推文：视频格新增右下角下载角标（直接下载最高画质），时长角标移至左下避免重叠
- 画质行按钮图标区分：混合 = 播放列表图标（下载全部），纯视频 = 下载图标
- 混合推文选画质后 = 视频（所选画质）+ 全部图片一起下载，`DownloadUi(listOf(videoId) + photoIds, "全部")` 聚合进度

### 7. `dbb7925` 底部行交互定型（当前版）

**所有卡片底部统一为一行：**

| 卡片类型 | 左侧 | 右侧 |
|---|---|---|
| 纯视频/音频 | 分辨率 pill「1280p 高清 ▾」可点击 | 下载按钮：按所选分辨率直接下载 |
| 图文混合 | 同上 | 下载按钮：所选分辨率视频 + 全部图片聚合下载 |
| 纯图片 | 静态 pill「原图 · N 张」 | 下载按钮：一键下载全部原图 |

- 分辨率菜单：标题「选择分辨率」，当前项 ✓ 勾选标记，默认最高档
- 作者行下载按钮全部移除，下载入口唯一化
- 移除不再使用的 `QualityPill`、`FilledTonalIconButton`

---

## 三、关键实现说明（同步给开发）

1. **解析链路**：syndication → {fxtwitter, vxtwitter, cobalt(内置+自定义)} 并行竞争，`select` 最先成功者胜出，其余 cancel。cobalt 兼容 `tunnel/redirect/stream/picker` 四种响应
2. **音频推文**：X 的"音频推文"本质是波形画面 + 音轨的 amplify_video mp4，视频链路天然支持，无需特殊处理
3. **图片原图**：`pbs.twimg.com/media/<id>.jpg?name=orig` 返回无压缩原尺寸（真机验证 2734×4096）
4. **浮窗生命周期**：Dialog 内 `remember` 创建 ExoPlayer，`DisposableEffect onDispose` 释放，防止泄漏
5. **下载聚合**：`DownloadUi.ids` 多任务 + `queryStatus(List)` 平均进度；完成提示显示真实位置（`Movies/XVideoDownloader` 或 `Pictures/XVideoDownloader`）
6. **同名文件**：重复下载由系统自动加 `-1/-2` 后缀，不覆盖

---

## 四、真机回归记录（2026-12-14）

| 场景 | 推文 | 结果 |
|---|---|---|
| 视频推文 | Shannnu_18 等 | ✅ 1080p 下载落盘 |
| 多视频 | PrimeTobirama/1577759019724333058 | ✅ 浮窗播放正常 |
| 多图一键下载 | amortentia0213/1710162301326938255 | ✅ 3 张原图落盘 |
| 图文混合 | sam_greena/2130414457943707738 | ✅ 网格并列、按所选 568p 视频+图片聚合下载 |
| 纯图 | NASAPersevere/1362507436611956736 | ✅ 原图 1321×952 落盘 |
| 音频+图片 | yum_2kluez/2132020130217603472 | ✅ 波形播放、576p 7.4MB + 图片 |
| 纯音频 | yum_2kluez/2125155521200337328 | ✅ 270p 单档、浮窗播放 |
| 剪贴板自动解析 | 多轮 | ✅ 历史去重、冷启动不重解析 |

## 五、遗留事项

1. **多视频推文**：syndication 通道仍只返回第一条视频（既有行为），fx/vx 通道正常——待修
2. 公共 cobalt 实例（cobaltapi.cjs.nz）为社区实例，若将来失效需更换内置默认值（`TweetParser` 中常量）
3. 波形音频视频可考虑加「音频」徽章标识（可选优化）
