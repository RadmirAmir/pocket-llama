// Exercise the actual assets with a synthetic Play bridge. All asset requests stay in memory.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright');

const assets = path.resolve(__dirname, '../app/src/main/assets');
const dictionary = fs.readFileSync(path.join(assets, 'i18n-en.json'), 'utf8');
const origin = 'https://pocket.invalid';

async function open(browser, language, screen) {
  const page = await browser.newPage({
    viewport: { width: language === 'ru' ? 320 : 393, height: 800 },
    reducedMotion: 'reduce'
  });
  const errors = [];
  page.on('pageerror', (error) => errors.push(error.message));
  page.setDefaultTimeout(5000);
  await page.route('**/*', (route) => {
    const url = new URL(route.request().url());
    const file = path.resolve(assets, decodeURIComponent(url.pathname.slice(1)));
    if (url.origin !== origin || !file.startsWith(assets + path.sep) || !fs.existsSync(file)) {
      errors.push('Unexpected resource ' + url.href);
      return route.abort();
    }
    return route.fulfill({ path: file });
  });
  await page.addInitScript(
    ({ language, dictionary, screen }) => {
      const common = {
        language: () => language,
        translations: () => dictionary,
        appearance: () => (language === 'ru' ? 'light' : 'dark')
      };
      window.actions = [];
      if (screen === 'chat') {
        window.Pocket = {
          ...common,
          ready() {
            window.PocketEvents({ type: 'boot', data: { isPlay: true, messages: [] } });
            window.PocketEvents({ type: 'state', data: { ready: true, model: 'Local.gguf' } });
          },
          save() {},
          send(id, body) {
            window.actions.push({ id, web: JSON.parse(body).web });
          },
          report(...args) {
            window.actions.push({ report: args });
          }
        };
        return;
      }
      const item = {
        id: 'meeting',
        title: 'QA',
        created: Date.now(),
        samples: 160000,
        state: 'done',
        asr_done: 1,
        has_summary: true,
        turnCount: 1,
        summaryTag: 'v1',
        summary: '## QA\n- Synthetic example. [#1]'
      };
      const config = {
        modelName: 'Local.gguf', projectorName: '', backend: 'cpu', contextPerSlot: 2048,
        slots: 1, threads: 4, gpuLayers: 0, budgetMiB: 0, systemReserveMiB: 1536,
        unknownKvMiB: 1024, port: 8080, lan: false, cacheK: 'f16', cacheV: 'f16', mmap: true
      };
      window.Studio = {
        ...common,
        ready() {
          window.StudioEvents({ type: 'boot', data: { isPlay: true, reporting: true } });
        },
        speechPreferences: () => '{}',
        call(request, action, raw) {
          const args = JSON.parse(raw);
          window.actions.push({ action, args });
          let value = { ok: true };
          if (action === 'snapshot')
            value = args.library ? { library: { items: [item] } } : args.id ? { meeting: item } : {};
          if (action === 'detail') value = item;
          if (action === 'turns') value = { id: item.id, turns: [], total: 0, offset: 0, query: '' };
          if (action === 'config' || action === 'saveConfig') {
            if (action === 'saveConfig') Object.assign(config, args);
            value = {
              isPlay: true, config: { ...config }, models: [{ name: config.modelName, bytes: 1e9 }],
              projectors: [], backends: ['cpu'], availableBytes: 3e9, totalBytes: 8e9,
              appearance: common.appearance(), version: '4.1.1', status: 'Модель остановлена'
            };
          }
          window.StudioEvents({ type: 'reply', data: { request, value } });
        }
      };
    },
    { language, dictionary, screen }
  );
  await page.goto(origin + '/' + screen + '.html');
  assert.equal(await page.locator('html').getAttribute('lang'), language);
  return { page, errors };
}

