import { createServer } from "node:http";
import { DatabaseSync } from "node:sqlite";
import { createReadStream, existsSync, mkdirSync, statSync } from "node:fs";
import { dirname, extname, join, normalize, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const rootDir = dirname(fileURLToPath(import.meta.url));

export const release = {
  platform: "Android",
  version: "0.7.0",
  versionCode: 7,
  fileName: "SkyPracticeOverlay-v0.7.0-debug.apk",
  sha256: "892CC228B4DDD481642BF7C2826D3B7A55CD576E11B0888D0B657157580959A1",
  minAndroid: "Android 8.0+",
  status: "测试版"
};

const mimeTypes = {
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".jpg": "image/jpeg",
  ".jpeg": "image/jpeg",
  ".png": "image/png",
  ".webp": "image/webp",
  ".ico": "image/x-icon"
};

function sendJson(response, status, payload) {
  const body = JSON.stringify(payload);
  response.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Content-Length": Buffer.byteLength(body),
    "Cache-Control": "no-store"
  });
  response.end(body);
}

function createDatabase(dbPath) {
  mkdirSync(dirname(dbPath), { recursive: true });
  const db = new DatabaseSync(dbPath);
  db.exec(`
    CREATE TABLE IF NOT EXISTS download_events (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      platform TEXT NOT NULL,
      version TEXT NOT NULL,
      downloaded_at TEXT NOT NULL DEFAULT (datetime('now'))
    );
    CREATE INDEX IF NOT EXISTS idx_download_events_date
      ON download_events(downloaded_at);
  `);
  return db;
}

export function createSiteServer(options = {}) {
  const publicDir = resolve(options.publicDir ?? join(rootDir, "public"));
  const dbPath = resolve(options.dbPath ?? join(rootDir, "data", "site.db"));
  const releasePath = resolve(options.releasePath ?? join(rootDir, "releases", release.fileName));
  const db = createDatabase(dbPath);
  const insertDownload = db.prepare("INSERT INTO download_events (platform, version) VALUES (?, ?)");
  const totalDownloads = db.prepare("SELECT COUNT(*) AS count FROM download_events");
  const todayDownloads = db.prepare("SELECT COUNT(*) AS count FROM download_events WHERE date(downloaded_at) = date('now')");
  const dailyDownloads = db.prepare(`
    SELECT date(downloaded_at) AS day, COUNT(*) AS count
    FROM download_events
    WHERE downloaded_at >= datetime('now', '-6 days', 'start of day')
    GROUP BY date(downloaded_at)
    ORDER BY day ASC
  `);

  const server = createServer((request, response) => {
    const url = new URL(request.url ?? "/", "http://localhost");

    if (request.method === "GET" && url.pathname === "/api/stats") {
      return sendJson(response, 200, {
        downloads: Number(totalDownloads.get().count),
        today: Number(todayDownloads.get().count),
        daily: dailyDownloads.all().map((row) => ({ day: row.day, count: Number(row.count) }))
      });
    }

    if (request.method === "GET" && url.pathname === "/api/release") {
      const size = existsSync(releasePath) ? statSync(releasePath).size : 0;
      return sendJson(response, 200, { ...release, size });
    }

    if (request.method === "GET" && url.pathname === "/api/download/android") {
      if (!existsSync(releasePath)) return sendJson(response, 404, { error: "安装包暂不可用" });
      insertDownload.run(release.platform, release.version);
      const size = statSync(releasePath).size;
      response.writeHead(200, {
        "Content-Type": "application/vnd.android.package-archive",
        "Content-Length": size,
        "Content-Disposition": `attachment; filename="${release.fileName}"`,
        "Cache-Control": "private, no-store"
      });
      return createReadStream(releasePath).pipe(response);
    }

    if (request.method !== "GET" && request.method !== "HEAD") {
      return sendJson(response, 405, { error: "Method not allowed" });
    }

    const requested = url.pathname === "/" ? "index.html" : decodeURIComponent(url.pathname.slice(1));
    const filePath = resolve(publicDir, normalize(requested));
    if (!filePath.startsWith(publicDir) || !existsSync(filePath) || !statSync(filePath).isFile()) {
      return sendJson(response, 404, { error: "Not found" });
    }
    const headers = {
      "Content-Type": mimeTypes[extname(filePath).toLowerCase()] ?? "application/octet-stream",
      "Content-Length": statSync(filePath).size,
      "Cache-Control": extname(filePath) === ".html" ? "no-cache" : "public, max-age=3600"
    };
    response.writeHead(200, headers);
    if (request.method === "HEAD") return response.end();
    createReadStream(filePath).pipe(response);
  });

  server.on("close", () => db.close());
  return server;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const port = Number(process.env.PORT ?? 4173);
  const host = process.env.HOST ?? "127.0.0.1";
  const server = createSiteServer();
  server.listen(port, host, () => console.log(`Sky Practice web: http://${host}:${port}`));
}
