# 云间练琴（SkyPractice）项目文档中心

更新日期：2026-12-08

本文档是 **云间练琴 / SkyPractice** 的总文档索引。本项目是一个面向《光遇》15 键乐器练习的跨平台练琴辅助产品，采用**单仓库、多模块独立开发、统一曲谱契约**的工程结构，目前包含三个独立代码模块：

- `android-overlay/`：Android 悬浮练琴助手（当前 `v0.9.0` debug 测试版）
- `windows-overlay/`：Windows 原生练琴悬浮助手（当前 `v0.1.0-preview` 本地验证版）
- `website/`：Android 分发门户与浏览器本地优先琴谱工坊

> 核心产品边界：Android 与 Windows 客户端均**仅提供时间轴视觉高亮与同步简谱提示**，**不自动点击、不向游戏发送按键、不读写游戏进程内存、不拦截玩家输入、不判断弹奏正误**。

---

## 1. 按角色快速导航

| 如果你是…… | 推荐阅读顺序 |
| --- | --- |
| **普通练琴用户** | 1. [用户使用手册](用户使用手册.md)<br>2. [Android 模块说明](../android-overlay/README.md) / [Windows 模块说明](../windows-overlay/README.md)<br>3. [更新日志](更新日志.md) |
| **新加入的开发者 / AI 协作 Agent** | 1. [项目根 README](../README.md) 与 [项目规则 AGENTS.md](../AGENTS.md)<br>2. [系统架构与模块设计](系统架构与模块设计.md)<br>3. [开发与运维指南](开发与运维指南.md)<br>4. [曲谱格式与兼容性](曲谱格式与兼容性.md)<br>5. [协作方式与对话分工](协作方式与对话分工.md) |
| **发布与运维负责人** | 1. [发布流程与检查清单](发布流程与检查清单.md)<br>2. [开发与运维指南](开发与运维指南.md)（部署与 API 章节）<br>3. [验证记录](../验证记录.md) 与 [Windows 验证记录](../windows-overlay/VERIFICATION.md)<br>4. [交接说明](../交接说明.md) 与 [历史仓库说明](历史仓库说明.md) |
| **产品规划与曲谱体系设计** | 1. [项目开发计划](项目开发计划.md)<br>2. [曲谱系统方案](曲谱系统方案.md)<br>3. [曲谱格式与兼容性](曲谱格式与兼容性.md)<br>4. [第三方内置曲谱来源](../android-overlay/THIRD_PARTY_SHEETS.md) |

---

## 2. 全仓库文档清单

### 2.1 根目录文档

| 文档 | 定位 | 适用场景 |
| --- | --- | --- |
| [README.md](../README.md) | 项目入口、目录结构、当前版本与最常用命令 | 首次打开仓库时快速了解项目 |
| [AGENTS.md](../AGENTS.md) | 源码边界、开发方式、必须保留的验证、发布与 Git 约定 | 日常开发与多对话协作硬性约束 |
| [交接说明.md](../交接说明.md) | 交接包解压运行、跨机开发环境搭建、签名与部署迁移说明 | 迁移到新 Windows 电脑开发或预览 |
| [验证记录.md](../验证记录.md) | Android、Website、本地预览及 HSK 上线的历次本机实测记录 | 追踪历史验收结论与未验证边界 |

### 2.2 `docs/` 核心技术与产品文档

| 文档 | 类别 | 内容摘要 |
| --- | --- | --- |
| [docs/README.md](README.md) | 总览索引 | 本文档：全项目文档目录、版本基线与跨端能力总表 |
| [docs/系统架构与模块设计.md](系统架构与模块设计.md) | 技术架构 | 整体架构图、三端模块源码级设计、窗口/渲染/持久化机制与已知技术风险 |
| [docs/开发与运维指南.md](开发与运维指南.md) | 工程运维 | 环境准备、构建/测试命令矩阵、Website API 与数据库定义、三种部署模式与排障 |
| [docs/用户使用手册.md](用户使用手册.md) | 用户指南 | Android、Windows 与网页琴谱工坊完整操作步骤、15 键/简谱对照与常见问题 |
| [docs/曲谱格式与兼容性.md](曲谱格式与兼容性.md) | 共享契约 | `SkyPractice Song Format v1` 字段规范、内容 SHA-256 ID 算法、导入上限与兼容矩阵 |
| [docs/曲谱系统方案.md](曲谱系统方案.md) | 曲谱方案 | 网页工坊与客户端曲谱职责划分、曲目删除三类术语、内置曲目审计与后续 MIDI/音频规划 |
| [docs/项目开发计划.md](项目开发计划.md) | 产品路线 | 当前基线、主要风险、阶段 0–8 路线图、版本策略与任务优先级 |
| [docs/协作方式与对话分工.md](协作方式与对话分工.md) | 团队协作 | 单仓多模块治理、主对话与各模块对话职责边界、跨模块契约变更流程 |
| [docs/发布流程与检查清单.md](发布流程与检查清单.md) | 发布管理 | Android/Website 同步发布清单、Windows 独立打包验收、Netlify/HSK 核对与回滚流程 |
| [docs/历史仓库说明.md](历史仓库说明.md) | 仓库治理 | 主分支 `main`、历史分支 `archive/website-history` 与 GitHub `origin` 同步规范 |
| [docs/更新日志.md](更新日志.md) | 版本记录 | Android 与 Windows 各版本功能变更摘要 |

