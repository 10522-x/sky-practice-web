# 云间练琴 / SkyPractice

云间练琴包含 Android 悬浮练琴助手、Windows 练琴助手和 APP 分发网站。各模块代码边界独立，可以分别开发、测试。Android 与网站通过发布元数据和 APK 文件连接。当前目录已经整理为产品级 Git 源码仓库，主分支为 `main`。

## 目录

| 目录或文件 | 用途 |
| --- | --- |
| `android-overlay/` | Android APP 源码、曲谱、单元测试和 Gradle Wrapper |
| `windows-overlay/` | Windows 原生悬浮助手、构建脚本和测试 |
| `website/` | 下载门户网站、Netlify Functions、数据库迁移和静态资源 |
| `build/` | 曲谱转换输入和第三方来源资料 |
| `install/` | 交接用 APK |
| `runtime/` | 无需安装 Node.js 时使用的网页预览运行时 |
| `docs/` | 产品计划、系统架构、开发运维、用户手册、曲谱规范与发布流程 |
| `release.json` | 根目录 Android 发布元数据（与 `website/shared/release.ts`、`website/public/release.json` 同步） |
| `build-android.ps1` / `preview.mjs` | Android 一键构建脚本 / 本地网页预览服务脚本 |
| `archive/website-history` | 旧网站 Git 历史分支 |
| `交接说明.md` | 当前交接包的使用与迁移说明 |
| `验证记录.md` | 最近一次本机验证结果 |

## 当前版本

- APP：`v0.9.0`
- Windows：`v0.1.0-preview`，本地验证版，尚未完成游戏内验收
- 状态：Android debug 测试版
- 最低系统：Android 8.0+
- 内置曲谱：178 首
- 当前网站：HSK 静态托管已上线并完成公开地址验收：`https://tcn3lg.kicp.fun`
- 当前未验证：生产 Netlify 函数、线上数据库、下载统计和正式签名发布

## 本地使用

### Windows 练琴助手

双击 `windows-overlay/output/SkyPractice.exe`。源码构建和验证：

```powershell
powershell -ExecutionPolicy Bypass -File .\windows-overlay\build.ps1 -Test -Smoke -Package
```

使用方式及游戏验收边界见 `windows-overlay/README.md`。

### 直接看网站

双击：

```text
启动网页预览.cmd
```

然后访问 `http://127.0.0.1:8787`。

### 构建 Android APP

环境要求：JDK 17、Android SDK Platform 34、Build Tools 34.0.0。

```powershell
powershell -ExecutionPolicy Bypass -File .\build-android.ps1
```

### 开发网站

环境要求：Node.js 22.5+、Netlify CLI。

```powershell
cd website
npm ci
npm run dev
```

## 推荐协作方式

使用一个项目仓库管理整个 SkyPractice，并按模块拆分为独立长期对话：

- `SkyPractice - 主线与发布`（产品决策、路线图、跨模块集成与发布验收）
- `SkyPractice - Android APP`（`android-overlay/`）
- `SkyPractice - Windows 悬浮助手`（`windows-overlay/`）
- `SkyPractice - 分发网站`（`website/`）

## 完整项目文档

- [文档中心总览](docs/README.md)（按角色导航与三端能力矩阵）
- [系统架构与模块设计](docs/系统架构与模块设计.md)
- [开发与运维指南](docs/开发与运维指南.md)
- [用户使用手册](docs/用户使用手册.md)
- [项目开发计划](docs/项目开发计划.md)
- [协作方式与对话分工](docs/协作方式与对话分工.md)
- [发布流程与检查清单](docs/发布流程与检查清单.md)
- [历史仓库说明](docs/历史仓库说明.md)
- [曲谱系统方案](docs/曲谱系统方案.md)
- [曲谱格式与兼容性](docs/曲谱格式与兼容性.md)
- [更新日志](docs/更新日志.md)
