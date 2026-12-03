#!/usr/bin/env node
/* Headless smoke test for index.html.
   Loads the game in Chromium, plays the core loop with window.momoGame.step
   (harvest -> carry -> SELL circle -> buyers -> coins), checks pad purchases,
   fast-forwards a few minutes and fails on any console error.

   Usage: node tools/smoke.js [--shots DIR] [--minutes N] [--file path/to/index.html]
*/
const path = require('path');
const fs = require('fs');
const { chromium } = require('playwright');

const args = process.argv.slice(2);
const opt = (name, def) => { const i = args.indexOf('--' + name); return i >= 0 ? args[i + 1] : def; };
const FILE = path.resolve(opt('file', path.join(__dirname, '..', 'index.html')));
const SHOTS = opt('shots', '');
const MINUTES = +opt('minutes', 3);

(async () => {
  const browser = await chromium.launch({ args: ['--use-gl=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
  const ctx = await browser.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 1, hasTouch: true, isMobile: true });
  const page = await ctx.newPage();
  const errors = [];
  page.on('console', m => { if (m.type() === 'error') errors.push('console: ' + m.text()); });
  page.on('pageerror', e => errors.push('pageerror: ' + (e.stack || e.message)));
  await page.addInitScript(() => { try { localStorage.clear(); } catch (e) {} });
  await page.goto('file://' + FILE);
  await page.waitForFunction(() => window.momoGame, null, { timeout: 30000 });
  const results = [];
  const ok = (name, pass, detail = '') => { results.push({ name, pass, detail }); console.log(`${pass ? 'PASS' : 'FAIL'}  ${name}${detail ? '  — ' + detail : ''}`); };
  const shot = async name => { if (SHOTS) { fs.mkdirSync(SHOTS, { recursive: true }); await page.screenshot({ path: path.join(SHOTS, name + '.png') }); } };

  await page.waitForTimeout(800);
  await shot('00-start');

  // ---- helpers that run inside the page ----
  await page.evaluate(() => {
    const G = window.momoGame;
    G.__run = (sec, dt = 0.05) => { for (let t = 0; t < sec; t += dt) G.step(dt); };
    G.__goto = (x, z) => { G.momo.x = x; G.momo.z = z; G.momo.vx = G.momo.vz = 0; };
    G.__harvestAndSell = () => {
      // walk to the ripest home bush, fill the bag, then drop it in the SELL circle
      const bushes = G.bushes.filter(b => b.active && b.area === 'home');
      for (let i = 0; i < 200 && G.stack.length < 15; i++) {
        const b = bushes.reduce((a, c) => (c.berries > a.berries ? c : a), bushes[0]);
        G.__goto(b.x + 0.9, b.z); G.__run(0.5);
      }
      const carried = G.stack.length;
      G.__goto(3.4, -7); G.__run(4);
      return carried;
    };
  });

  // ---- 1. core loop: harvest -> SELL -> buyers -> coins ----
  const loop = await page.evaluate(() => {
    const G = window.momoGame, c0 = G.S.coins;
    const carried = G.__harvestAndSell();
    const inBox = G.box.items.length;
    G.__goto(0, 2); G.__run(25);
    return { carried, inBox, coins: G.S.coins - c0, sold: Object.values(G.S.st.sold).reduce((a, b) => a + b, 0) };
  });
  ok('core loop: harvest fills the bag', loop.carried >= 10, `carried ${loop.carried}`);
  ok('core loop: buyers pay coins', loop.coins > 0 && loop.sold > 0, `+${Math.round(loop.coins)} coins, ${loop.sold} sold`);
  await shot('01-after-sale');

  // ---- 2. pads: standing still buys exactly one level ----
  const pad = await page.evaluate(() => {
    const G = window.momoGame, p = G.pads.find(p => p.id === 'price');
    G.S.coins = 100000;
    const lv0 = G.S.lv.price;
    G.__goto(p.x, p.z); G.__run(5);
    const lv1 = G.S.lv.price;
    G.__goto(p.x + 3, p.z); G.__run(0.5);  // step off
    G.__goto(p.x, p.z); G.__run(1.5);      // and back on
    return { lv0, lv1, lv2: G.S.lv.price, coins: G.S.coins };
  });
  ok('pad: one level per visit while standing still', pad.lv1 - pad.lv0 === 1, `Lv ${pad.lv0} -> ${pad.lv1} after 5 s`);
  ok('pad: stepping off and on buys again', pad.lv2 - pad.lv1 === 1, `Lv ${pad.lv1} -> ${pad.lv2}`);

  // ---- 2b. toasts: an unlock is never pushed off by a low-priority toast ----
  const tq = await page.evaluate(() => {
    const G = window.momoGame, el = document.querySelector('#toast'), seen = [];
    G.__run(5);
    const mo = new MutationObserver(() => { if (seen[seen.length - 1] !== el.textContent) seen.push(el.textContent); }); mo.observe(el, { childList: true, characterData: true, subtree: true });
    G.toast('TEST unlock', G.TP.high); G.toast('TEST need coins', G.TP.low); G.toast('TEST rain');
    const first = el.textContent;
    return new Promise(res => setTimeout(() => {   // let the observer see each change
      G.__run(0.05); const during = el.textContent;
      G.__run(3.2);
      setTimeout(() => {
        G.toast('TEST need 2', G.TP.low); G.toast('TEST milestone', G.TP.high); const last = el.textContent;
        mo.disconnect(); res({ first, during, seen: seen.filter(t => t.startsWith('TEST')), last });
      }, 0);
    }, 0));
  });
  ok('toasts: low priority never replaces an unlock', tq.first === 'TEST unlock' && tq.during === 'TEST unlock' && !tq.seen.includes('TEST need coins'), JSON.stringify(tq.seen));
  ok('toasts: queued normal toast shows after the unlock', tq.seen.indexOf('TEST rain') > tq.seen.indexOf('TEST unlock'), JSON.stringify(tq.seen));
  ok('toasts: high priority interrupts low', tq.last === 'TEST milestone', tq.last);

  // ---- 3. fast-forward with friends and events ----
  const ff = await page.evaluate(min => {
    const G = window.momoGame;
    G.S.coins += 5000;
    const fp = G.pads.find(p => p.id === 'friends'); G.__goto(fp.x, fp.z); G.__run(1);
    document.querySelector('#frList button[data-act="recruit"]')?.click();
    document.querySelector('[data-close]')?.click();
    for (const k of ['rush', 'hot', 'rain', 'rainbow']) { G.startEvent(k); G.__run(2); G.endEvent(); }
    const t0 = G.S.st.earned;
    for (let i = 0; i < min * 6; i++) { G.__harvestAndSell(); G.__goto(0, 2); G.__run(4); }
    return { earned: G.S.st.earned - t0, friends: Object.keys(G.S.friends).length };
  }, MINUTES);
  ok('fast-forward: game keeps earning', ff.earned > 0, `+${Math.round(ff.earned)} coins, ${ff.friends} friend(s)`);
  await shot('02-later');

  // ---- 4. world labels stay out of the HUD and the hint bar, and don't pile up ----
  for (const [x, z] of [[0, 2], [3.4, -4.5], [7.5, -1.5], [-1.2, 8.5], [-7, 1]]) {
    const lay = await page.evaluate(async ([x, z]) => {
      const G = window.momoGame; G.__goto(x, z); G.__run(1.2);
      await new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)));   // label sizes arrive from a ResizeObserver after layout
      const rect = el => el.getBoundingClientRect();
      const vis = [...document.querySelectorAll('#labels .wl')].filter(el => !el.classList.contains('off') && !el.classList.contains('zx') && !el.classList.contains('crowd') && !el.querySelector('.fl') && getComputedStyle(el).opacity > 0.5).map(rect);
      const hint = document.querySelector('#hint.on'), hr = hint && rect(hint), hud = Math.max(document.querySelector('#bag').getBoundingClientRect().bottom, document.querySelector('#goal').getBoundingClientRect().bottom);
      const meet = (a, b, m = 6) => a.left + m < b.right && a.right - m > b.left && a.top + m < b.bottom && a.bottom - m > b.top;
      let hintHits = 0, hudHits = 0, overlaps = 0;
      for (const r of vis) { if (hr && meet(r, hr, 0)) hintHits++; if (r.top < hud - 6) hudHits++; }
      for (let i = 0; i < vis.length; i++) for (let j = i + 1; j < vis.length; j++) if (meet(vis[i], vis[j])) overlaps++;
      const which = []; for (let i = 0; i < vis.length; i++) for (let j = i + 1; j < vis.length; j++) if (meet(vis[i], vis[j])) which.push([i, j]);
      return { n: vis.length, hintHits, hudHits, overlaps, which: which.length ? which.map(([i, j]) => [vis[i], vis[j]].map(r => [r.left, r.top, r.right, r.bottom].map(Math.round))) : undefined };
    }, [x, z]);
    ok(`labels at (${x}, ${z}): clear of HUD/hint, no pile-ups`, !lay.hintHits && !lay.hudHits && !lay.overlaps, JSON.stringify(lay));
    await shot(`labels_${x}_${z}`);
  }

  // ---- 5. menus open and close ----
  await page.evaluate(() => { window.momoGame.openHero('goals'); window.momoGame.__run(0.5); });
  await shot('03-hero-goals');
  await page.keyboard.press('Escape');
  await page.evaluate(() => window.momoGame.__run(0.3));

  // ---- 5b. accessibility: dialog focus, tabs, live regions ----
  await page.focus('#bHero'); await page.keyboard.press('Enter'); await page.evaluate(() => window.momoGame.__run(0.3));
  const inSheet = () => page.evaluate(() => !!document.activeElement.closest('#sh-hero'));
  const focusIn = await inSheet();
  let trapped = true; for (let k = 0; k < 14; k++) { await page.keyboard.press(k % 3 ? 'Tab' : 'Shift+Tab'); if (!(await inSheet())) trapped = false; }
  ok('dialog: focus moves into the sheet and Tab stays inside', focusIn && trapped);
  await page.focus('#tab-upg'); await page.keyboard.press('ArrowRight');
  const tab = await page.evaluate(() => ({ focus: document.activeElement.id, sel: document.querySelector('[role=tab][aria-selected=true]').id, panel: document.querySelector('#hrBody').getAttribute('aria-labelledby'), ctl: document.activeElement.getAttribute('aria-controls'), stops: [...document.querySelectorAll('[role=tab]')].filter(t => t.tabIndex === 0).length }));
  ok('tabs: arrow key selects and focuses the next tab', tab.focus === 'tab-ab' && tab.sel === 'tab-ab' && tab.panel === 'tab-ab' && tab.ctl === 'hrBody' && tab.stops === 1, JSON.stringify(tab));
  await page.keyboard.press('Escape');
  const back = await page.evaluate(() => ({ modal: document.querySelector('.sheet.on') ? 1 : 0, focus: document.activeElement.id }));
  ok('dialog: Escape closes it and focus goes back to the opener', !back.modal && back.focus === 'bHero', JSON.stringify(back));
  const live = await page.evaluate(() => {
    const G = window.momoGame, sr = document.querySelector('#sr'), said = [];
    const mo = new MutationObserver(() => said.push(sr.textContent)); mo.observe(sr, { childList: true, characterData: true, subtree: true });
    G.__harvestAndSell(); G.__goto(0, 2); G.__run(20);
    return new Promise(res => setTimeout(() => { mo.disconnect(); res({ said, coins: document.querySelector('#coins').getAttribute('role') || document.querySelector('#coins').getAttribute('aria-live'), rush: document.querySelector('#rush').getAttribute('aria-live') }); }, 0));
  });
  ok('live regions: coins and event timer are quiet; sales are summarised', !live.coins && !live.rush && live.said.some(t => t.startsWith('Sold ')), JSON.stringify(live.said.slice(0, 4)));

  // ---- 5c. performance: no forced reflow from label sizes; sheets patch numbers in place ----
  const perf = await page.evaluate(async () => {
    const G = window.momoGame; let reads = 0;
    for (const k of ['offsetWidth', 'offsetHeight']) {
      const d = Object.getOwnPropertyDescriptor(HTMLElement.prototype, k);
      Object.defineProperty(HTMLElement.prototype, k, { configurable: true, get() { reads++; return d.get.call(this); } });
    }
    G.__harvestAndSell(); G.__goto(0, 2); G.__run(6); G.startEvent('hot'); G.__run(3); G.endEvent();
    const labelReads = reads;
    G.S.coins = 3; G.openHero('upg'); G.__run(0.3);
    const btn = document.querySelector('#hrBody .card button'), txt0 = btn.textContent;
    G.S.coins = 10; G.__run(1);                  // "Need N more" changes: the same button node, new text
    const same = btn.isConnected, txt1 = btn.textContent;
    document.querySelector('[data-close]').click();
    return { labelReads, same, changed: txt0 !== txt1 };
  });
  ok('perf: no offsetWidth/offsetHeight reads in the frame loop', perf.labelReads === 0, `${perf.labelReads} reads`);
  ok('perf: open sheet updates numbers in place (same nodes)', perf.same && perf.changed, JSON.stringify(perf));

  // ---- 5d. music: a track for each place, started by the first tap, cross-faded between places ----
  await page.mouse.click(195, 600);   // a tap: audio may start
  await page.waitForTimeout(600);
  const m1 = await page.evaluate(() => { const M = window.momoGame.Music, t = M.T[M.cur]; return { on: M.on, cur: M.cur, playing: !!t && !t.el.paused, tracks: [...document.querySelectorAll('script[type="audio/mpeg"]')].map(e => e.id) }; });
  ok('music: the home track plays after the first tap', m1.on && m1.cur === 'berries' && m1.playing, JSON.stringify(m1));
  const m2 = await page.evaluate(async () => {
    const G = window.momoGame; G.unlockArea('cloud', true);
    G.__goto(4.2, -18); G.__run(1.2);   // into Cloud Land (it spans z -12 … -36)
    await new Promise(r => setTimeout(r, 3000));   // the fade runs on the audio clock
    const M = G.Music; return { area: G.momo.area, cur: M.cur, cloudPlaying: !M.T.clouds.el.paused, homePaused: M.T.berries.el.paused, t: +M.T.clouds.el.currentTime.toFixed(1) };
  });
  ok('music: walking into Cloud Land cross-fades to its track', m2.cur === 'clouds' && m2.cloudPlaying && m2.homePaused && m2.t > 0, JSON.stringify(m2));
  const m3 = await page.evaluate(() => { const G = window.momoGame; G.S.music = false; G.Music.stop(); G.S.music = true; G.Music.start(); G.__goto(0, 2); G.__run(1.2); return G.Music.cur; });
  ok('music: back home, the home track again', m3 === 'berries', m3);

  // ---- 6. save round-trip ----
  const saved = await page.evaluate(() => { const G = window.momoGame; G.save(); return !!localStorage.getItem('momo-berry-garden-v1'); });
  ok('save: writes to localStorage', saved);

  // ---- 7. reduced motion: no bobbing, no confetti, still no errors ----
  const rmCtx = await browser.newContext({ viewport: { width: 390, height: 844 }, hasTouch: true, isMobile: true, reducedMotion: 'reduce' });
  const rp = await rmCtx.newPage();
  rp.on('console', m => { if (m.type() === 'error') errors.push('rm console: ' + m.text()); });
  rp.on('pageerror', e => errors.push('rm pageerror: ' + (e.stack || e.message)));
  await rp.addInitScript(() => { try { localStorage.clear(); } catch (e) {} });
  await rp.goto('file://' + FILE); await rp.waitForFunction(() => window.momoGame, null, { timeout: 30000 });
  const rm = await rp.evaluate(() => {
    const G = window.momoGame; let maxBob = 0, hearts = 0;
    for (let t = 0; t < 4; t += 0.05) { G.step(0.05); maxBob = Math.max(maxBob, Math.abs(G.momo.pivot.position.y)); }
    G.S.coins = 1e5; const p = G.pads.find(p => p.id === 'price'); G.momo.x = p.x; G.momo.z = p.z;
    for (let t = 0; t < 2; t += 0.05) G.step(0.05);
    return { maxBob, lv: G.S.lv.price };
  });
  ok('reduced motion: no idle bob, purchases still work', rm.maxBob === 0 && rm.lv === 1, JSON.stringify(rm));
  await rmCtx.close();

  ok('no console errors', errors.length === 0, errors.slice(0, 5).join(' | '));
  await browser.close();
  const failed = results.filter(r => !r.pass).length;
  console.log(`\n${results.length - failed}/${results.length} checks passed`);
  process.exit(failed ? 1 : 0);
})().catch(e => { console.error(e); process.exit(2); });