### 2.3 各模块自有文档

| 文档 | 所属模块 | 内容摘要 |
| --- | --- | --- |
| [android-overlay/README.md](../android-overlay/README.md) | Android | Android 功能清单、构建步骤、真机验证流程与系统边界 |
| [android-overlay/THIRD_PARTY_SHEETS.md](../android-overlay/THIRD_PARTY_SHEETS.md) | Android / 共享 | 178 首内置曲谱来源（`StageGuard/SkyAutoPlayerScript`）说明 |
| [android-overlay/migration-signing/README.md](../android-overlay/migration-signing/README.md) | Android | 交接用 debug 签名 keystore 说明（非正式发布签名） |
| [windows-overlay/README.md](../windows-overlay/README.md) | Windows | Windows 预览版启动、快捷键、数据目录、构建与游戏验收边界 |
| [windows-overlay/VERIFICATION.md](../windows-overlay/VERIFICATION.md) | Windows | Windows 12 项核心测试、8 项窗口集成测试与未完成的游戏内验收步骤 |
| [website/README.md](../website/README.md) | Website | 网站本地运行、下载事件数据表、Netlify/HSK 部署与背景素材版权提示 |

---

## 3. 当前项目状态总览（基线快照）

| 维度 | Android (`android-overlay`) | Windows (`windows-overlay`) | Website (`website`) |
| --- | --- | --- | --- |
| **当前版本** | `v0.9.0`（`versionCode = 10`） | `v0.1.0-preview`（独立版本号） | `0.1.0`（展示 Android `v0.9.0`） |
| **发布状态** | Debug 测试版（非正式发行版） | 本地桌面验证版（未游戏内验收） | HSK 静态托管在线；Netlify 生产未验证 |
| **运行环境** | Android 8.0+（API 26–34） | Windows 10/11（.NET Framework 4.8） | 现代浏览器 / Node.js 22.5+ / Netlify |
| **技术栈** | Kotlin 2.0.21 + Android Framework（无 AndroidX） | C# WinForms + Win32 API（系统 `csc.exe`） | 原生 HTML/CSS/ESM JS + Netlify Functions + Drizzle/Postgres |
| **安装包 / 产物** | `SkyPracticeOverlay-v0.9.0-debug.apk`（`1,223,290` B） | `SkyPractice.exe` / `SkyPractice-Windows-v0.1.0-preview.zip` | `website/public/` + `website/netlify/functions/` |
| **内置曲谱** | 178 首（33 首单键 + 145 首含和弦） | 构建时直接嵌入 Android 同一份 `songs.json` | 仅统计展示（178 首 / 33 首单键），工坊本地导入 |
| **自动化测试** | 11 项 JUnit 单元测试 | 12 项核心测试 + 8 项桌面窗口 Smoke + 1 项格式兼容检查 | 6 项 `node:test` 曲谱核心测试 |
| **公开地址 / 签名** | Debug 签名证书指纹见 `验证记录.md` | 未签名便携版（`asInvoker`） | HSK 静态地址：`https://tcn3lg.kicp.fun` |

### 当前 Android APK 发布校验信息（单一事实核对）

| 字段 | 当前值 |
| --- | --- |
| `version` / `versionCode` | `0.9.0` / `10` |
| `fileName` | `SkyPracticeOverlay-v0.9.0-debug.apk` |
| `size` | `1,223,290` 字节（约 1.2 MB） |
| `sha256` | `6D2E6845913BEA6EBF91D1DCCDE34532EBCF191714998CEEACEC6728341DD16B` |
| `updatedAt` | `2026-10-22T08:55:11+08:00` |
| 同步位置 | `release.json`、`website/shared/release.ts`、`website/public/release.json`、`website/public/downloads/`、`install/` |

