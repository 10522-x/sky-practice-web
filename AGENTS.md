# SkyPractice 项目规则

## 1. 项目定位

本项目是“云间练琴 / SkyPractice”，包含以下可独立开发的模块：

- `android-overlay`：Android 悬浮练琴助手。
- `windows-overlay`：Windows 原生练琴悬浮助手，独立预览版。
- `website`：APP 分发、版本信息、下载统计和后续琴谱服务的网站。

根目录已经整理为产品级 Git 工作树。`website-history.bundle` 是交接包中的网站历史归档，不作为日常源码目录；网站历史已导入本地 `archive/website-history` 分支。

## 2. 源码边界

- Android 源码只在 `android-overlay` 修改。
- Windows 源码只在 `windows-overlay` 修改；使用现有曲谱契约，构建时嵌入 Android 的内置曲库，不改变 Android 与网站发布元数据。
- 网站源码只在 `website` 修改。
- `build` 是曲谱转换输入和来源资料。
- `install` 是交接用安装包副本。
- `runtime` 是本地网页预览使用的 Node.js 运行时。
- `archive/website-history` 是旧网站仓库的历史分支，不在日常开发分支上直接修改。
- 根目录 `release.json`、`website/shared/release.ts`、`website/public/release.json` 和两个 APK 副本属于同一份发布信息，发布时必须同步。

除非用户明确要求，不要把 `build`、`install`、`runtime` 或 `website-history.bundle` 当作日常开发代码重构。

## 3. 开发方式

推荐使用一个产品项目、一个源码仓库。Android 和网站保留两个长期模块对话；Windows 在独立模块对话中开发：

1. 主对话：产品决策、跨模块需求、版本规划、发布和最终验收。
2. APP 对话：只处理 `android-overlay` 的 Android 功能和测试。
3. 网站对话：只处理 `website` 的页面、接口、数据库和部署配置。
4. Windows 对话：只处理 `windows-overlay` 的桌面程序和测试，使用独立预览版版本号。

APP 对话和网站对话共享同一个本地项目目录。单模块改动可以直接在对应对话中完成；同时涉及安装包、版本号、下载接口或发布流程的改动，必须回到主对话做集成验证。

## 4. 必须保留的验证

### Android

在安装了 JDK 17、Android SDK Platform 34 和 Build Tools 34.0.0 的环境中运行：

```powershell
powershell -ExecutionPolicy Bypass -File .\build-android.ps1
```

该脚本应完成 `assembleDebug` 和 `testDebugUnitTest`。

### 网站

完整开发环境：

```powershell
cd website
npm ci
npm run dev
```

无 npm 的交接环境：

```powershell
双击 .\启动网页预览.cmd
```

至少检查首页、`/api/release`、APK 下载跳转和本地预览的统计占位状态。

如果验收目标是 HSK 静态托管，还必须检查 `/release.json`、静态 APK 地址和页面上的“未连接 / 静态托管”状态；HSK 不提供 `/api/*` 函数，相关接口返回 404 属于预期行为。

### Windows

```powershell
powershell -ExecutionPolicy Bypass -File .\windows-overlay\build.ps1 -Test -Smoke -Package
```

`-Smoke` 需要交互式桌面。模块说明和游戏内验收边界见 `windows-overlay/README.md` 与 `windows-overlay/VERIFICATION.md`。桌面窗口测试通过不等于已经完成《光遇》游戏内兼容性验证。

## 5. 发布约定

- APP 当前 `v0.9.0` 是 debug 测试版，不得描述为正式发行版。
- 正式发布前必须替换为 release 签名 APK。
- 发布版本必须同时更新：
  - Android `versionName` 和 `versionCode`
  - `release.json`
  - `website/shared/release.ts`
  - `website/public/release.json`
  - `website/public/downloads/` 中的 APK
  - 根目录校验记录和发布检查结果
- 版本号、文件名、文件大小和 SHA-256 不一致时，不得发布网站。

## 6. 编辑原则

- 先阅读相关模块的 README 和现有实现，再修改。
- 不覆盖用户已有的未提交修改。
- 只做与当前需求相关的改动，不顺手重构无关代码。
- 代码、命令和路径保持英文；面向用户的文档默认使用简体中文。
- 可逆的小改动不新增无价值测试；涉及播放、曲谱解析、下载接口、发布元数据时必须补充或执行相称的验证。

## 7. Git 约定

- 日常开发在 `main` 分支或从 `main` 创建的短期功能分支进行。
- 不要把 `runtime`、`install`、`build`、`website-history.bundle`、Node 依赖和 Android 构建缓存提交到 `main`。
- `website/public/downloads/` 中的当前发布 APK 必须保留，因为网站静态部署直接发布该目录。
- 当前已配置 GitHub `origin`：`https://github.com/10522-x/sky-practice-web.git`（原交接远端保留为 `origin-legacy`）。推送前仍需确认远程分支和提交，禁止强推覆盖远程内容。

## 8. 项目文档

- 文档中心总览：`docs/README.md`
- 系统架构与模块设计：`docs/系统架构与模块设计.md`
- 开发、构建与运维指南：`docs/开发与运维指南.md`
- 全平台用户使用手册：`docs/用户使用手册.md`
- 曲谱系统方案：`docs/曲谱系统方案.md`
- 曲谱格式与兼容性：`docs/曲谱格式与兼容性.md`
- 产品路线与阶段目标：`docs/项目开发计划.md`
- 对话、模块和任务分工：`docs/协作方式与对话分工.md`
- 发布步骤和验收：`docs/发布流程与检查清单.md`
- Git 历史迁移说明：`docs/历史仓库说明.md`
- 交接环境说明：`交接说明.md`
- 最近一次验证结果：`验证记录.md`
- Windows 桌面验证记录：`windows-overlay/VERIFICATION.md`
- 版本更新日志：`docs/更新日志.md`
