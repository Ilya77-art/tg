#!/usr/bin/env node
/* Contrast check (WCAG 2.1 AA) for the game's UI colours.
   Loads index.html in Chromium, builds a sample of each element in its real context, reads the computed colours
   (so it checks the shipped CSS, not a copy of the palette) and prints the ratio next to the old one.
   Text needs 4.5:1, or 3:1 when large (24px+, or 18.66px+ bold). Borders, tracks, icons and focus rings need 3:1.

   Usage: node tools/contrast.js [--file path/to/index.html]
*/
const path = require('path');
const { chromium } = require('playwright');

const args = process.argv.slice(2);
const i = args.indexOf('--file');
const FILE = path.resolve(i >= 0 ? args[i + 1] : path.join(__dirname, '..', 'index.html'));

// [name, old ratio from the audit (or ''), kind, sample HTML in its real surroundings, selector of the measured element, extra]
// kind: text = its text colour on what's behind it · border / bg = its border / fill against its parent · outline = focus ring on the given colour
const CASES = [
  ['Text on pink button',               2.38, 'text',   '<div style="background:#fff;padding:8px"><button class="btn">Buy</button></div>', '.btn'],
  ['Text on pink sign',                 2.38, 'text',   '<span class="sign">SELL</span>', '.sign'],
  ['Text on mint button',               2.76, 'text',   '<div style="background:#fff;padding:8px"><button class="btn mint">MAX</button></div>', '.btn'],
  ['Text on mint sign',                 2.76, 'text',   '<span class="sign mint">BAKE</span>', '.sign'],
  ['Text on lilac sign',                2.69, 'text',   '<span class="sign lilac">GATE</span>', '.sign'],
  ['MAX badge on a pad card',           2.66, 'text',   '<div class="pl max"><div class="c">MAX</div></div>', '.c'],
  ['Unaffordable pad price',            3.10, 'text',   '<div class="pl no"><div class="c">120</div></div>', '.c'],
  ['Rush timer',                        3.50, 'text',   null, '#rush', ''],
  ['Hot item pill',                     4.01, 'text',   null, '#rush', 'hot'],
  ['Rain pill',                         4.05, 'text',   null, '#rush', 'rain'],
  ['Rainbow pill',                      4.31, 'text',   null, '#rush', 'rainbow'],
  ['Hot item marker',                   3.50, 'text',   '<div class="hotm">×2</div>', '.hotm'],
  ['"Box full" label',                  4.00, 'text',   '<div class="boxl full">12/12</div>', '.boxl'],
  ['Selected tab',                      3.23, 'text',   '<div style="background:var(--cream);padding:8px"><button class="tab" aria-selected="true">Goals</button></div>', '.tab'],
  ['Selected tab border',               '',   'border', '<div style="background:var(--cream);padding:8px"><button class="tab" aria-selected="true">Goals</button></div>', '.tab'],
  ['Tab border',                        1.30, 'border', '<div style="background:var(--cream);padding:8px"><button class="tab" aria-selected="false">Stats</button></div>', '.tab'],
  ['Chip border',                       1.30, 'border', '<div style="background:#fff;padding:8px"><button class="chip">Home</button></div>', '.chip'],
  ['Chosen chip border',                '',   'border', '<div style="background:#fff;padding:8px"><button class="chip on">Home</button></div>', '.chip'],
  ['Switch track, off',                 1.37, 'bg',     '<div class="row"><button class="sw" role="switch" aria-checked="false"></button></div>', '.sw'],
  ['Switch track, on',                  2.76, 'bg',     '<div class="row"><button class="sw" role="switch" aria-checked="true"></button></div>', '.sw'],
  ['Disabled button ("Need N more")',   2.48, 'text',   '<div style="background:#fff;padding:8px"><button class="btn two" disabled><span>99</span><small>Need 9 more</small></button></div>', 'small'],
  ['"Next level" text on a card',       2.76, 'text',   '<div class="card"><div></div><div><p><span class="nx">Lv 3</span></p></div></div>', '.nx'],
  ['Card body text',                    '',   'text',   '<div class="card"><div></div><div><p>Picks berries</p></div></div>', 'p'],
  ['Milestone not reached',             '',   'text',   '<div class="ms off"><span></span><span>Golden touch<small>Find 25</small></span></div>', 'small'],
  ['Goal chip progress (over its bar)', 4.01, 'text',   '<button class="goal"><i class="gb" style="width:100%"></i><span class="gp">7/12</span></button>', '.gp', 'fill:.gb'],
  ['Bag counter text (over the fill)',  '',   'text',   '<div class="bag"><i style="width:100%"></i><b>9/15</b></div>', 'b', 'fill:i'],
  ['Bag counter text (full bag)',       '',   'text',   '<div class="bag full"><i style="width:100%"></i><b>15/15</b></div>', 'b', 'fill:i'],
  ['Pad label sub text',                '',   'text',   '<div class="pl"><div class="s">Carry more</div></div>', '.s'],
  ['Gate lock icon',                    2.69, 'icon',   '<div class="pl gate"><div class="t"><svg viewBox="0 0 2 2"></svg>Meadow</div></div>', '.t svg'],
  ['Focus ring (--focus) on cream',     2.66, 'outline', null, 'html', 'fffaf2'],
  ['Focus ring (--focus) on white',     2.76, 'outline', null, 'html', 'ffffff'],
  ['Loading title (on #fbe3ec)',        3.08, 'text',   '<div id="load" style="position:static;background:#fbe3ec"><div class="lt">Berry Garden</div></div>', '.lt'],
  ['Toast',                             '',   'text',   null, '#toast'],
];

