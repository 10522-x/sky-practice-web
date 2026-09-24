# 云间练琴网站

Android 悬浮练琴助手的下载门户。下载事件保存在 Netlify Database（Postgres）中，页面展示累计下载量和今日下载量；琴谱工坊目前是后续功能入口。

## 本地运行

需要 Node.js 22.5 或更高版本，以及 Netlify CLI。

```powershell
npm install
npm run dev
```

`netlify dev` 会同时启动静态站点与 `/api/*` 接口的本地模拟。

## 数据与安装包

- 下载记录：Netlify Database 中的 `download_events` 表（schema 见 `db/schema.ts`，迁移见 `netlify/database/migrations/`）
- Android 安装包：`public/downloads/SkyPracticeOverlay-v0.7.0-debug.apk`
- 版本信息：`shared/release.ts`
- API 逻辑：`netlify/functions/`

每次成功请求 `/api/download/android` 时会写入一条下载事件，随后跳转到安装包的静态地址。服务不记录 IP 地址。

## 部署

站点通过 Netlify 部署（见 `netlify.toml`：静态资源发布目录为 `public`，函数目录为 `netlify/functions`）。数据库迁移会在部署时由 Netlify 平台自动应用。

当前 APK 是 debug 测试包；对外销售前应替换为正式签名的 release APK，并同步更新 `shared/release.ts` 中的版本号、文件名和 SHA-256。

## 背景素材

当前背景使用用户提供的本地图片 `public/assets/sky-blue-background.jpg`。游戏画面版权归对应权利方所有；正式商业发布前应确认使用授权。
