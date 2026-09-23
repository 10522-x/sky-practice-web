# 云间练琴网站

Android 悬浮练琴助手的下载门户。下载事件保存在本地 SQLite 数据库中，页面展示累计下载量和今日下载量；琴谱工坊目前是后续功能入口。

## 本地运行

需要 Node.js 22.5 或更高版本。

```powershell
npm install
npm start
```

默认地址是 `http://127.0.0.1:4173`。端口被占用时可以指定其他端口：

```powershell
$env:PORT = "4174"
npm start
```

## 数据与安装包

- 下载记录：`data/site.db`
- Android 安装包：`releases/SkyPracticeOverlay-v0.7.0-debug.apk`
- 版本信息：`server.mjs` 中的 `release`

每次成功请求 `/api/download/android` 时会写入一条下载事件。服务不记录 IP 地址。

## 测试

```powershell
npm test
```

## 部署

将整个 `website` 目录部署到装有 Node.js 22.5+ 的服务器，并为 `data` 目录配置持久化磁盘。生产环境建议通过反向代理启用 HTTPS，并用进程管理器保持 `npm start` 常驻运行。

当前 APK 是 debug 测试包；对外销售前应替换为正式签名的 release APK，并同步更新 `server.mjs` 中的版本号、文件名和 SHA-256。

## 背景素材

当前背景使用用户提供的本地图片 `public/assets/sky-blue-background.jpg`。游戏画面版权归对应权利方所有；正式商业发布前应确认使用授权。
