# 云间练琴网站

Android 悬浮练琴助手的下载门户，也提供本地优先的琴谱工坊。下载事件保存在 Netlify Database（Postgres）中，页面展示累计下载量和今日下载量；曲谱文件在浏览器本地解析，不上传原文件。

## 本地运行

需要 Node.js 22.5 或更高版本，以及 Netlify CLI。

```powershell
npm install
npm run dev
```

`netlify dev` 会同时启动静态站点与 `/api/*` 接口的本地模拟。

运行曲谱核心测试：

```powershell
npm test
```

琴谱工坊当前支持拖拽或选择 TXT/JSON、SkyPractice 单曲和曲谱包，完成 15 键校验、时间轴预览、播放、曲名/作者/BPM 编辑，以及 `.sky.json` 和 `.sky-pack.json` 导出。

## 数据与安装包

- 下载记录：Netlify Database 中的 `download_events` 表（schema 见 `db/schema.ts`，迁移见 `netlify/database/migrations/`）
- Android 安装包：`public/downloads/SkyPracticeOverlay-v0.9.0-debug.apk`
- 版本信息：`shared/release.ts`
- API 逻辑：`netlify/functions/`

每次成功请求 `/api/download/android` 时会写入一条下载事件，随后跳转到安装包的静态地址。服务不记录 IP 地址。

## 部署

站点通过 Netlify 或 HSK 静态托管部署（见 `netlify.toml`：静态资源发布目录为 `public`，函数目录为 `netlify/functions`）。Netlify 环境使用函数提供版本接口、下载统计和下载跳转；HSK 静态托管使用 `public/release.json` 和直接 APK 地址，统计显示为静态托管状态。

当前已验收的 HSK 地址为 `https://tcn3lg.kicp.fun`。HSK 不支持原地更新；网站有改动时需要重新发布整个 `public` 目录，并重新记录公开地址。当前地址的 `/api/*` 返回 404 属于静态托管限制，不代表静态页面发布失败。

当前 APK 是 debug 测试包；对外销售前应替换为正式签名的 release APK，并同步更新 `shared/release.ts` 中的版本号、文件名和 SHA-256。

## 背景素材

当前背景使用用户提供的本地图片 `public/assets/sky-blue-background.jpg`。游戏画面版权归对应权利方所有；正式商业发布前应确认使用授权。