(async () => {
  const browser = await chromium.launch({ args: ['--use-gl=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
  const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
  await page.goto('file://' + FILE);
  await page.waitForFunction(() => window.momoGame, null, { timeout: 30000 });
  await page.waitForTimeout(800);   // the real loading screen is gone by now; its sample stands in
  const rows = await page.evaluate(CASES => {
    const parse = c => { const m = c.match(/rgba?\(([^)]+)\)/); if (!m) return [255, 255, 255, 0]; const p = m[1].split(/[ ,/]+/).filter(Boolean).map(Number); return [p[0], p[1], p[2], p[3] ?? 1]; };
    const over = (f, b) => [0, 1, 2].map(k => f[k] * f[3] + b[k] * (1 - f[3])).concat(1);
    const lum = c => { const f = v => { v /= 255; return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(c[0]) + 0.7152 * f(c[1]) + 0.0722 * f(c[2]); };
    const ratio = (a, b) => { const x = lum(a), y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };
    // what an element sits on: its own fill, composited over each ancestor's fill, down to white
    const backdrop = el => { const layers = []; for (let e = el; e && e.nodeType === 1; e = e.parentElement) { const c = parse(getComputedStyle(e).backgroundColor); if (c[3] > 0) { layers.push(c); if (c[3] >= 1) break; } } let b = [255, 255, 255, 1]; for (let k = layers.length - 1; k >= 0; k--) b = over(layers[k], b); return b; };
    const hex = c => '#' + c.slice(0, 3).map(v => Math.round(v).toString(16).padStart(2, '0')).join('');
    const box = document.createElement('div'); box.style.cssText = 'position:fixed;left:0;top:0;z-index:99;width:380px;pointer-events:none'; document.body.appendChild(box);
    const out = [];
    for (const [name, before, kind, html, sel, extra] of CASES) {
      let el, root = null;
      if (html) { root = document.createElement('div'); root.innerHTML = html; box.appendChild(root); el = root.querySelector(sel); }
      else { el = document.querySelector(sel); if (sel === '#rush') el.className = extra || ''; }
      if (!el) throw new Error('no element for ' + name);

      const cs = getComputedStyle(el), size = parseFloat(cs.fontSize), bold = +cs.fontWeight >= 700;
      let fg, bg, need;
      if (kind === 'text') {
        bg = backdrop(el); fg = over(parse(cs.color), bg); need = size >= 24 || (bold && size >= 18.66) ? 3 : 4.5;
        if (extra && extra.startsWith('fill:')) {   // text across a progress fill: also check every colour of the fill (gradients included), keep the worst
          const f = root.querySelector(extra.slice(5)), fs = getComputedStyle(f);
          const stops = [fs.backgroundColor, ...(fs.backgroundImage.match(/rgba?\([^)]+\)/g) || [])].map(parse).filter(c => c[3] > 0).map(c => over(c, backdrop(f.parentElement)));
          for (const c of stops) { const t = over(parse(cs.color), c); if (ratio(t, c) < ratio(fg, bg)) { fg = t; bg = c; } }
        }
      } else if (kind === 'border') { fg = over(parse(cs.borderTopColor), backdrop(el.parentElement)); bg = backdrop(el.parentElement); need = 3; }
      else if (kind === 'bg') { bg = backdrop(el.parentElement); fg = over(parse(cs.backgroundColor), bg); need = 3; }
      else if (kind === 'icon') { bg = backdrop(el.parentElement); fg = over(parse(cs.color), bg); need = 3; }
      else {   // the focus ring colour is the --focus custom property used by every :focus-visible rule
        const v = getComputedStyle(document.documentElement).getPropertyValue('--focus').trim(), m = v.slice(1).match(/\w\w/g).map(h => parseInt(h, 16));
        fg = [...m, 1]; bg = [...extra.match(/\w\w/g).map(h => parseInt(h, 16)), 1]; need = 3;
      }
      out.push({ name, before, kind, fg: hex(fg), bg: hex(bg), now: Math.round(ratio(fg, bg) * 100) / 100, need, size });
      if (root) root.remove();
    }
    box.remove(); return out;
  }, CASES);
  await browser.close();
  const pad = (s, n) => String(s).padEnd(n);
  console.log(pad('element', 34) + pad('before', 8) + pad('now', 7) + pad('needs', 7) + pad('colours (fg on bg)', 22) + 'result');
  console.log('-'.repeat(86));
  let fails = 0;
  for (const r of rows) {
    const ok = r.now >= r.need; if (!ok) fails++;
    console.log(pad(r.name, 34) + pad(r.before === '' ? '-' : r.before.toFixed(2), 8) + pad(r.now.toFixed(2), 7) + pad(r.need + ':1', 7) + pad(`${r.fg} on ${r.bg}`, 22) + (ok ? 'pass' : 'FAIL'));
  }
  console.log(`\n${rows.length - fails}/${rows.length} pass`);
  process.exit(fails ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
