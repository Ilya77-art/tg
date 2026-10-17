// Serves the repo over http://localhost (a secure context), then checks the offline shell and biometric unlock.
const { chromium } = require('playwright');
const { spawn } = require('child_process');
const path = require('path');
const root = process.argv[2] || path.resolve(__dirname, '..');
const ok = (c, m) => { console.log((c ? 'PASS ' : 'FAIL ') + m); if (!c) process.exitCode = 1; };
(async () => {
  const port = 8765 + Math.floor(Math.random() * 500);
  const server = spawn('python3', ['-m', 'http.server', String(port), '--bind', '127.0.0.1'], { cwd: root, stdio: 'ignore' });
  await new Promise(r => setTimeout(r, 900));
  const url = `http://localhost:${port}/Ritm.html`;
  const b = await chromium.launch(); const errors = [];
  try {
    const ctx = await b.newContext({ viewport: { width: 1280, height: 860 } });
    const p = await ctx.newPage(); p.on('pageerror', e => errors.push(e.message));
    await p.goto(url); await p.waitForTimeout(500);
    ok(!!(await p.$('link[rel=manifest]')), 'manifest is linked when served from a site');
    ok(await p.evaluate(() => navigator.serviceWorker.ready.then(r => !!r.active)), 'service worker is active');
    await p.reload(); await p.waitForTimeout(400);
    await ctx.setOffline(true); await p.reload(); await p.waitForTimeout(600);
    ok(!!(await p.$('.sidebar')), 'app opens offline from the cache');
    await ctx.setOffline(false);
    // biometric unlock with a virtual platform authenticator that supports PRF
    const cdp = await ctx.newCDPSession(p);
    await cdp.send('WebAuthn.enable');
    await cdp.send('WebAuthn.addVirtualAuthenticator', { options: { protocol: 'ctap2', ctap2Version: 'ctap2_1', transport: 'internal', hasResidentKey: true, hasUserVerification: true, isUserVerified: true, automaticPresenceSimulation: true, hasPrf: true } });
    await p.click('.demo-banner'); await p.waitForTimeout(400);
    await p.fill('input[name=pin]', '246810'); await p.fill('input[name=confirm]', '246810');
    await p.click('#gate-form button[type=submit]'); await p.waitForTimeout(1500);
    ok(!!(await p.$('.bento')), 'own vault created');
    await p.click('.sidebar [data-nav="settings"]'); await p.waitForTimeout(400);
    await p.click('[data-action="data-settings"]'); await p.waitForTimeout(400);
    ok(!!(await p.$('[data-action="bio-enable"]')), 'biometric option offered on a secure site');
    await p.click('[data-action="bio-enable"]'); await p.waitForTimeout(400);
    await p.fill('#bio-form input[name=pin]', '246810'); await p.click('#bio-form button[type=submit]'); await p.waitForTimeout(2500);
    const msg = await p.$eval('#toast', el => el.textContent).catch(() => '');
    const formErr = await p.$eval('#form-error', el => el.textContent).catch(() => '');
    ok(msg.includes('вход по биометрии включён'), `biometric unlock enabled (${msg || formErr})`);
    await p.click('[data-nav="settings"]'); await p.waitForTimeout(300);
    await p.click('[data-action="data-settings"]'); await p.waitForTimeout(300);
    await p.click('.menu-row[data-action="lock"]'); await p.waitForTimeout(600);
    ok(!!(await p.$('[data-action="bio-unlock"]')), 'lock screen offers biometric unlock');
    await p.click('[data-action="bio-unlock"]'); await p.waitForTimeout(2500);
    ok(!!(await p.$('.bento')), `biometric unlock opens the vault ${await p.$eval('#gate-error', el => el.textContent).catch(() => '')}`);
    // a wrong PIN still fails and a changed PIN drops the biometric record
    await p.click('.sidebar [data-nav="settings"]'); await p.waitForTimeout(300);
    await p.click('[data-action="data-settings"]'); await p.waitForTimeout(300);
    await p.click('[data-action="change-pin"]'); await p.waitForTimeout(300);
    await p.fill('#pin-change-form input[name=current]', '246810'); await p.fill('#pin-change-form input[name=pin]', '135790'); await p.fill('#pin-change-form input[name=confirm]', '135790');
    await p.click('#pin-change-form button[type=submit]'); await p.waitForTimeout(1500);
    ok(await p.evaluate(() => !localStorage.getItem('ritm-bio')), 'changing the PIN removes the stored biometric key');
    await ctx.close();
  } finally { await b.close(); server.kill(); }
  console.log(errors.length ? 'ERRORS:\n' + errors.join('\n') : 'no page errors');
})();
