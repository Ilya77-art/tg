const { chromium } = require('playwright');
const file = process.argv[2], out = process.argv[3];
const ok = (c, m) => { console.log((c ? 'PASS ' : 'FAIL ') + m); if (!c) process.exitCode = 1; };
(async () => {
  const b = await chromium.launch();
  const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, hasTouch: true, isMobile: true });
  await ctx.addInitScript(() => { window.__vib = []; navigator.vibrate = p => { window.__vib.push(JSON.stringify(p)); return true; }; });
  const p = await ctx.newPage(); const errors = [];
  p.on('pageerror', e => errors.push(e.message));
  await p.goto('file://' + file); await p.waitForTimeout(200);
  ok(await p.$eval('#page', el => el.classList.contains('page-enter')), 'first render plays entrance');
  await p.waitForTimeout(900);
  ok((await p.$eval('.hero-number', el => el.textContent)).replace(/\s/g,' ').includes('60 000'), 'hero count-up ends on exact value');
  const vib = () => p.evaluate(() => { const v = window.__vib; window.__vib = []; return v; });
  await vib();
  await p.tap('.bottom-nav [data-nav="students"]'); await p.waitForTimeout(500);
  ok((await vib()).includes('4'), 'nav tap gives selection tick');
  ok(await p.$eval('.bottom-nav', el => el.style.getPropertyValue('--i')) === '2', 'nav thumb moved to index 2');
  // search keeps focus and caret
  await p.tap('#student-search'); await p.keyboard.type('ан', { delay: 60 });
  ok(await p.evaluate(() => document.activeElement.id === 'student-search' && document.activeElement.value === 'ан'), 'search keeps focus while typing');
  ok((await p.$$('#students-list .person-line')).length === 3, 'search "ан" matches name or subject (got ' + (await p.$$('#students-list .person-line')).length + ')');
  await p.fill('#student-search', ''); await p.dispatchEvent('#student-search', 'input');
  // chips
  await p.tap('[data-filter="debt"]'); await p.waitForTimeout(200);
  ok((await p.$$('#students-list .person-line')).length === 1, 'debt chip filters to one student');
  await p.tap('[data-filter="all"]'); await p.waitForTimeout(200);
  // open student, switch tab, close by backdrop
  await p.tap('.person-line'); await p.waitForTimeout(600);
  ok(!!(await p.$('.modal')), 'student sheet opens');
  ok(await p.evaluate(() => document.activeElement.classList.contains('modal')), 'touch: sheet focused, keyboard stays closed');
  await p.tap('[data-student-tab="money"]'); await p.waitForTimeout(500);
  ok(await p.$eval('[data-tabs="m-student"]', el => el.style.getPropertyValue('--i')) === '2', 'segmented thumb slides to Оплаты');
  await p.mouse.click(195, 60); await p.waitForTimeout(400);
  ok(!(await p.$('#modal-root .modal')), 'tap on backdrop closes sheet');
  // swipe down to dismiss
  await p.tap('.person-line'); await p.waitForTimeout(600);
  const head = await p.$eval('.modal-head h2', el => { const r = el.getBoundingClientRect(); return { x: r.x + 20, y: r.y + r.height / 2 }; });
  await p.mouse.move(head.x, head.y); await p.mouse.down();
  for (let i = 1; i <= 8; i++) { await p.mouse.move(head.x, head.y + i * 20); await p.waitForTimeout(16); }
  await p.mouse.up(); await p.waitForTimeout(400);
  ok(!(await p.$('#modal-root .modal')), 'drag sheet down dismisses it');
  // delete payment with undo
  await p.tap('.bottom-nav [data-nav="finance"]'); await p.waitForTimeout(500);
  await p.tap('[data-fin-tab="payments"]'); await p.waitForTimeout(300);
  const before = (await p.$$('.list-panel .person-line')).length;
  await p.tap('.list-panel .person-line'); await p.waitForTimeout(500);
  await p.tap('[data-action="delete-payment"]'); await p.waitForTimeout(600);
  const afterDel = (await p.$$('.list-panel .person-line')).length;
  ok(afterDel === before - 1, `payment removed (${before} -> ${afterDel})`);
  ok(await p.$eval('#toast', el => el.classList.contains('show') && !!el.querySelector('.toast-action')), 'toast offers undo');
  await p.tap('.toast-action'); await p.waitForTimeout(500);
  ok((await p.$$('.list-panel .person-line')).length === before, 'undo restores payment');
  // confirm dialog: Escape cancels
  await p.tap('.bottom-nav [data-nav="calendar"]'); await p.waitForTimeout(500);
  await p.tap('.event-row'); await p.waitForTimeout(500);
  await p.tap('[data-action="event-actions"]'); await p.waitForTimeout(400);
  await vib();
  await p.tap('[data-action="delete-event"]'); await p.waitForTimeout(300);
  ok(!!(await p.$('.confirm')), 'in-app confirm shown');
  ok((await vib()).includes('[24,60,24]'), 'danger confirm gives warning haptic');
  await p.keyboard.press('Escape'); await p.waitForTimeout(300);
  ok(!(await p.$('.confirm')) && !!(await p.$('#modal-root .modal')), 'Escape closes only the confirm');
  await p.keyboard.press('Escape'); await p.waitForTimeout(400);
  // week swipe
  const title1 = await p.$eval('.date-title', el => el.textContent);
  const ws = await p.$eval('.week-strip', el => { const r = el.getBoundingClientRect(); return { x: r.x + r.width / 2, y: r.y + r.height / 2 }; });
  await p.mouse.move(ws.x + 80, ws.y); await p.mouse.down(); await p.mouse.move(ws.x - 20, ws.y, { steps: 5 }); await p.mouse.up(); await p.waitForTimeout(400);
  const title2 = await p.$eval('.date-title', el => el.textContent);
  ok(title1 !== title2, `swipe flips week (${title1} -> ${title2})`);
  await p.tap('[data-action="cal-today"]'); await p.waitForTimeout(300);
  // diary wizard
  await p.tap('.bottom-nav [data-nav="diary"]'); await p.waitForTimeout(500);
  await p.tap('.day-card .btn'); await p.waitForTimeout(500);
  for (let i = 0; i < 9; i++) { await p.tap('.face:nth-child(4)'); await p.waitForTimeout(420); }
  ok(!!(await p.$('#diary-form')), 'diary wizard reaches the save step');
  await vib();
  await p.tap('#diary-form button[type=submit]'); await p.waitForTimeout(700);
  ok((await vib()).some(v => v === '[10,70,22]'), 'save gives success haptic');
  ok(!!(await p.$('.score-ring')), 'diary shows score ring after save');
  // settings: theme + haptics toggle
  await p.tap('.profile-button'); await p.waitForTimeout(500);
  await p.tap('[data-theme-pick="dark"]'); await p.waitForTimeout(300);
  ok(await p.evaluate(() => document.documentElement.dataset.theme === 'dark'), 'theme switch applies dark');
  await p.screenshot({ path: out + '/i-settings-dark.png' });
  await p.tap('[data-theme-pick="auto"]'); await p.waitForTimeout(200);
  await p.tap('label.switch-row:has(#haptics-toggle)'); await p.waitForTimeout(200); await vib();
  await p.tap('.bottom-nav [data-nav="home"]'); await p.waitForTimeout(300);
  ok((await vib()).length === 0, 'haptics off: no vibration');
  // gate: new vault, mismatch -> shake
  await p.tap('.demo-banner'); await p.waitForTimeout(500);
  await p.fill('input[name=pin]', '123456'); await p.fill('input[name=confirm]', '654321');
  await p.tap('#gate-form button[type=submit]'); await p.waitForTimeout(200);
  ok((await p.$eval('#gate-error', el => el.textContent)).includes('не совпадают') && await p.$eval('input[name=pin]', el => el.classList.contains('shake')), 'PIN mismatch shows error and shakes');
  await p.fill('input[name=pin]', '123456'); await p.fill('input[name=confirm]', '123456');
  await p.tap('#gate-form button[type=submit]'); await p.waitForTimeout(1500);
  ok(!!(await p.$('.hero-card')), 'vault created, home renders with empty data');
  await p.tap('.quick:nth-child(3)'); await p.waitForTimeout(500);
  await p.fill('#expense-form input[name=title]', 'Кофе'); await p.fill('#expense-form input[name=amount]', '250');
  await p.tap('#expense-form button[type=submit]'); await p.waitForTimeout(1500);
  ok((await p.$eval('#toast', el => el.textContent)).includes('Расход подтверждён'), 'encrypted save works without the extra checkbox');
  await p.screenshot({ path: out + '/i-empty-home.png', fullPage: true });
  console.log(errors.length ? 'ERRORS:\n' + errors.join('\n') : 'no page errors');
  await b.close();
})();
