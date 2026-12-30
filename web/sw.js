// GTIN Search — عشان التطبيق يفتح من غير نت بعد أول مرة
const C = 'gtin-v2';
self.addEventListener('install', e => { self.skipWaiting(); });
self.addEventListener('activate', e => { e.waitUntil((async () => { for (const k of await caches.keys()) if (k !== C) await caches.delete(k); await self.clients.claim(); })()); });
self.addEventListener('fetch', e => {
  const u = new URL(e.request.url);
  if (e.request.method !== 'GET' || u.origin !== location.origin || u.pathname.startsWith('/api/')) return;
  const html = !/\.(woff2|png|svg)$/.test(u.pathname); // الخطوط والصور من الكاش، والباقي الأحدث الأول
  e.respondWith((async () => {
    const cache = await caches.open(C);
    if (html) { // الأحدث الأول، ولو مفيش نت من الكاش
      try { const r = await fetch(e.request); if (r.ok) cache.put(e.request, r.clone()); return r; }
      catch (_) { return (await cache.match(e.request)) || Response.error(); }
    }
    const hit = await cache.match(e.request);
    const net = fetch(e.request).then(r => { if (r.ok) cache.put(e.request, r.clone()); return r; }).catch(() => hit);
    return hit || net;
  })());
});
