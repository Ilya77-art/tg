const { chromium } = require('playwright');
const file = process.argv[2];
const ok = (c, m) => { console.log((c ? 'PASS ' : 'FAIL ') + m); if (!c) process.exitCode = 1; };
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 'base64');
(async () => {
  const b = await chromium.launch(); const errors = [];
  const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, hasTouch: true, isMobile: true });
  await ctx.addInitScript(() => {
    window.__shared = []; navigator.share = d => { window.__shared.push(d); return Promise.resolve(); };
    window.__printed = 0; window.print = () => { window.__printed++; window.__printHTML = document.querySelector('#print-root')?.innerHTML; dispatchEvent(new Event('afterprint')); };
    window.BarcodeDetector = class { constructor() {} async detect() { return [{ rawValue: 't=20261015T1534&s=1234.50&fn=9282440300&i=12345&fp=987654&n=1' }]; } };
  });
  const p = await ctx.newPage(); p.on('pageerror', e => errors.push(e.message));
  await p.goto('file://' + file); await p.waitForTimeout(400);
  // text size and contrast
  await p.tap('.profile-button'); await p.waitForTimeout(400);
  await p.tap('[data-scale-pick="125"]'); await p.waitForTimeout(300);
  ok(await p.evaluate(() => getComputedStyle(document.body).zoom === '1.25'), 'A++ scales the interface to 125%');
  const nav = await p.$eval('.bottom-nav', el => { const r = el.getBoundingClientRect(); return r.bottom <= innerHeight + 1 && r.left >= -1 && r.right <= innerWidth + 1; });
  ok(nav, 'bottom bar stays inside the screen at 125%');
  await p.tap('.bottom-nav [data-nav="students"]'); await p.waitForTimeout(400); await p.tap('.student-line'); await p.waitForTimeout(500);
  const sheet = await p.$eval('.modal', el => { const r = el.getBoundingClientRect(); return r.top >= 0 && r.bottom <= innerHeight + 2; });
  ok(sheet, 'sheet fits the screen at 125%');
  await p.tap('[data-action="close"]'); await p.waitForTimeout(350);
  await p.tap('.profile-button'); await p.waitForTimeout(400); await p.tap('[data-scale-pick="100"]'); await p.waitForTimeout(200);
  await p.tap('label.switch-row:has(#contrast-toggle)'); await p.waitForTimeout(200);
  ok(await p.evaluate(() => document.documentElement.dataset.contrast === 'more'), 'contrast switch turns on high contrast');
  await p.tap('label.switch-row:has(#contrast-toggle)'); await p.waitForTimeout(200);
  // templates
  await p.tap('[data-action="templates-settings"]'); await p.waitForTimeout(400);
  await p.fill('#templates-form textarea[name=debt]', 'Добрый день! {ученик}: долг {долг}. {преподаватель}');
  ok((await p.$eval('#template-preview', el => el.textContent)).startsWith('Добрый день! Анна Смирнова: долг'), 'template preview fills placeholders live');
  await p.tap('#templates-form button[type=submit]'); await p.waitForTimeout(500);
  await p.tap('.bottom-nav [data-nav="home"]'); await p.waitForTimeout(400);
  await p.tap('.att-btn[data-action="remind"]'); await p.waitForTimeout(300);
  const sharedText = await p.evaluate(() => window.__shared.at(-1)?.text || '');
  ok(/^Добрый день! София Кузнецова: долг 1\s600\s₽\. Илья$/.test(sharedText), `reminder uses the saved template (${JSON.stringify(sharedText)})`);
  // move form quick chips + undo
  await p.tap('.bottom-nav [data-nav="calendar"]'); await p.waitForTimeout(400);
  await p.tap('.event-row'); await p.waitForTimeout(400); await p.tap('[data-action="move-event"]'); await p.waitForTimeout(400);
  await p.tap('[data-move-date]:nth-child(2)'); await p.tap('[data-move-hours="1"]'); await p.waitForTimeout(100);
  const mv = await p.$eval('#move-form', f => [f.elements.date.value, f.elements.time.value]);
  const tmr = await p.evaluate(() => { const d = new Date(); d.setDate(d.getDate() + 1); return d.toISOString().slice(0, 10); });
  ok(mv[0] === tmr && mv[1] === '15:00', `move chips set tomorrow +1h (${mv.join(' ')})`);
  await p.tap('#move-form button[type=submit]'); await p.waitForTimeout(700);
  ok((await p.$eval('#toast', el => el.textContent)).startsWith('Перенесено на') && !!(await p.$('.toast-action')), 'move is undoable');
  await p.tap('.toast-action'); await p.waitForTimeout(500);
  // report builder + print
  await p.tap('.bottom-nav [data-nav="students"]'); await p.waitForTimeout(400); await p.tap('.student-line'); await p.waitForTimeout(400);
  await p.tap('[data-student-tab="notes"]'); await p.waitForTimeout(300); await p.tap('[data-action="report"]'); await p.waitForTimeout(500);
  let txt = await p.$eval('#report-text', t => t.value);
  ok(txt.includes('Посещаемость:') && txt.includes('Что изучали:'), 'report includes attendance and notes');
  await p.tap('.check-chip:has(input[value="stats"])'); await p.waitForTimeout(150);
  txt = await p.$eval('#report-text', t => t.value);
  ok(!txt.includes('Посещаемость:'), 'unchecking a section rebuilds the report');
  await p.tap('[data-report-from]:nth-child(3)'); await p.waitForTimeout(150);
  ok(await p.$eval('#report-range', f => f.elements.from.value !== f.elements.to.value && !!f.querySelector('[data-report-from].on')), 'period chip sets the range');
  await p.tap('[data-action="print-report"]'); await p.waitForTimeout(300);
  ok(await p.evaluate(() => window.__printed === 1 && /<h2>Что изучали<\/h2><ul><li>/.test(window.__printHTML || '') && !document.body.classList.contains('printing')), 'PDF prints a formatted report and cleans up');
  await p.tap('[data-action="close"]'); await p.waitForTimeout(350);
  // receipt QR
  await p.tap('.bottom-nav [data-nav="home"]'); await p.waitForTimeout(300); await p.tap('.quick[data-action="new-expense"]'); await p.waitForTimeout(400);
  await p.setInputFiles('[data-receipt-qr]', { name: 'check.png', mimeType: 'image/png', buffer: PNG }); await p.waitForTimeout(500);
  const ex = await p.$eval('#expense-form', f => [f.elements.amount.value, f.elements.date.value, f.elements.title.value, f.elements.receipt.files.length]);
  ok(ex[0] === '1234.5' && ex[1] === '2026-10-15' && ex[2] === 'Покупка по чеку' && ex[3] === 1, `receipt QR fills amount, date, title and attaches the photo (${ex.join(' | ')})`);
  await p.tap('[data-action="close"]'); await p.waitForTimeout(350);
  // forecast accuracy (demo has four months of history)
  await p.tap('.hero-stats [data-action="forecast-menu"]'); await p.waitForTimeout(400); await p.tap('[data-forecast-section="accuracy"]'); await p.waitForTimeout(300);
  ok((await p.$$('.acc-row')).length === 4 && (await p.$eval('.focus-number strong', s => s.textContent)).endsWith('%'), 'accuracy tab compares 4 past forecasts with actuals');
  await p.tap('[data-action="close"]'); await p.waitForTimeout(350);
  console.log(errors.length ? 'ERRORS:\n' + errors.join('\n') : 'no page errors');
  await b.close();
})();
