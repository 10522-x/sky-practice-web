# 云间练琴 / SkyPractice

云间练琴由一个 Android 悬浮练琴助手和一个 APP 分发网站组成。两者属于同一个产品，但代码边界独立，能够分别开发、测试，再通过发布元数据和 APK 文件连接。当前目录已经整理为产品级 Git 源码仓库，主分支为 `main`。

## 目录

| 目录或文件 | 用途 |
| --- | --- |
| `android-overlay/` | Android APP 源码、曲谱、单元测试和 Gradle Wrapper |
| `website/` | 下载门户网站、Netlify Functions、数据库迁移和静态资源 |
| `build/` | 曲谱转换输入和第三方来源资料 |
| `install/` | 交接用 APK |
| `runtime/` | 无需安装 Node.js 时使用的网页预览运行时 |
| `docs/` | 产品计划、协作方式和发布流程 |
| `archive/website-history` | 旧网站 Git 历史分支 |
| `交接说明.md` | 当前交接包的使用与迁移说明 |
| `验证记录.md` | 最近一次本机验证结果 |

## 当前版本

- APP：`v0.9.0`
- 状态：Android debug 测试版
- 最低系统：Android 8.0+
- 内置曲谱：178 首
- 当前未验证：生产 Netlify 部署、线上数据库和正式签名发布

## 本地使用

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

使用一个 Codex Project 管理整个 SkyPractice，再开两个长期模块对话：

- `SkyPractice - Android APP`
- `SkyPractice - 分发网站`

主对话保留产品决策、路线图、跨模块集成和发布验收。详细规则见：

- [项目开发计划](C:\Users\Administrator.DESKTOP-OCF3MIL\Desktop\SkyPractice-2026-10-18\docs\项目开发计划.md)
- [协作方式与对话分工](C:\Users\Administrator.DESKTOP-OCF3MIL\Desktop\SkyPractice-2026-10-18\docs\协作方式与对话分工.md)
- [发布流程与检查清单](C:\Users\Administrator.DESKTOP-OCF3MIL\Desktop\SkyPractice-2026-10-18\docs\发布流程与检查清单.md)
- [历史仓库说明](C:\Users\Administrator.DESKTOP-OCF3MIL\Desktop\SkyPractice-2026-10-18\docs\历史仓库说明.md)
