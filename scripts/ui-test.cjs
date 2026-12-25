'use strict';
// Chromium uses the same local origin and CSP as the app. Stand-ins expose only
// the requested bridge and cannot contact the network or load files outside assets.
const { chromium } = require('playwright');
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const origin = 'https://pocket.local/assets/';

async function run(suite, repository = path.resolve(__dirname, '..')) {
  const root = path.resolve(repository, 'app/src/main/assets');
  const translations = fs.readFileSync(path.join(root, 'i18n-en.json'), 'utf8');
  const browser = await chromium.launch({
    executablePath: process.env.CHAT_QA_BROWSER || undefined,
    headless: true,
    args: ['--disable-dev-shm-usage']
  });
  try {
    const errors = [];
    await suite(async (name, init, fixture = {}, options = {}) => {
      const page = await browser.newPage({
        reducedMotion: 'reduce',
        viewport: { width: 393, height: 852 },
        ...options
      });
      page.setDefaultTimeout(5000);
      page.on('pageerror', (e) => errors.push(e.message));
      await page.route('**/*', async (route) => {
        const url = route.request().url();
        if (!url.startsWith(origin)) {
          if (!url.endsWith('/favicon.ico')) errors.push('Unexpected request outside assets');
          return route.abort();
        }
        if (url.startsWith(origin + 'private/')) {
          return route.fulfill({ path: path.resolve(__dirname, '../tests/fixtures/scan-page.jpg') });
        }
        const target = path.resolve(root, decodeURIComponent(url.slice(origin.length).split('?')[0]));
        if (
          !target.startsWith(root + path.sep) ||
          !fs.statSync(target, { throwIfNoEntry: false })?.isFile()
        ) {
          errors.push('Invalid asset ' + path.basename(target));
          return route.abort();
        }
        return route.fulfill({ path: target });
      });
      if (fixture.clock) {
        await page.clock.install({ time: new Date('2026-10-21T08:00:00Z') });
        await page.clock.pauseAt(new Date('2026-10-21T08:01:00Z'));
      }
      await page.addInitScript(init, { ...fixture, translations });
      await page.goto(origin + name + '.html');
      return page;
    });
    assert.deepEqual(errors, []);
  } finally {
    await browser.close();
  }
}
module.exports = { run };
