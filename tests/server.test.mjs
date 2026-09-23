import assert from "node:assert/strict";
import { mkdtempSync, mkdirSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { createSiteServer } from "../server.mjs";

test("download endpoint streams APK and increments stats", async (t) => {
  const root = mkdtempSync(join(tmpdir(), "sky-practice-web-"));
  const publicDir = join(root, "public");
  mkdirSync(publicDir);
  writeFileSync(join(publicDir, "index.html"), "ok");
  const releasePath = join(root, "app.apk");
  writeFileSync(releasePath, Buffer.from("fake-apk"));

  const server = createSiteServer({
    publicDir,
    releasePath,
    dbPath: join(root, "site.db")
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  t.after(() => new Promise((resolve) => server.close(resolve)));
  const base = `http://127.0.0.1:${server.address().port}`;

  const before = await fetch(`${base}/api/stats`).then((response) => response.json());
  assert.equal(before.downloads, 0);

  const download = await fetch(`${base}/api/download/android`);
  assert.equal(download.status, 200);
  assert.equal(await download.text(), "fake-apk");

  const after = await fetch(`${base}/api/stats`).then((response) => response.json());
  assert.equal(after.downloads, 1);
  assert.equal(after.today, 1);
});
