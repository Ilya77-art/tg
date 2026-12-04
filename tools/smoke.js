#!/usr/bin/env node
/* Smoke test + simple bot for Momo's Berry Garden.
   Loads the game headless, fast-forwards it with momoGame.step and fails on any console error or page error.
   A bot harvests the nearest bushes and drops the bag in the SELL circle, so the core loop runs end to end.

   node tools/smoke.js [file.html] [--minutes=6] [--seed=7] [--idle=0.5] [--orders] [--json]
   --orders: skip the tutorial so special orders are offered; the bot accepts the ones it can fill (strawberries only)
   and reports how much of each order's time it used. Event challenges are always reported.
*/
const path = require('path');
const { chromium } = require('playwright');

const args = process.argv.slice(2);
const file = path.resolve(args.find(a => !a.startsWith('--')) || path.join(__dirname, '..', 'index.html'));
const opt = k => { const a = args.find(a => a.startsWith(`--${k}=`)); return a ? a.split('=')[1] : null; };
const minutes = +(opt('minutes') || 6), seed = +(opt('seed') || 7), asJson = args.includes('--json');
const idle = +(opt('idle') || 0), orders = args.includes('--orders');   // a casual player: after this share of trips, stand around for 5–15 s before going back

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

  const out = await page.evaluate(async ({ minutes, idle, seed, orders }) => {
    const G = window.momoGame, { S, momo, stack, bushes } = G, dt = 1 / 30;
    const bagCap = () => CONFIG.bag.start + S.lv.bag * CONFIG.bag.perLevel;
    const serve = [3.4, -7];
    let mode = 'harvest', trips = 0, rest = 0, dice = seed * 7919 + 1;
    const rand = () => (dice = (dice * 16807) % 2147483647) / 2147483647;   // the bot's own dice, so it doesn't change the game's
    const walkTo = (x, z) => {   // walk at Hello Kitty's real speed; the game's own collision code keeps her on the ground
      const sp = CONFIG.player.speed * (1 + S.lv.walk * CONFIG.upgrades.walk.perLevel) * dt, dx = x - momo.x, dz = z - momo.z, d = Math.hypot(dx, dz);
      if (d < 0.05) return true; const s = Math.min(d, sp); momo.x += dx / d * s; momo.z += dz / d * s; return false;
    };
    const steps = Math.round(minutes * 60 / dt), samples = [], repAt = [];
    // sell combo: the pauses between bursts of your own sales, and the combo each of your items sold at
    const gaps = [], tiers = {}; let lastServed = S.st.served || 0, lastT = -1, t = 0;
    // how buyers leave: each one seen at the counter is tallied by mood once it's gone
    const seen = new Set(), moods = {};
    // special orders the bot took on, and the event challenges it met
    const ord = { offered: 0, accepted: 0, done: 0, late: 0, used: [], coins: 0 }, offers = new Set(); let cur = null, doneN = S.st.orders || 0;
    const eg = { n: 0, done: 0, coins: 0, kinds: {} }, goals = new Set();
    // with --orders: past the tutorial (one purchase made) so events and orders run, and sheets the bot walks into get closed
    if (orders && G.OR) { S.tut = 99; S.bought = Math.max(S.bought, 1); }
    const closeSheets = () => { if (document.querySelector('.sheet.on')) dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' })); };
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
      if (orders && G.OR) {
        const o = G.OR.offer;
        if (o && !offers.has(o)) { offers.add(o); ord.offered++; if (o.lines.every(L => L.type === 'berry')) { G.closeOffer(true); ord.accepted++; cur = { o, t0: t }; } }
        if (cur && S.order !== cur.o) { if (S.st.orders > doneN) { ord.done++; ord.used.push((t - cur.t0) / cur.o.secs); ord.coins += cur.o.reward; } else ord.late++; doneN = S.st.orders; cur = null; }
      }
      if (G.EV && G.EV.goal && !goals.has(G.EV.goal)) { goals.add(G.EV.goal); eg.n++; }
      for (const g of goals) if (g.done && !g.paid) { g.paid = 1; eg.done++; eg.coins += g.reward; eg.kinds[g.kind] = (eg.kinds[g.kind] || 0) + 1; }
      if (orders) closeSheets();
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
      if (S.rep && G.repStars && G.repStars() > repAt.length) repAt.push(Math.round(t / 6) / 10);   // minute each reputation star came
      if (i % 600 === 0) await new Promise(r => setTimeout(r, 0));   // let the page breathe
    }
    for (const g of goals) if (!g.done) eg.kinds[g.kind + ' missed'] = (eg.kinds[g.kind + ' missed'] || 0) + 1;
    ord.used.sort((a, b) => a - b);
    const r = { minutes, trips, earned: Math.round(S.st.earned), coins: Math.round(S.coins), perMin: samples, moods, eg, ord: orders ? ord : null, rep: S.rep ? { pts: Math.round(S.rep.pts), at: repAt } : null };
    if (G.sell) {
      gaps.sort((a, b) => a - b); const q = f => gaps.length ? gaps[Math.min(gaps.length - 1, Math.floor(gaps.length * f))] : 0;
      Object.assign(r, { tips: Math.round(S.st.tips), served: S.st.served, bestServe: S.st.bestServe, gapP50: q(0.5), gapP90: q(0.9), gapMax: q(1), tiers });
    }
    return r;
  }, { minutes, idle, seed, orders });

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
    const pc = v => `${Math.round(v / Math.max(1, out.earned) * 100)}%`, E = out.eg;
    console.log(`event challenges: ${E.done}/${E.n} done · ${E.coins} coins (${pc(E.coins)} of income) · ` + Object.entries(E.kinds).map(([k, v]) => `${k} ${v}`).join(' · '));
    if (out.rep) console.log(`reputation: ${out.rep.pts} points · stars at minute ${out.rep.at.join(', ') || '-'}`);
    if (out.ord) { const O = out.ord, q = f => O.used.length ? Math.round(O.used[Math.min(O.used.length - 1, Math.floor(O.used.length * f))] * 100) + '%' : '-';
      console.log(`special orders: offered ${O.offered} · accepted ${O.accepted} · filled ${O.done} · late ${O.late} · time used median ${q(0.5)}, max ${q(1)} · ${O.coins} coins (${pc(O.coins)} of income)`); }
    console.log(errors.length ? `ERRORS (${errors.length}):\n` + errors.join('\n') : 'no console errors');
  }
  process.exit(errors.length ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
