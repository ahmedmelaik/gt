// GTIN Search على gtin.mktaps.com
// الملفات بتيجي من GitHub (ahmedmelaik/gt) فأي تحديث للتطبيق بيوصل للموقع لوحده خلال دقايق.
const RAW = 'https://raw.githubusercontent.com/ahmedmelaik/gt/main/';
const TYPES = { html: 'text/html; charset=utf-8', js: 'application/javascript; charset=utf-8', json: 'application/json; charset=utf-8', css: 'text/css; charset=utf-8', woff2: 'font/woff2', png: 'image/png', svg: 'image/svg+xml', webmanifest: 'application/manifest+json' };
const INJECT = `<meta name="apple-mobile-web-app-capable" content="yes"><meta name="mobile-web-app-capable" content="yes"><meta name="apple-mobile-web-app-status-bar-style" content="black-translucent"><meta name="apple-mobile-web-app-title" content="GTIN Search"><meta name="theme-color" content="#141414"><link rel="manifest" href="/web/manifest.webmanifest"><link rel="apple-touch-icon" href="/web/icon-180.png"><link rel="icon" href="/web/icon-192.png"><link rel="stylesheet" href="/web/web.css?v=2"><script src="/web/zxing.min.js"></script><script src="/web/shim.js?v=2"></script>`;

async function sfda(id) {
  if (!/^[\w-]{1,40}$/.test(id || '')) return new Response('null', { status: 400, headers: { 'content-type': TYPES.json } });
  const r = await fetch(`https://www.sfda.gov.sa/en/details_data?nid=17582&id=${encodeURIComponent(id)}`, { headers: { 'user-agent': 'Mozilla/5.0 (GTIN Search)' }, cf: { cacheTtl: 21600, cacheEverything: true } });
  if (!r.ok) return new Response('null', { status: 502, headers: { 'content-type': TYPES.json } });
  const html = await r.text(), out = {};
  const strip = s => s.replace(/<[^>]+>/g, ' ').replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&').replace(/&#39;|&apos;/g, "'").replace(/&quot;/g, '"').replace(/\s+/g, ' ').trim();
  for (const m of html.matchAll(/<tr[^>]*>([\s\S]*?)<\/tr>/gi)) {
    const cells = [...m[1].matchAll(/<t[hd][^>]*>([\s\S]*?)<\/t[hd]>/gi)].map(c => strip(c[1])).filter(Boolean);
    if (cells.length >= 2) out[cells[0].replace(/:$/, '').trim()] = cells[1];
  }
  return new Response(JSON.stringify(out), { headers: { 'content-type': TYPES.json, 'cache-control': 'public, max-age=3600' } });
}

export default {
  async fetch(request) {
    const url = new URL(request.url);
    let p = decodeURIComponent(url.pathname);
    if (p === '/api/sfda') return sfda(url.searchParams.get('id'));
    if (p.includes('..')) return new Response('Not found', { status: 404 });
    let src;
    if (p === '/' || p === '/index.html') { src = 'app/src/main/assets/index.html'; p = '/index.html'; }
    else if (p === '/sw.js') src = 'web/sw.js';
    else if (p.startsWith('/web/')) src = p.slice(1);
    else src = 'app/src/main/assets' + p;
    const ext = (p.split('.').pop() || '').toLowerCase();
    const short = ['html', 'json', 'js', 'css', 'webmanifest'].includes(ext);
    const r = await fetch(RAW + src, { cf: { cacheTtl: short ? 300 : 86400, cacheEverything: true } });
    if (!r.ok) return new Response('Not found', { status: 404 });
    const h = { 'content-type': TYPES[ext] || 'application/octet-stream', 'cache-control': `public, max-age=${short ? 300 : 86400}`, 'x-content-type-options': 'nosniff' };
    if (p === '/sw.js') { h['service-worker-allowed'] = '/'; h['cache-control'] = 'no-cache'; }
    if (p === '/index.html') {
      let html = await r.text();
      html = html.replace('<meta charset="utf-8">', '<meta charset="utf-8">' + INJECT);
      h['cache-control'] = 'no-cache';
      return new Response(html, { headers: h });
    }
    return new Response(r.body, { headers: h });
  }
};
