// Shows our own page when one can't be reached. It stores that page's three files and nothing else: no page, no
// answer and nothing about a visitor is ever kept (the dashboard is no-store).
const CACHE = "bn-offline-1";
const FILES = ["/offline.html", "/offline.css", "/offline.js"];

self.addEventListener("install", (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(FILES.map((f) => new Request(f, { cache: "reload" })))));
  self.skipWaiting();
});

self.addEventListener("activate", (e) => {
  e.waitUntil(caches.keys().then((all) => Promise.all(all.filter((k) => k !== CACHE).map((k) => caches.delete(k)))));
});

self.addEventListener("fetch", (e) => {
  const { request } = e;
  if (request.method !== "GET") return;
  const url = new URL(request.url);
  if (url.origin !== self.location.origin) return;
  if (FILES.includes(url.pathname)) {
    // An error answer is no use either: the page needs its script and style while the host is down.
    const stored = (otherwise) => caches.match(url.pathname).then((r) => r || otherwise);
    e.respondWith(fetch(request).then((r) => (r.ok || r.status === 304 ? r : stored(r)), () => stored(Response.error())));
    return;
  }
  if (request.mode !== "navigate" || url.pathname.startsWith("/auth/")) return;
  const ours = (otherwise) => caches.match("/offline.html").then((r) => r || otherwise);
  // 502 to 504 come from the host while the site itself is down; the site never answers with them.
  e.respondWith(fetch(request).then((r) => (r.status >= 502 && r.status <= 504 ? ours(r) : r), () => ours(Response.error())));
});
