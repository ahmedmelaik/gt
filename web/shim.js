/* GTIN Search على الويب (آيفون وأي متصفح): بيعمل نفس دور جسر أندرويد بأدوات المتصفح */
(function () {
  if (window.Android) return;
  const $ = s => document.querySelector(s);
  let audio;
  function beep(kind) {
    try {
      audio = audio || new (window.AudioContext || window.webkitAudioContext)();
      const seq = kind === 'warn' ? [[880, .15], [660, .25]] : kind === 'dup' ? [[220, .2]] : kind === 'near' ? [[700, .12], [700, .12]] : [[1200, .08]];
      let t = audio.currentTime;
      for (const [f, d] of seq) { const o = audio.createOscillator(), g = audio.createGain(); o.frequency.value = f; g.gain.value = .15; o.connect(g); g.connect(audio.destination); o.start(t); o.stop(t + d); t += d + .05; }
      if (kind === 'warn' && navigator.vibrate) navigator.vibrate(400);
    } catch (e) {}
  }
  function wtoast(msg, kind) {
    let t = $('#wtoast');
    if (!t) { t = document.createElement('div'); t.id = 'wtoast'; document.body.appendChild(t); }
    t.textContent = msg; t.className = 'on ' + (kind || '');
    clearTimeout(t._h); t._h = setTimeout(() => t.className = '', kind === 'warn' ? 3500 : 1800);
  }
  /* فك GS1 DataMatrix */
  function gs1(input) {
    let s = String(input || '').trim();
    if (/^\][A-Za-z]\d/.test(s)) s = s.slice(3);
    s = s.replace(/^\x1d+/, '');
    if (/^\d{8,14}$/.test(s)) return { '01': s.padStart(14, '0') };
    const out = {};
    if (s.includes('(')) { for (const m of s.matchAll(/\((\d{2,4})\)([^(]*)/g)) out[m[1]] = m[2].trim(); return out; }
    const FX = { '00': 18, '01': 14, '02': 14, '11': 6, '13': 6, '15': 6, '16': 6, '17': 6 }, VR = ['10', '21', '240', '241', '30', '37', '710', '711', '712', '713', '714'];
    let i = 0;
    while (i < s.length) {
      if (s[i] === '\x1d') { i++; continue; }
      const a2 = s.substr(i, 2), a3 = s.substr(i, 3);
      if (FX[a2]) { out[a2] = s.substr(i + 2, FX[a2]); i += 2 + FX[a2]; }
      else if (VR.includes(a3) || VR.includes(a2)) {
        const ai = VR.includes(a3) ? a3 : a2; let e = s.indexOf('\x1d', i + ai.length);
        if (e < 0) { const rest = s.slice(i + ai.length); let cut = -1; if (ai === '10') { const m = rest.match(/^(.{1,20}?)(21[A-Za-z0-9]{6,20}|17\d{6})$/); if (m) cut = m[1].length; } e = cut >= 0 ? i + ai.length + cut : s.length; }
        out[ai] = s.slice(i + ai.length, e); i = e;
      } else break;
    }
    return out;
  }
  /* الكاميرا */
  let reader = null, cont = false, lastTxt = '', lastAt = 0;
  function overlay() {
    let o = $('#wscan');
    if (o) return o;
    // لازم تبقى <dialog> بتتفتح بـ showModal عشان تظهر فوق صفحة الجرد (اللي هي كمان dialog)
    o = document.createElement('dialog'); o.id = 'wscan';
    o.innerHTML = '<video id="wvid" playsinline muted autoplay></video><div class="wf"></div><div class="wtop"><button id="wclose">✕ رجوع</button><span id="wmode"></span></div><div id="wlast"></div>';
    document.body.appendChild(o);
    $('#wclose').onclick = () => stop(true);
    o.addEventListener('cancel', e => { e.preventDefault(); stop(true); });
    return o;
  }
  function stop(user) {
    try { reader && reader.reset(); } catch (e) {}
    reader = null; const o = $('#wscan'); if (o) { o.classList.remove('on'); try { o.open && o.close(); } catch (e) {} }
    if (cont && user && window.onInvDone) window.onInvDone();
    cont = false;
  }
  async function start(continuous) {
    if (!window.ZXing) { wtoast('مكتبة المسح ما اتحمّلتش', 'dup'); return; }
    cont = continuous; const o = overlay(); o.classList.add('on'); try { if (!o.open) o.showModal(); } catch (e) { o.setAttribute('open', ''); }
    $('#wmode').textContent = continuous ? 'جرد · مسح متتالي' : 'مسح باركود'; $('#wlast').textContent = 'وجّه الكاميرا على الباركود';
    const hints = new Map();
    hints.set(ZXing.DecodeHintType.POSSIBLE_FORMATS, [ZXing.BarcodeFormat.DATA_MATRIX, ZXing.BarcodeFormat.EAN_13, ZXing.BarcodeFormat.QR_CODE]);
    hints.set(ZXing.DecodeHintType.TRY_HARDER, true);
    reader = new ZXing.BrowserMultiFormatReader(hints, 250);
    try {
      await reader.decodeFromConstraints({ audio: false, video: { facingMode: { ideal: 'environment' }, width: { ideal: 1280 }, height: { ideal: 720 } } }, 'wvid', (res) => {
        if (!res) return;
        const txt = res.getText(), now = Date.now();
        if (txt === lastTxt && now - lastAt < 2500) return;
        lastTxt = txt; lastAt = now;
        const r = gs1(txt), s = { raw: txt, gtin: r['01'] || '', exp: r['17'] || '', bn: r['10'] || '', sn: r['21'] || '' };
        if (cont) { window.onInvScan && window.onInvScan(s); }
        else { stop(false); window.onScan && window.onScan(s); }
      });
    } catch (e) { stop(false); wtoast('مش قادر أفتح الكاميرا: اسمح للموقع باستخدامها', 'dup'); }
  }
  window.Android = {
    web: true,
    copy(t) { try { navigator.clipboard.writeText(t); } catch (e) { const a = document.createElement('textarea'); a.value = t; document.body.appendChild(a); a.select(); document.execCommand('copy'); a.remove(); } wtoast('اتنسخ: ' + t); },
    say(msg, kind) { beep(kind); const l = $('#wlast'); if (l && $('#wscan.on')) { l.textContent = msg; l.className = kind; } else wtoast(msg, kind); },
    scan() { start(false); },
    scanInv() { start(true); },
    stopInv() { stop(false); },
    themeColor(hex) { let m = $('meta[name=theme-color]'); if (!m) { m = document.createElement('meta'); m.name = 'theme-color'; document.head.appendChild(m); } m.content = hex; },
    fetchDetails(rid, url) {
      const id = (url.match(/[?&]id=([^&]+)/) || [])[1];
      fetch('/api/sfda?id=' + encodeURIComponent(id || '')).then(r => r.ok ? r.json() : null).catch(() => null).then(d => window.onFetched && window.onFetched(rid, d));
    }
  };
  if ('serviceWorker' in navigator) addEventListener('load', () => navigator.serviceWorker.register('/sw.js').catch(() => {}));
})();
