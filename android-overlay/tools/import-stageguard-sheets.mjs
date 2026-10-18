import fs from "node:fs";
import path from "node:path";

const projectRoot = path.resolve(import.meta.dirname, "..");
const sourceRoot = path.resolve(projectRoot, "..", "build", "SkyAutoPlayerScript-reference");
const sourceDir = path.join(sourceRoot, "shared_sheets");
const manifestPath = path.join(sourceRoot, "shared_sheets.json");
const outputDir = path.join(projectRoot, "app", "src", "main", "assets");
const outputPath = path.join(outputDir, "songs.json");

function readText(filePath) {
  const buffer = fs.readFileSync(filePath);
  if (buffer[0] === 0xff && buffer[1] === 0xfe) return buffer.subarray(2).toString("utf16le");
  if (buffer[0] === 0xfe && buffer[1] === 0xff) {
    const swapped = Buffer.alloc(buffer.length - 2);
    for (let i = 2; i + 1 < buffer.length; i += 2) {
      swapped[i - 2] = buffer[i + 1];
      swapped[i - 1] = buffer[i];
    }
    return swapped.toString("utf16le");
  }
  return buffer.toString("utf8").replace(/^\uFEFF/, "");
}

function parseKeys(rawNotes) {
  const grouped = new Map();
  for (const note of rawNotes ?? []) {
    if (typeof note !== "object" || typeof note.time !== "number") continue;
    const match = /^(?:\d)?Key(\d{1,2})$/.exec(String(note.key));
    if (!match) continue;
    const key = Number(match[1]);
    if (key < 0 || key > 14) continue;
    const time = Math.max(0, Math.round(note.time));
    if (!grouped.has(time)) grouped.set(time, new Set());
    grouped.get(time).add(key);
  }
  const ordered = [...grouped.entries()].sort((a, b) => a[0] - b[0]);
  return ordered.map(([time, keys], index) => {
    const nextTime = ordered[index + 1]?.[0] ?? time + 300;
    const duration = Math.max(80, Math.min(500, Math.round((nextTime - time) * 0.72)));
    return [time, duration, ...[...keys].sort((a, b) => a - b)];
  });
}

const manifest = JSON.parse(readText(manifestPath)).sheets;
const listedFiles = new Set(manifest.map((entry) => entry.file));
for (const file of fs.readdirSync(sourceDir).filter((name) => name.endsWith(".txt"))) {
  if (!listedFiles.has(file)) manifest.push({ file, name: path.parse(file).name, keyCount: 15 });
}
const imported = [];
const skipped = [];

for (const entry of manifest) {
  if (entry.keyCount !== 15) {
    skipped.push(`${entry.file}: ${entry.keyCount ?? "unknown"}-key sheet`);
    continue;
  }
  const filePath = path.join(sourceDir, entry.file);
  try {
    const parsed = JSON.parse(readText(filePath));
    const sheet = Array.isArray(parsed) ? parsed[0] : parsed;
    if (!sheet || sheet.isEncrypted || !Array.isArray(sheet.songNotes)) {
      skipped.push(`${entry.file}: encrypted or missing notes`);
      continue;
    }
    const events = parseKeys(sheet.songNotes);
    if (!events.length) {
      skipped.push(`${entry.file}: no valid 15-key notes`);
      continue;
    }
    imported.push({
      id: `stageguard_${imported.length}`,
      title: String(entry.name || sheet.name || path.parse(entry.file).name),
      author: String(entry.author || sheet.transcribedBy || sheet.author || "未注明"),
      sourceFile: entry.file,
      bpm: Number(entry.bpm || sheet.bpm || 0),
      events
    });
  } catch (error) {
    skipped.push(`${entry.file}: ${error.message}`);
  }
}

fs.mkdirSync(outputDir, { recursive: true });
fs.writeFileSync(outputPath, JSON.stringify({ source: "StageGuard/SkyAutoPlayerScript", songs: imported }));
fs.writeFileSync(
  path.join(outputDir, "songs-import-report.txt"),
  [`Imported: ${imported.length}`, `Skipped: ${skipped.length}`, "", ...skipped].join("\n")
);
console.log(`Imported ${imported.length}; skipped ${skipped.length}; wrote ${outputPath}`);
