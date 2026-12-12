// Draws the designed market icons (SP500, XYZ100, SMH, DRAM, XLE) into icons/. Run: node android/watch/make-icons.js
const { chromium } = require('playwright');
const fs = require('fs');
const OUT = require('path').join(__dirname, 'icons') + '/';
const font = (w) => 'data:font/woff2;base64,' + fs.readFileSync(require('path').join(__dirname, '../../app/fonts/Outfit-' + w + '.woff2')).toString('base64');
// One family: dark glass tile, a soft glow of the market's accent, one thin-line mark in that accent.
const tile = (id, accent, body) => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 256 256" width="256" height="256">
<defs><linearGradient id="b" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#2a2e40"/><stop offset="1" stop-color="#141621"/></linearGradient>
<radialGradient id="g" cx=".2" cy=".05" r=".95"><stop offset="0" stop-color="${accent}" stop-opacity=".5"/><stop offset=".6" stop-color="${accent}" stop-opacity="0"/></radialGradient>
<linearGradient id="a" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#fff"/><stop offset="1" stop-color="${accent}"/></linearGradient></defs>
<rect width="256" height="256" fill="url(#b)"/><rect width="256" height="256" fill="url(#g)"/><rect x="2" y="2" width="252" height="252" rx="70" fill="none" stroke="#fff" stroke-opacity=".12" stroke-width="4"/>
<g fill="none" stroke="url(#a)" stroke-width="7.5" stroke-linecap="round" stroke-linejoin="round" transform="translate(128 128) scale(1.32) translate(-128 -128)">${body}</g></svg>`;
const num = (t, accent) => `<text x="128" y="150" text-anchor="middle" style="font-family:O5;font-size:76px;letter-spacing:-1px" fill="url(#a)" stroke="none">${t}</text>
  <path d="M92 182h72" stroke="${accent}" stroke-opacity=".9"/>`;
const icons = {
  SP500: tile('s', '#ff5c7a', num('500', '#ff5c7a')),
  XYZ100: tile('x', '#4f8dff', num('100', '#4f8dff')),
  SMH: tile('m', '#9b8cff', `<rect x="80" y="80" width="96" height="96" rx="18"/><rect x="110" y="110" width="36" height="36" rx="7" stroke-width="7"/>
    <path d="M108 80V58M148 80V58M108 198v-22M148 198v-22M80 108H58M80 148H58M198 108h-22M198 148h-22"/>`),
  DRAM: tile('d', '#2fd6b0', `<rect x="52" y="88" width="152" height="72" rx="12"/><path d="M84 112v24M112 112v24M144 112v24M172 112v24" stroke-width="8"/>
    <path d="M70 160v18M90 160v18M110 160v18M146 160v18M166 160v18M186 160v18" stroke-width="6"/>`),
  XLE: tile('e', '#ffa94d', `<path d="M128 56c22 30 50 56 50 96a50 50 0 0 1-100 0c0-22 10-38 22-50c2 14 8 24 18 28c-4-30 2-52 10-74z"/>`),
};
(async () => {
  const b = await chromium.launch(); const pg = await b.newPage({ viewport: { width: 256, height: 256 } });
  for (const [k, svg] of Object.entries(icons)) {
    await pg.setContent(`<style>@font-face{font-family:O5;font-weight:500;src:url(${font(500)})}body{margin:0}</style>${svg}`);
    await pg.evaluate(() => document.fonts.ready); await pg.waitForTimeout(150);
    await (await pg.$('svg')).screenshot({ path: OUT + k + '.png' });
  }


await b.close(); console.log('ok');
})();
