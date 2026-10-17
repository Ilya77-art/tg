const { chromium } = require('playwright');
const file = process.argv[2];
const ok = (c, m) => { console.log((c ? 'PASS ' : 'FAIL ') + m); if (!c) process.exitCode = 1; };
const ptr = (p, type, x, y, target) => p.evaluate(([type, x, y, target]) => { const el = target ? document.querySelector(target) : document.elementFromPoint(x, y); el.dispatchEvent(new PointerEvent(type, { bubbles: true, cancelable: true, clientX: x, clientY: y, pointerId: 7, pointerType: 'touch', isPrimary: true })); }, [type, x, y, target]);
(async () => {
  const b = await chromium.launch(); const errors = [];
  // ---------- phone, clock fixed at 16:30 so today's 14:00 and 15:00 lessons have started
  const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, hasTouch: true, isMobile: true });
  await ctx.addInitScript(() => { window.__vib = []; navigator.vibrate = p => { window.__vib.push(JSON.stringify(p)); return true; }; window.__shared = []; navigator.share = d => { window.__shared.push(d); return Promise.resolve(); }; });
  const p = await ctx.newPage(); p.on('pageerror', e => errors.push(e.message));
  const now = new Date(); now.setHours(16, 30, 0, 0); await p.clock.setFixedTime(now);
  await p.goto('file://' + file); await p.waitForTimeout(400);
  const checks = await p.$$('.tl-check'); ok(checks.length === 2, `started lessons get a done button (${checks.length})`);
  ok(!!(await p.$('[data-action="done-past"]')), 'bulk "mark past" button shown for 2+ started lessons');
  await p.tap('[data-action="done-past"]'); await p.waitForTimeout(700);
  ok((await p.$$('.tl-row.done')).length === 2, 'both lessons marked done');
  ok((await p.$eval('#toast', el => el.textContent)).includes('Отмечено проведёнными: 2'), 'toast confirms bulk marking');
  await p.tap('.toast-action'); await p.waitForTimeout(600);
  ok((await p.$$('.tl-check')).length === 2, 'undo returns lessons to planned');
  await p.tap('.tl-check'); await p.waitForTimeout(600);
  ok((await p.$$('.tl-row.done')).length === 1, 'single check marks one lesson done');
  // reminder share
  await p.tap('.att-btn[data-action="remind"]'); await p.waitForTimeout(300);
  const shared = await p.evaluate(() => window.__shared.at(-1)?.text || '');
  ok(shared.includes('К оплате: 1') && shared.includes('София'), 'reminder text goes to the share sheet');
  // swipe a past planned lesson to done in the calendar list
  await p.tap('.bottom-nav [data-nav="calendar"]'); await p.waitForTimeout(500);
  await p.tap('[data-action="cal-prev"]'); await p.waitForTimeout(400);
  let row = await p.$('.swipe-row[data-done]');
  if (!row) { await p.tap('[data-action="cal-prev"]'); await p.waitForTimeout(400); row = await p.$('.swipe-row[data-done]'); }
  ok(!!row, 'past planned lesson row is swipeable');
  if (row) {
    const id = await row.getAttribute('data-swipe-id'); const box = await row.boundingBox(); const y = box.y + box.height / 2;
    await ptr(p, 'pointerdown', box.x + box.width - 30, y, `.swipe-row[data-swipe-id="${id}"] .event-row`);
    for (let i = 1; i <= 8; i++) { await ptr(p, 'pointermove', box.x + box.width - 30 - i * 20, y, 'body'); await p.waitForTimeout(16); }
    await ptr(p, 'pointerup', box.x + box.width - 190, y, 'body'); await p.waitForTimeout(700);
    ok((await p.$eval('#toast', el => el.textContent)).startsWith('Проведено'), 'swipe left marks the lesson done');
  }
  // global search via keyboard
  await p.keyboard.press('Control+k'); await p.waitForTimeout(400);
  ok(!!(await p.$('#global-search')), 'Ctrl+K opens search');
  await p.fill('#global-search', '23000'); await p.dispatchEvent('#global-search', 'input'); await p.waitForTimeout(150);
  ok((await p.$eval('#search-results', el => el.textContent)).includes('Аренда квартиры'), 'search finds an expense by amount');
  await p.keyboard.press('Escape'); await p.waitForTimeout(350);
  // payment defaults
  await p.tap('.bottom-nav [data-nav="home"]'); await p.waitForTimeout(400);
  await p.tap('.quick[data-action="new-payment"]'); await p.waitForTimeout(400);
  await p.selectOption('#payment-student', 's2'); await p.waitForTimeout(150);
  const pv = await p.$eval('#payment-form', f => [f.elements.amount.value, f.querySelector('#amount-chips button')?.dataset.fillAmount, f.querySelector('#amount-chips button')?.textContent]);
  ok(pv[0] === pv[1] && pv[2].startsWith('Долг'), `payment amount follows the student debt (${pv[0]} = ${pv[2]})`);
  await p.tap('#amount-chips button:nth-child(2)'); await p.waitForTimeout(100);
  ok(await p.$eval('#payment-form input[name=amount]', i => i.value) === '6400', 'amount chip fills the package price');
  await p.tap('[data-action="close"]'); await p.waitForTimeout(350);
  // chart tooltip on tap
  await p.tap('.bottom-nav [data-nav="finance"]'); await p.waitForTimeout(500);
  const hit = await p.$$('.panel .chart .hit'); await hit[hit.length - 1].tap(); await p.waitForTimeout(200);
  ok(await p.$eval('#tip', el => el.classList.contains('show') && el.textContent.includes('получено')), 'tapping a chart column shows a tooltip');
  // goal + tax settings feed the finance hero
  await p.tap('.finance-hero [data-action="profile-settings"]'); await p.waitForTimeout(400);
  await p.fill('#profile-form input[name=goal]', '120000'); await p.selectOption('#profile-form select[name=taxRate]', '4');
  await p.tap('#profile-form button[type=submit]'); await p.waitForTimeout(700);
  const fh = await p.$eval('.finance-hero', el => el.innerText);
  ok(fh.includes('Налог НПД 4%') && fh.includes('Цель месяца'), 'goal and NPD tax appear in finance');
  await p.tap('.bottom-nav [data-nav="home"]'); await p.waitForTimeout(400);
  ok((await p.$eval('.hero-goal', el => el.innerText)).includes('Цель месяца'), 'home hero tracks the goal');
  console.log('vibrations:', (await p.evaluate(() => window.__vib.length)) > 5 ? 'recorded' : 'MISSING');
  await ctx.close();
  // ---------- desktop: drag a lesson in the week grid
  const dctx = await b.newContext({ viewport: { width: 1366, height: 900 } });
  const d = await dctx.newPage(); d.on('pageerror', e => errors.push('desktop: ' + e.message));
  await d.clock.setFixedTime(now); await d.goto('file://' + file); await d.waitForTimeout(300);
  await d.click('.sidebar [data-nav="calendar"]'); await d.waitForTimeout(500);
  ok(!!(await d.$('.week-grid')), 'desktop week view is a time grid');
  const ev = await d.$('.wg-col.is-today .wg-event[data-drag]'); const eb = await ev.boundingBox(); const name = await ev.$eval('strong', s => s.textContent);
  const cols = await d.$$('.wg-col'); const todayIdx = await d.$$eval('.wg-col', cs => cs.findIndex(c => c.classList.contains('is-today')));
  const target = await cols[todayIdx === 6 ? 5 : todayIdx + 1].boundingBox();
  await d.mouse.move(eb.x + eb.width / 2, eb.y + 10); await d.mouse.down();
  await d.mouse.move(target.x + target.width / 2, eb.y + 10 + 52, { steps: 8 }); await d.mouse.up(); await d.waitForTimeout(800);
  ok((await d.$eval('#toast', el => el.textContent)).startsWith('Перенесено на'), `drag moves "${name}" to another day/time`);
  ok(!(await d.$('#modal-root .modal')), 'drop does not open the lesson card');
  await d.click('.toast-action'); await d.waitForTimeout(500);
  ok(!!(await d.$(`.wg-col.is-today .wg-event[data-drag]`)), 'undo puts the lesson back');
  // click on an empty slot opens the event form with that time
  await d.clock.setFixedTime(new Date(now.getTime() + 5000));
  const col = await d.$('.wg-col:not(.is-today)'); const cb = await col.boundingBox();
  await d.mouse.click(cb.x + cb.width / 2, cb.y + 52 * 1 + 5); await d.waitForTimeout(500);
  ok((await d.$eval('#event-form input[name=time]', i => i.value)) === '10:00', 'empty slot click pre-fills the time');
  console.log(errors.length ? 'ERRORS:\n' + errors.join('\n') : 'no page errors');
  await b.close();
})();
