// Downloads Hyperliquid's own market icons for every listed market and saves them as small PNGs in coins/.
// Run: node android/watch/fetch-icons.js   (needs Playwright; then tools convert to webp, see below)
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path');
const OUT = path.join(__dirname, 'coins');
const API = 'https://api.hyperliquid.xyz/info';
const info = async (b) => (await fetch(API, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(b) })).json();
(async () => {
  const dexes = ['', ...(await info({ type: 'perpDexs' })).filter(Boolean).map((d) => d.name)];
  const coins = [];
  for (const d of dexes) {
    const [m, ctx] = await info(d ? { type: 'metaAndAssetCtxs', dex: d } : { type: 'metaAndAssetCtxs' });
    m.universe.forEach((u, i) => { if (!u.isDelisted && ctx[i] && ctx[i].markPx) coins.push(u.name); });
  }
  fs.mkdirSync(OUT, { recursive: true });
  const b = await chromium.launch(); const pg = await b.newPage({ viewport: { width: 112, height: 112 } });
  let ok = 0, miss = [];
  for (const c of coins) {
    // "kPEPE" (1000 PEPE) uses PEPE's icon.
    let r = null;
    for (const name of [c, /^k[A-Z]/.test(c) ? c.slice(1) : null].filter(Boolean)) {
      const t = await fetch(`https://app.hyperliquid.xyz/coins/${name}.svg`);
      if (t.ok && (t.headers.get('content-type') || '').includes('svg')) { r = t; break; }
    }
    if (!r) { miss.push(c); continue; }
    const svg = Buffer.from(await r.arrayBuffer()).toString('base64');
    await pg.setContent(`<body style="margin:0;background:transparent"><img id="i" src="data:image/svg+xml;base64,${svg}" style="width:112px;height:112px;display:block"></body>`);
    const okImg = await pg.evaluate(() => new Promise((res) => { const i = document.getElementById('i'); if (i.complete) res(i.naturalWidth > 0); else { i.onload = () => res(true); i.onerror = () => res(false); } }));
    if (!okImg) { miss.push(c); continue; }
    await pg.screenshot({ path: path.join(OUT, c.replace(':', '_') + '.png'), omitBackground: true });
    ok++;
  }
  await b.close();
  console.log(`saved ${ok}, missing ${miss.length}: ${miss.join(' ')}`);
})();
