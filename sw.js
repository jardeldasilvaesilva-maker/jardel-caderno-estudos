const CACHE = "jardel-caderno-v33";
const SHARE_CACHE = "jardel-notes-share-v1";
const SHARE_MAX = 30 * 1024 * 1024;
const FILES = ["./", "index.html", "assets/manifest.webmanifest", "assets/icon.svg", "assets/icon-192.png", "assets/icon-512.png", "assets/apple-touch-icon.png"];
self.addEventListener("install", e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(FILES)).then(() => self.skipWaiting()));
});
self.addEventListener("activate", e => {
  e.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(k => k !== CACHE && k !== SHARE_CACHE).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});
async function handleShare(request) {
  const form = await request.formData();
  const cache = await caches.open(SHARE_CACHE);
  for (const key of await cache.keys()) await cache.delete(key);
  const files = form.getAll("arquivo").filter(f => f && typeof f === "object" && f.size > 0);
  let saved = 0;
  for (const f of files.slice(0, 10)) {
    const okType = (f.type || "").startsWith("image/") || f.type === "application/pdf";
    if (!okType || f.size > SHARE_MAX) continue;
    await cache.put(new Request(new URL("share-file-" + saved, self.registration.scope).href), new Response(f, {
      headers: {"Content-Type": f.type || "application/octet-stream",
                "X-File-Name": encodeURIComponent(f.name || ("compartilhado-" + saved))}
    }));
    saved++;
  }
  const meta = {title: String(form.get("title") || ""), text: String(form.get("text") || ""),
                url: String(form.get("url") || ""), files: saved};
  await cache.put(new Request(new URL("share-meta", self.registration.scope).href), new Response(JSON.stringify(meta),
    {headers: {"Content-Type": "application/json"}}));
  return Response.redirect(new URL("index.html?compartilhado=1", self.registration.scope).href, 303);
}
self.addEventListener("fetch", e => {
  const url = new URL(e.request.url);
  if (e.request.method === "POST" && url.pathname.endsWith("/share-target")) {
    e.respondWith(handleShare(e.request).catch(() =>
      Response.redirect(new URL("index.html?compartilhado=erro", self.registration.scope).href, 303)));
    return;
  }
  if (e.request.method !== "GET") return;
  e.respondWith(
    fetch(e.request).then(res => {
      const copy = res.clone();
      caches.open(CACHE).then(c => c.put(e.request, copy));
      return res;
    }).catch(() => caches.match(e.request, {ignoreSearch: true}).then(r => r || caches.match("index.html")))
  );
});
