import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
const base = path.dirname(fileURLToPath(import.meta.url));
const publicDir = path.join(base, 'website', 'public');
const text = fs.readFileSync(path.join(base, 'website/shared/release.ts'), 'utf8');
const release = Function(`return (${text.replace('export const release =', '').replace(/as const;\s*$/, '')})`)();
const port = Number(process.env.PORT || 8787);
const types = {'.html':'text/html; charset=utf-8','.js':'text/javascript; charset=utf-8','.mjs':'text/javascript; charset=utf-8','.css':'text/css; charset=utf-8','.json':'application/json; charset=utf-8','.mid':'audio/midi','.midi':'audio/midi','.jpg':'image/jpeg','.png':'image/png','.svg':'image/svg+xml','.webp':'image/webp','.webm':'video/webm','.apk':'application/vnd.android.package-archive','.zip':'application/zip'};
http.createServer((req, res) => {
  const url = new URL(req.url, 'http://localhost');
  if (!['GET','HEAD'].includes(req.method)) { res.writeHead(405); return res.end(); }
  if (url.pathname === '/api/release') {
    res.writeHead(200, {'Content-Type':'application/json; charset=utf-8'});
    return res.end(JSON.stringify(release));
  }
  if (url.pathname === '/api/stats') {
    res.writeHead(503, {'Content-Type':'application/json; charset=utf-8'});
    return res.end(JSON.stringify({error:'Local preview does not connect to production statistics.'}));
  }
  if (url.pathname === '/api/download/android') {
    res.writeHead(302, {Location:'/downloads/'+release.fileName}); return res.end();
  }
  if (url.pathname === '/api/download/windows' && release.windows?.fileName) {
    res.writeHead(302, {Location:'/downloads/'+release.windows.fileName}); return res.end();
  }
  let decoded;
  try { decoded = decodeURIComponent(url.pathname); } catch { res.writeHead(400); return res.end(); }
  const target = path.resolve(publicDir, '.'+(decoded === '/' ? '/index.html' : decoded));
  if (!target.startsWith(publicDir+path.sep)) { res.writeHead(403); return res.end(); }
  if (!fs.existsSync(target) || !fs.statSync(target).isFile()) { res.writeHead(404); return res.end(); }
  let body = fs.readFileSync(target);
  // Local preview labels unavailable production counts without inventing data.
  if (target.endsWith(path.sep+'app.js')) {
    body = Buffer.from(body.toString().replace(/^async function loadStats\(\) \{/m,
      `async function loadStats() { document.querySelector('#download-count').textContent = '未连接'; document.querySelector('#today-count').textContent = '本地预览'; return;`));
  }
  res.writeHead(200, {'Content-Type':types[path.extname(target)] || 'application/octet-stream','Content-Length':body.length});
  res.end(req.method === 'HEAD' ? undefined : body);
}).listen(port, '127.0.0.1', () => console.log(`Local preview: http://127.0.0.1:${port} (Ctrl+C to stop)`));
