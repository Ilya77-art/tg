// Offline support when the game is served over http(s): the page and its icons are kept in a cache.
// The page opens from the cache at once and is refreshed in the background, so a new version shows on the next start.
// Requests to other sites (Telegram's script) are left alone.
const CACHE = 'berry-garden-v1';
const FILES = ['./', './index.html', './manifest.webmanifest', './icons/icon-192.png', './icons/icon-512.png', './icons/icon-maskable-512.png', './icons/apple-touch-icon.png'];

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(FILES)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(k => k !== CACHE).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  const req = e.request, url = new URL(req.url);
  if (req.method !== 'GET' || url.origin !== self.location.origin) return;
  const page = req.mode === 'navigate';
  e.respondWith(caches.open(CACHE).then(async c => {
    const key = page ? './index.html' : req, hit = await c.match(key, { ignoreSearch: page });
    const fresh = fetch(req, { cache: 'no-cache' }).then(r => { if (r.ok && r.type === 'basic') c.put(key, r.clone()); return r; });
    if (hit) { e.waitUntil(fresh.catch(() => {})); return hit; }   // the cached copy now, the new one next time
    return fresh;
  }));
});
