const $ = (selector) => document.querySelector(selector);

const formatSize = (bytes) => {
  if (!bytes) return "--";
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
};

const compactSha = (value) => value ? `${value.slice(0, 8)}…${value.slice(-6)}` : "--";

const formatUpdatedAt = (value) => {
  if (!value) return "--";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return new Intl.DateTimeFormat("zh-CN", {
    timeZone: "Asia/Shanghai",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  }).format(date).replaceAll("/", "-");
};

const showToast = (message) => {
  const toast = $("#toast");
  toast.textContent = message;
  toast.classList.add("show");
  window.setTimeout(() => toast.classList.remove("show"), 1800);
};

async function loadRelease() {
  const response = await fetch("/api/release");
  if (!response.ok) throw new Error("release unavailable");
  const data = await response.json();
  $("#release-version").textContent = `v${data.version}`;
  $("#release-updated-at").textContent = formatUpdatedAt(data.updatedAt);
  $("#release-system").textContent = data.minAndroid;
  $("#release-size").textContent = formatSize(data.size);
  $("#release-status").textContent = data.status;
  $("#release-sha").textContent = compactSha(data.sha256);
  $("#release-sha").dataset.full = data.sha256;
}

async function loadStats() {
  const response = await fetch("/api/stats");
  if (!response.ok) throw new Error("stats unavailable");
  const data = await response.json();
  $("#download-count").textContent = data.downloads.toLocaleString("zh-CN");
  $("#today-count").textContent = data.today.toLocaleString("zh-CN");
}

$("#download-button").addEventListener("click", () => {
  window.setTimeout(loadStats, 600);
});

$("#copy-sha").addEventListener("click", async () => {
  const value = $("#release-sha").dataset.full;
  if (!value) return;
  await navigator.clipboard.writeText(value);
  showToast("SHA-256 已复制");
});

const links = [...document.querySelectorAll(".nav-link")];
const sections = links.map((link) => document.querySelector(link.getAttribute("href"))).filter(Boolean);
const observer = new IntersectionObserver((entries) => {
  const visible = entries.filter((entry) => entry.isIntersecting).sort((a, b) => b.intersectionRatio - a.intersectionRatio)[0];
  if (!visible) return;
  links.forEach((link) => link.classList.toggle("active", link.getAttribute("href") === `#${visible.target.id}`));
}, { rootMargin: "-20% 0px -65%", threshold: [0.05, 0.35] });
sections.forEach((section) => observer.observe(section));

window.lucide?.createIcons({ attrs: { "stroke-width": 1.8 } });
Promise.all([loadRelease(), loadStats()]).catch(() => showToast("数据加载失败，请刷新重试"));