async function chat(browser, language, report) {
  const { page, errors } = await open(browser, language, 'chat');
  const intro = await page.locator('.intro').innerText();
  assert.match(intro, language === 'en' ? /model runs on your phone/i : /модель работает на телефоне/i);
  assert.doesNotMatch(intro, /web search|интернет-поиск/i);
  await page.locator('#tools').click();
  await page.locator('#ragEnabled').waitFor();
  assert(await page.locator('#webEnabled').isHidden(), 'Play hides the web switch');
  assert(await page.locator('#webDescription').isHidden());
  assert.doesNotMatch(await page.locator('#toolsPanel').innerText(), /web search|интернет-поиск|Перед включением Pocket|SearXNG/i);
  await page.locator('#closeTools').click();
  assert(await page.locator('#webBadge').isHidden());
  await page.locator('#input').fill('Local QA');
  await page.locator('#send').click();
  const [{ id, web }] = await page.evaluate(() => window.actions);
  assert.equal(web, false);
  await page.evaluate((id) => {
    window.PocketEvents({ type: 'chunk', data: { id, content: 'Synthetic response' } });
    window.PocketEvents({ type: 'complete', data: { id, reason: 'stop' } });
  }, id);
  await page.getByRole('button', { name: report, exact: true }).click();
  assert.deepEqual(await page.evaluate(() => window.actions.at(-1)), { report: [id] });
  assert.deepEqual(errors, []);
  await page.close();
}

async function studio(browser, language, report) {
  const { page, errors } = await open(browser, language, 'studio');
  await page.locator('body.google-play #openSpeech').waitFor();
  assert(await page.locator('#importVideo').isHidden(), 'Play hides video import');
  await page.locator('#navSettings').click();
  await page.locator('.advanced-toggle').click();
  await page.locator('#advancedFields [data-key="threads"]').fill('3');
  assert.equal(await page.locator('[data-key="lan"], [data-key="port"]').count(), 0);
  assert.doesNotMatch(await page.locator('#settingsContent').innerText(), /copy API key|скопировать ключ API|локальной сети|local network/i);
  await page.locator('.save-settings').click();
  const saved = await page.evaluate(() => window.actions.find((v) => v.action === 'saveConfig').args);
  assert.equal(saved.threads, 3);
  assert(!('port' in saved || 'lan' in saved), 'Settings save omits network fields');
  const privacy = language === 'en' ? 'Privacy policy' : 'Политика конфиденциальности';
  await page.getByRole('button', { name: privacy, exact: true }).click();
  assert.deepEqual(await page.evaluate(() => window.actions.at(-1)), { action: 'privacy', args: {} });
  await page.locator('#navLibrary').click();
  await page.locator('#openSpeech').click();
  const disclosure = page.locator('#syntheticSpeech');
  await disclosure.waitFor();
  assert.match(await disclosure.innerText(), language === 'en' ? /AI-generated voice/ : /Голос создан ИИ/);
  await page.locator('#speechReport').filter({ hasText: report }).click();
  await page.locator('#speechBack').click();
  await page.locator('.meeting-row').first().click();
  await page.locator('#summaryReport').filter({ hasText: report }).click();
  const actions = await page.evaluate(() => window.actions);
  assert.deepEqual(actions.filter((a) => a.action === 'report').map((a) => a.args), [
    { surface: 'speech' }, { surface: 'summary' }
  ]);
  assert(!actions.some((v) => v.action === 'copyApiKey' || v.action === 'importVideo'));
  assert.deepEqual(errors, []);
  await page.close();
}

(async () => {
  const browser = await chromium.launch({
    headless: true,
    executablePath: process.env.CHAT_QA_BROWSER || undefined,
    args: ['--no-sandbox', '--disable-dev-shm-usage']
  });
  try {
    for (const language of ['ru', 'en']) {
      const report = language === 'ru' ? 'Сообщить о проблеме' : 'Report an issue';
      await chat(browser, language, report);
      await studio(browser, language, report);
      console.log('PASS: Play ' + language + ' chat, settings, privacy, speech and summary report actions');
    }
  } finally {
    await browser.close();
  }
})().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