---

## 4. 三端核心功能对比矩阵

| 功能能力 | Android APP | Windows 悬浮助手 | Website 琴谱工坊 |
| --- | --- | --- | --- |
| 15 键悬浮高亮（当前青色 + 预亮黄色） | 已实现（`KeyGuideView`） | 已实现（`GuideWindow`） | 时间轴 15 轨 Canvas 预览 |
| 同步简谱悬浮显示 | 已实现（`ScoreView`，可隐藏/拖动/缩放） | 已实现（`ScoreWindow`，可隐藏/拖动/缩放） | 不适用（提供时间轴预览） |
| 锁定后点击 / 触摸穿透 | 已实现（`FLAG_NOT_TOUCHABLE` + `alpha < 0.8`） | 已实现（`WS_EX_TRANSPARENT` + `HTTRANSPARENT`） | 不适用 |
| 布局校准与持久化 | 按横竖屏保存相对比例（`SharedPreferences`） | 按显示器名称与分辨率保存像素矩形（`settings.json`） | 不适用 |
| 播放控制与调速 | 播放/暂停、±1s、进度拖动、0.5–1.5x（步进 0.1） | 播放/暂停、±1s、归零、进度拖动、0.5–1.5x、循环开关 | 播放/暂停、进度拖动、0.5/0.75/1/1.25/1.5x |
| 播放结束行为 | 自动循环归零（末尾 +900ms 缓冲） | 默认停止，可勾选循环（末尾 +900ms 缓冲） | 停在末尾（无 900ms 尾缓冲） |
| 全局快捷键 / 自定义键位文字 | 不适用（触屏浮窗） | 6 组 `Ctrl+Alt+*` 全局热键 + 15 键文字标签编辑 | 不适用 |
| 内置曲库与单键筛选 | 178 首，支持“全部 / 单键”与隐藏/恢复内置曲 | 178 首，支持搜索与“仅单键”勾选（无内置隐藏） | 页面展示曲库概览，工坊仅管理工作区导入曲 |
| 曲谱导入格式 | SkyStudio `songNotes`、旧 `events`、`.sky.json`、`.sky-pack.json`（含 UTF-16） | 同左（UTF-8 / UTF-8 BOM） | 同左（文件拖拽/选择/粘贴 JSON，UTF-8） |
| 外部打开 / 分享导入 | 支持 `ACTION_VIEW` / `ACTION_SEND` | 文件选择器批量导入 | 浏览器拖拽 / 选择 / 粘贴 |
| 导入曲目管理与导出备份 | 预览勾选、改名/改作者、删除+单次撤销、导出 `.sky-pack.json` | 预览勾选、删除、导出 `.sky-pack.json` | 工作区删除/清空、改名/改作者/改 BPM、导出 `.sky.json` 与 `.sky-pack.json` |
| 离线可用 | 完全离线 | 完全离线 | 静态页面加载后工坊完全本地离线处理 |
| 音频合成播放 | 无（仅视觉提示） | 无（仅视觉提示） | 无（仅时间轴游标推进） |

---

## 5. 当前已知重点风险与未完成边界

1. **Android 正式签名与真机矩阵**：当前 APK 为 `debug` 签名测试版，尚未建立 `release` 签名与密钥管理；高版本 Android（12/14+）各厂商 ROM 下的触摸穿透与悬浮窗保活仍待真机矩阵验证。
2. **Windows 游戏内兼容性未验收**：`windows-overlay` 已通过本机桌面 20 项自动化测试，但**尚未在运行中的电脑版《光遇》进程内完成实测**（窗口化/无边框覆盖、焦点保持、独占全屏、跨 DPI 缩放、管理员权限隔离等）。
3. **Netlify 生产环境与下载统计待验证**：当前公网在线的是 HSK 纯静态托管（无 `/api/*`）。在重新启用 Netlify 生产部署前，还需处理 `website/public/app.js` 中下载链接静态回退可能绕过 `/api/download/android` 统计接口的问题（详见 [系统架构与模块设计](系统架构与模块设计.md#6-已知技术风险与代码审计发现)）。
4. **Git 仓库待审阅提交**：本地 `main` 领先远程 `origin/main` 2 个提交，且工作树存在未提交改动（含 `windows-overlay/` 与曲谱工坊等更新），推送前需统一审阅。
5. **第三方素材与曲谱授权**：178 首内置曲谱源自 `StageGuard/SkyAutoPlayerScript`，网站背景图位于 `website/public/assets/sky-blue-background.jpg`，正式商业发布前必须完成授权审计。
