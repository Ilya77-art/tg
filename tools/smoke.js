#!/usr/bin/env node
/* Smoke test + simple bot for Momo's Berry Garden.
   Loads the game headless, fast-forwards it with momoGame.step and fails on any console error or page error.
   A bot harvests the nearest bushes and drops the bag in the SELL circle, so the core loop runs end to end.

   node tools/smoke.js [file.html] [--minutes=6] [--seed=7] [--json]
*/
const path = require('path');
const { chromium } = require('playwright');

const args = process.argv.slice(2);
const file = path.resolve(args.find(a => !a.startsWith('--')) || path.join(__dirname, '..', 'index.html'));
const opt = k => { const a = args.find(a => a.startsWith(`--${k}=`)); return a ? a.split('=')[1] : null; };
const minutes = +(opt('minutes') || 6), seed = +(opt('seed') || 7), asJson = args.includes('--json');
const idle = +(opt('idle') || 0);   // a casual player: after this share of trips, stand around for 5–15 s before going back

(async () => {
  const browser = await chromium.launch({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
  const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
  const errors = [];
  page.on('console', m => { if (m.type() === 'error') errors.push('console: ' + m.text()); });
  page.on('pageerror', e => errors.push('pageerror: ' + (e.stack || e.message)));
  // the same buyers and orders on every run, so two builds can be compared
  await page.addInitScript(s => { Math.random = () => { s |= 0; s = s + 0x6D2B79F5 | 0; let t = Math.imul(s ^ s >>> 15, 1 | s); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296; }; }, seed);
  await page.goto('file://' + file);
  await page.waitForFunction(() => window.momoGame, null, { timeout: 60000 });

  const out = await page.evaluate(async ({ minutes, idle, seed }) => {
    const G = window.momoGame, { S, momo, stack, bushes } = G, dt = 1 / 30;
    const bagCap = () => CONFIG.bag.start + S.lv.bag * CONFIG.bag.perLevel;
    const serve = [3.4, -7];
    let mode = 'harvest', trips = 0, rest = 0, dice = seed * 7919 + 1;
    const rand = () => (dice = (dice * 16807) % 2147483647) / 2147483647;   // the bot's own dice, so it doesn't change the game's
    const walkTo = (x, z) => {   // walk at Hello Kitty's real speed; the game's own collision code keeps her on the ground
      const sp = CONFIG.player.speed * (1 + S.lv.walk * CONFIG.upgrades.walk.perLevel) * dt, dx = x - momo.x, dz = z - momo.z, d = Math.hypot(dx, dz);
      if (d < 0.05) return true; const s = Math.min(d, sp); momo.x += dx / d * s; momo.z += dz / d * s; return false;
    };
    const steps = Math.round(minutes * 60 / dt), samples = [];
    // sell combo: the pauses between bursts of your own sales, and the combo each of your items sold at
    const gaps = [], tiers = {}; let lastServed = S.st.served || 0, lastT = -1, t = 0;
    // how buyers leave: each one seen at the counter is tallied by mood once it's gone
    const seen = new Set(), moods = {};
    for (let i = 0; i < steps; i++) {
      if (rest > 0) rest -= dt;
      else if (mode === 'harvest') {
        if (stack.length >= bagCap()) mode = 'sell';
        else {
          let best = null, bd = 1e9;
          for (const b of bushes) { if (b.area !== 'home' || !b.active || b.berries <= 0) continue; const d = (b.x - momo.x) ** 2 + (b.z - momo.z) ** 2; if (d < bd) { bd = d; best = b; } }
          if (best && bd > 1) walkTo(best.x, best.z + 0.9);
        }
      } else if (walkTo(serve[0], serve[1]) && !stack.length) { mode = 'harvest'; trips++; if (rand() < idle) rest = 5 + rand() * 10; }
      G.step(dt); t += dt;
      for (const c of G.queue) seen.add(c);
      for (const c of seen) if (!G.queue.includes(c)) { seen.delete(c); const m = c.mood || 'none'; moods[m] = (moods[m] || 0) + 1; }
      if (G.sell && S.st.served > lastServed) {
        const k = S.st.served - lastServed; lastServed = S.st.served;
        if (lastT >= 0 && t - lastT > 1) gaps.push(+(t - lastT).toFixed(1)); lastT = t;
        const m = (1 + Math.min(Math.round((CONFIG.serve.maxMult - 1) / CONFIG.serve.step), Math.floor(G.sell.n / CONFIG.serve.every)) * CONFIG.serve.step).toFixed(2);
        tiers[m] = (tiers[m] || 0) + k;
      }
      if (i % Math.round(60 / dt) === 0) samples.push(Math.round(S.st.earned));
      if (i % 600 === 0) await new Promise(r => setTimeout(r, 0));   // let the page breathe
    }
    const r = { minutes, trips, earned: Math.round(S.st.earned), coins: Math.round(S.coins), perMin: samples, moods };
    if (G.sell) {
      gaps.sort((a, b) => a - b); const q = f => gaps.length ? gaps[Math.min(gaps.length - 1, Math.floor(gaps.length * f))] : 0;
      Object.assign(r, { tips: Math.round(S.st.tips), served: S.st.served, bestServe: S.st.bestServe, gapP50: q(0.5), gapP90: q(0.9), gapMax: q(1), tiers });
    }
    return r;
  }, { minutes, idle, seed });

  await browser.close();
  if (asJson) console.log(JSON.stringify({ file: path.basename(file), seed, ...out, errors }));
  else {
    console.log(`${path.basename(file)} · seed ${seed} · ${out.minutes} min simulated · ${out.trips} trips${idle ? ` · casual (${idle * 100}% of trips end in a 5–15 s pause)` : ''}`);
    console.log(`earned ${out.earned} coins (by minute: ${out.perMin.join(', ')})`);
    if (out.tips != null) {
      console.log(`tips ${out.tips} · hand-served items ${out.served} · best sell combo ${out.bestServe}`);
      console.log(`pause between your sales: median ${out.gapP50} s · 90% ${out.gapP90} s · max ${out.gapMax} s`);
      console.log('items sold at each combo: ' + Object.keys(out.tiers).sort().map(k => `×${k}: ${out.tiers[k]}`).join(' · '));
    }
    console.log('buyers left: ' + Object.entries(out.moods).map(([k, v]) => `${k} ${v}`).join(' · '));
    console.log(errors.length ? `ERRORS (${errors.length}):\n` + errors.join('\n') : 'no console errors');
  }
  process.exit(errors.length ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
