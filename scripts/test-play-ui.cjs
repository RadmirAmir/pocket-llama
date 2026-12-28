// Exercise the actual assets with a synthetic Play bridge. All asset requests stay in memory.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright');

const assets = path.resolve(__dirname, '../app/src/main/assets');
const dictionary = fs.readFileSync(path.join(assets, 'i18n-en.json'), 'utf8');
const origin = 'https://pocket.invalid';

async function open(browser, language, screen, personalVideo = false) {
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
    ({ language, dictionary, screen, personalVideo }) => {
      const common = {
        language: () => language,
        translations: () => dictionary,
        appearance: () => (language === 'ru' ? 'light' : 'dark')
      };
      window.actions = [];
      if (screen === 'chat') {
        window.consent = [];
        window.Pocket = {
          ...common,
          ready() {
            window.PocketEvents({ type: 'boot', data: { isPlay: true, messages: [] } });
            window.PocketEvents({ type: 'state', data: { ready: true, model: 'Local.gguf' } });
          },
          save() {},
          openWebSource(url) {
            window.actions.push({ url });
          },
          setWebSearch(enabled) {
            window.consent.push(enabled);
          },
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
          window.StudioEvents({ type: 'boot', data: { isPlay: true, personalVideo, reporting: true } });
        },
        speechPreferences: () => '{}',
        call(request, action, raw) {
          const args = JSON.parse(raw);
          window.actions.push({ action, args });
          let value = { ok: true };
          if (action === 'snapshot')
            value = args.library ? { library: { items: [item] } } : args.id ? { meeting: item } : {};
          if (action === 'detail') value = item;
          if (action === 'videoRoute') {
            const host = new URL(args.url).hostname;
            value = { download: host === 'media.example' || (personalVideo && ['youtu.be', 'www.youtube.com'].includes(host) && !args.youtubeReference) };
          }
          if (action === 'importVideo') {
            item.video = true;
            item.video_platform = args.saveMp4 ? 'Youtube' : 'media.example';
            item.video_stage = args.saveMp4 ? 'ready_saved' : 'ready';
            value = { id: item.id };
          }
          if (action === 'turns') value = { id: item.id, turns: [], total: 0, offset: 0, query: '' };
          if (action === 'config' || action === 'saveConfig') {
            if (action === 'saveConfig') Object.assign(config, args);
            value = {
              isPlay: true, config: { ...config }, models: [{ name: config.modelName, bytes: 1e9 }],
              projectors: [], backends: ['cpu'], availableBytes: 3e9, totalBytes: 8e9,
              appearance: common.appearance(), version: '4.1.3', status: 'Модель остановлена'
            };
          }
          window.StudioEvents({ type: 'reply', data: { request, value } });
        }
      };
    },
    { language, dictionary, screen, personalVideo }
  );
  await page.goto(origin + '/' + screen + '.html');
  assert.equal(await page.locator('html').getAttribute('lang'), language);
  return { page, errors };
}

async function chat(browser, language, report) {
  const { page, errors } = await open(browser, language, 'chat');
  const intro = await page.locator('.intro').innerText();
  assert.match(intro, language === 'en' ? /model runs on your phone/i : /модель работает на телефоне/i);
  assert.match(intro, language === 'en' ? /web search is optional/i : /интернет-поиск включается отдельно/i);
  await page.locator('#tools').click();
  await page.locator('#ragEnabled').waitFor();
  const webSwitch = page.locator('#webEnabled');
  assert(await webSwitch.isVisible(), 'Play offers optional web search');
  assert(!(await webSwitch.isChecked()), 'Play search defaults to off');
  const disclosure = page.locator('#webDescription');
  assert(await disclosure.isVisible());
  const providers = await disclosure.innerText();
  for (const name of ['Exa', 'ReaderFunded', 'Wiby', 'GDELT', 'IP', 'Algolia', language === 'en' ? 'Wikipedia' : 'Википеди'])
    assert(providers.includes(name), 'Missing disclosure for ' + name);
  assert.match(providers, language === 'en'
    ? /Web and news.*Exa first.*fails.*rate limit.*no usable results.*automatically sends a query to ReaderFunded/
    : /сайтам и новостям сначала получает Exa.*сбое.*лимита.*отсутствии подходящих результатов.*автоматически отправляет запрос в ReaderFunded/);
  assert.match(providers, language === 'en'
    ? /only reader-supported sites.*Wiby.*Wikipedia.*GDELT.*Hacker News via Algolia.*Wikipedia feed.*only the date and language/
    : /только на сайтах, которые финансируют читатели.*Wiby.*Википедия.*GDELT.*Hacker News через Algolia.*лента Википедии.*только дата и язык/);
  assert.match(providers, language === 'en'
    ? /Exa may use queries to train models.*ReaderFunded logs the query.*User-Agent.*personal data/
    : /Exa может обучать модели на запросах.*ReaderFunded записывает запрос.*User-Agent.*личными данными/);
  assert.doesNotMatch(providers, /Parallel|DuckDuckGo|Bing|Google News|Google Новост|API key|ключ API/i);
  assert.equal(await page.locator('#toolsPanel input[type=password]').count(), 0);
  assert.match(await page.locator('#toolsPanel').innerText(), /SearXNG/i);
  assert.deepEqual(await page.evaluate(() => window.consent), []);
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
  await page.locator('#tools').click();
  await webSwitch.click();
  assert(!(await webSwitch.isChecked()), 'Wait for native consent before enabling web requests');
  assert.deepEqual(await page.evaluate(() => window.consent), [true]);
  await page.evaluate(() => window.PocketEvents({ type: 'webState', data: { enabled: false } }));
  assert(!(await webSwitch.isChecked()), 'Declining leaves web search off');
  await webSwitch.click();
  assert.deepEqual(await page.evaluate(() => window.consent), [true, true]);
  await page.evaluate(() => window.PocketEvents({ type: 'webState', data: { enabled: true } }));
  assert(await webSwitch.isChecked());
  assert(await page.locator('#webBadge').isVisible());
  await page.locator('#closeTools').click();
  const query = 'поиск & locale=en #test';
  async function search(sources, failedEngines) {
    await page.locator('#input').fill('Web QA');
    await page.locator('#send').click();
    assert.equal(await page.evaluate(() => window.actions.at(-1).web), true);
    await page.evaluate((result) => {
      const id = window.actions.at(-1).id;
      window.PocketEvents({ type: 'webSources', data: { id, result } });
      if (result.sources.length) {
        window.PocketEvents({ type: 'chunk', data: { id, content: 'Result [W1]' } });
        window.PocketEvents({ type: 'complete', data: { id, reason: 'stop' } });
      } else {
        window.PocketEvents({ type: 'failed', data: { id, message: 'No results' } });
      }
    }, { queries: [query], sources, failedEngines });
    assert.equal(await page.getByRole('button', { name: /DuckDuckGo|Parallel/ }).count(), 0);
    return page.locator('.web-sources').last();
  }
  const reader = { citation: 'W1', engine: 'pocket readerfunded', url: 'https://example.org/one', title: 'First' };
  const other = { citation: 'W2', url: 'https://example.org/two', title: 'Second' };
  const fallback = await search([reader], ['pocket exa']);
  const credit = { name: 'ReaderFunded', exact: true };
  assert.match(await fallback.locator('summary').innerText(), /ReaderFunded \(1\)/);
  assert(await page.getByRole('button', credit).isVisible(), 'Credit stays visible with sources collapsed');
  assert(!await page.evaluate(() => window.actions.some(a => a.url)));
  await page.getByRole('button', credit).click();
  assert.deepEqual(await page.evaluate(() => window.actions.at(-1)), { url: 'https://readerfunded.com/' });
  await fallback.locator('summary').click();
  await fallback.locator('.web-credits').getByRole('button', credit).waitFor();
  assert.equal(await page.getByRole('button', credit).count(), 1);
  assert((await fallback.innerText()).includes(query));
  assert.match(await fallback.locator('.knowledge-hint').last().innerText(), /Exa/);
  assert.doesNotMatch(await fallback.innerText(), /pocket exa|pocket readerfunded|Parallel|DuckDuckGo/);
  await fallback.locator('summary').click();
  await page.getByRole('button', credit).waitFor();
  const mixed = await search([reader, other], []);
  assert.doesNotMatch(await mixed.locator('summary').innerText(), /ReaderFunded/);
  assert.equal(await page.getByRole('button', credit).count(), 2);
  await mixed.locator('summary').click();
  await mixed.locator('.web-credits').getByRole('button', credit).waitFor();
  assert.match(await mixed.locator('.rag-source').first().innerText(), /ReaderFunded/);
  assert.doesNotMatch(await mixed.locator('.rag-source').last().innerText(), /ReaderFunded/);
  const unavailable = await search([other], ['pocket exa', 'pocket readerfunded']);
  assert.doesNotMatch(await unavailable.locator('summary').innerText(), /ReaderFunded/);
  await unavailable.locator('summary').click();
  assert.match(await unavailable.locator('.knowledge-hint').last().innerText(), /Exa, ReaderFunded/);
  assert.doesNotMatch(await unavailable.locator('.rag-source').innerText(), /ReaderFunded/);
  for (const [engine, label] of [['duckduckgo', 'DuckDuckGo'], ['pocket parallel', 'Parallel']]) {
    const legacy = await search([{ ...reader, engine }], []);
    assert((await legacy.locator('summary').innerText()).includes(label));
    await legacy.locator('summary').click();
    assert.equal(await legacy.getByRole('button', { name: label }).count(), 0);
  }
  const empty = await search([], []);
  assert.equal(await empty.locator('button, a').count(), 0, 'An empty search never offers a browser retry');
  assert.equal(await page.evaluate(() => window.actions.filter(a => a.url).length), 1);
  const first = page.locator('.web-sources').first();
  if (!await first.locator('.rag-source button').isVisible()) await first.locator('summary').click();
  await first.locator('.rag-source button').click();
  await first.getByRole('button', credit).click();
  assert.deepEqual(await page.evaluate(() => window.actions.filter(a => a.url)), [
    { url: 'https://readerfunded.com/' }, { url: reader.url }, { url: 'https://readerfunded.com/' }
  ]);
  await page.evaluate(() => window.PocketEvents({ type: 'lock' }));
  assert(!(await webSwitch.isChecked()), 'Lock clears search consent');
  assert(await page.locator('#webBadge').isHidden());
  assert.deepEqual(errors, []);
  await page.close();
}

async function studio(browser, language, report) {
  const { page, errors } = await open(browser, language, 'studio');
  await page.locator('body.google-play #openSpeech').waitFor();
  assert(await page.locator('#importVideo').isVisible(), 'Play offers video import');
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
  const source = language === 'en' ? 'SearXNG source code (ZIP)' : 'Исходники SearXNG (ZIP)';
  await page.getByRole('button', { name: source, exact: true }).click();
  assert.deepEqual(await page.evaluate(() => window.actions.at(-1)), { action: 'searchSources', args: {} });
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

async function video(browser, language, shared, personal = false) {
  const { page, errors } = await open(browser, language, 'studio', personal);
  await page.locator('body.google-play #importVideo').waitFor();
  const url = shared ? 'https://youtu.be/aBc-3_dE456?t=123' : 'https://media.example/lecture?part=2';
  if (shared) {
    await page.evaluate((url) => window.StudioEvents({ type: 'videoLink', data: { url } }), url);
  } else {
    await page.locator('#importVideo').click();
  }
  const input = page.locator('input#videoUrl');
  const rights = page.locator('input#videoRights');
  const download = page.locator('button#downloadVideo');
  const file = page.locator('button#linkVideoFile');
  await page.locator('#videoAutoSummary:not(:disabled)').waitFor({ state: 'attached' });
  assert.equal(await input.inputValue(), shared ? url : '');
  const instructions = await page.locator('.video-form').innerText();
  const heading = language === 'en' ? 'Transcribe video from a link' : 'Расшифровать видео по ссылке';
  assert.equal(await page.locator('#importVideo').textContent(), heading);
  assert.equal(await page.locator('#sheetTitle').textContent(), heading);
  assert.equal(await input.getAttribute('placeholder'), 'https://…');
  assert.doesNotMatch(instructions, /youtube|youtu\.be|ютуб/i);
  const attrs = await page.locator('.video-form [aria-label], .video-form [title]').evaluateAll(
    nodes => nodes.map(node => [node.getAttribute('aria-label'), node.title].join(' ')).join(' ')
  );
  assert.doesNotMatch(attrs, /youtube|youtu\.be|ютуб/i);
  if (personal) assert.match(instructions, language === 'en' ? /download the audio and transcribe/ : /скачает звук и расшифрует/);
  assert(await rights.isVisible());
  assert(!(await rights.isChecked()), 'Importing a link must not assume authorization');
  const saveMp4 = page.locator('#videoSaveMp4');
  if (personal) {
    assert(await saveMp4.isVisible());
    assert(await page.locator('#videoChangeSource').isVisible());
    assert(!(await page.locator('#youtubeGuide').isVisible()));
    assert(!(await saveMp4.isChecked()), 'Public MP4 export must be opt-in');
    await saveMp4.check();
    await input.fill('https://media.example/lecture');
    assert(!(await saveMp4.isVisible()) && !(await saveMp4.isChecked()));
    await input.fill(url);
    await saveMp4.check();
  } else assert.equal(await saveMp4.count(), 0);
  const disclosure = await page.locator('label:has(#videoRights)').innerText();
  if (shared && !personal) {
    assert.match(disclosure, language === 'en' ? /chosen file/i : /выбранный файл/i);
    assert.doesNotMatch(disclosure, /CDN|IP/);
  } else {
    assert.match(disclosure, language === 'en' ? /creator and the service/i : /автора и сервиса/i);
    assert.match(disclosure, /CDN.*IP/);
  }
  if (!shared) {
    await input.fill('https://media.example/lecture?part=1');
    await rights.check();
    await input.fill(url);
    assert(!(await rights.isChecked()), 'Changing the URL resets the permission');
  }
  assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), 'Video form fits screen');
  const videoActions = () => page.evaluate(() =>
    window.actions.filter((a) => ['videoRoute', 'importVideo', 'linkVideoFile'].includes(a.action))
  );
  const device = shared && !personal;
  assert.equal(await download.isVisible(), !device);
  if (!device) assert.equal(await download.innerText(), language === 'en' ? 'Download and transcribe' : 'Загрузить и расшифровать');
  assert.equal(await file.isVisible(), !personal);
  assert(await file.isDisabled() && await download.isDisabled(), 'Both import methods require explicit permission');
  assert.deepEqual(await videoActions(), [], 'Sharing a link alone triggers no action');
  if (device) {
    await page.locator('#openYoutubeStudio').click();
    assert.deepEqual(await page.evaluate(() => window.actions.filter(a => a.action === 'openYoutubeStudio')),
      [{ action: 'openYoutubeStudio', args: {} }]);
    assert.deepEqual(await videoActions(), [], 'The external editor must never start a media request');
    await page.evaluate(() => {
      window.StudioEvents({ type: 'visibility', data: { visible: false } });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    assert.equal(await input.inputValue(), url);
    await rights.check();
    await file.click();
    assert(await page.locator('#sheetOverlay').isVisible(), 'Cancelling the file picker retains the link');
    await page.evaluate(() => window.StudioEvents({ type: 'open', data: { id: 'meeting', imported: true } }));
  } else {
    await rights.check();
    await download.click();
  }
  await page.locator('#sheetOverlay').waitFor({ state: 'hidden' });
  const calls = await videoActions();
  assert.equal(calls.length, device ? 1 : 2);
  const { action, args } = calls[calls.length - 1];
  if (!device) assert.deepEqual(calls[0], { action: 'videoRoute', args: { url } });
  assert.equal(action, device ? 'linkVideoFile' : 'importVideo');
  assert.equal(args.url, url);
  assert.equal(args.authorized, true);
  assert.equal(args.saveMp4, personal ? true : undefined);
  if (!device) {
    await page.locator('#videoSource').waitFor();
    const status = await page.locator('#videoPlatform').innerText();
    assert.doesNotMatch(status, /youtube|youtu\.be|ютуб/i);
    if (personal) assert.match(status, /MP4.*Pocket Llama/);
  }
  assert.equal(args.summarize, true);
  assert.equal(args.diarize, false);
  assert.deepEqual(errors, []);
  await page.close();
}

async function directVideo(browser, language, shared) {
  const { page, errors } = await open(browser, language, 'studio', true);
  const url = shared ? 'https://youtu.be/aBc-3_dE456?si=shared' : 'https://www.youtube.com/watch?v=aBc-3_dE456&t=12';
  if (shared) await page.evaluate(url => window.StudioEvents({type:'videoLink',data:{url}}), url);
  else {
    await page.locator('#importVideo').click();
    await page.locator('#videoUrl').fill(url);
  }
  await page.locator('#videoAutoSummary:not(:disabled)').waitFor({state:'attached'});
  const submit = page.locator('#downloadVideo');
  const permission = page.locator('#videoRights');
  const change = page.locator('#videoChangeSource');
  assert(await submit.isVisible() && await submit.isDisabled());
  assert(!(await page.locator('#videoMediaUrl').isVisible()));
  assert(!(await page.locator('#linkVideoFile').isVisible()));
  assert(!(await page.locator('#videoSaveMp4').isChecked()));
  if (!shared) {
    await permission.check();
    await page.locator('#videoSaveMp4').check();
    await change.click();
    assert(!(await submit.isVisible()) && !(await permission.isChecked()));
    assert(await page.locator('#linkVideoFile').isVisible());
    await page.locator('#videoPublisher').click();
    await page.locator('#videoMediaUrl').fill('https://media.example/abc');
    await permission.check();
    await change.click();
    assert(!(await permission.isChecked()) && !(await page.locator('#videoSaveMp4').isChecked()));
  }
  const actions = () => page.evaluate(() =>
    window.actions.filter(a => ['videoRoute','linkVideoFile','importVideo'].includes(a.action))
  );
  assert.deepEqual(await actions(), []);
  await permission.check();
  await submit.click();
  await page.locator('#sheetOverlay').waitFor({state:'hidden'});
  assert.deepEqual(await actions(), [
    {action:'videoRoute',args:{url}},
    {action:'importVideo',args:{url,summarize:true,highlights:false,diarize:false,authorized:true}}
  ]);
  assert.deepEqual(errors, []);
  await page.close();
}

async function publisherVideo(browser, language, direct) {
  const { page, errors } = await open(browser, language, 'studio', direct);
  await page.locator('#importVideo').click();
  await page.locator('#videoAutoSummary:not(:disabled)').waitFor({ state: 'attached' });
  const input = page.locator('#videoUrl');
  const rights = page.locator('#videoRights');
  const source = page.locator('#videoMediaUrl');
  const submit = page.locator('#downloadVideo');
  const youtubeReference = 'https://www.youtube.com/shorts/aBc-3_dE456?si=test';
  const url = 'https://media.example/lesson.mp4';
  await input.fill('https://youtube.com.example/lesson');
  assert(!(await page.locator('#youtubeGuide').isVisible()));
  await input.fill(youtubeReference);
  if (direct) await page.locator('#videoChangeSource').click();
  await rights.check();
  await page.locator('#videoPublisher').click();
  assert(!(await rights.isChecked()));
  assert(!(await page.locator('#linkVideoFile').isVisible()));
  assert(!(await page.locator('#openYoutubeStudio').isVisible()));
  assert.match(await page.locator('label:has(#videoRights)').innerText(), /CDN.*IP/);
  await rights.check();
  assert(await submit.isDisabled());
  await source.fill(youtubeReference);
  assert(!(await rights.isChecked()));
  await rights.check();
  await submit.click();
  await page.locator('.video-inline-error').waitFor();
  assert.doesNotMatch(await page.locator('.video-form').innerText(), /youtube|youtu\.be|ютуб/i);
  assert.equal(await page.evaluate(() => window.actions.filter(a => a.action === 'importVideo').length), 0);
  await input.fill(url);
  assert(!(await page.locator('#youtubeGuide').isVisible()));
  assert.equal(await source.inputValue(), '');
  assert(await page.locator('#linkVideoFile').isVisible());
  await input.fill(youtubeReference);
  if (direct) await page.locator('#videoChangeSource').click();
  await page.locator('#videoPublisher').click();
  await source.fill(url);
  await page.locator('.video-settings summary').click();
  await page.locator('#videoDiarize').check();
  await rights.check();
  assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth && document.getElementById('sheet').scrollWidth <= document.getElementById('sheet').clientWidth));
  await submit.click();
  await page.locator('#sheetOverlay').waitFor({ state: 'hidden' });
  assert.deepEqual(await page.evaluate(() => window.actions.filter(a => a.action === 'importVideo')), [
    { action: 'importVideo', args: { youtubeReference, url, summarize: true, highlights: false, authorized: true, diarize: true } }
  ]);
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
      await video(browser, language, false);
      await video(browser, language, true);
      await publisherVideo(browser, language, false);
      await publisherVideo(browser, language, true);
      await video(browser, language, true, true);
      await directVideo(browser, language, false);
      await directVideo(browser, language, true);
      console.log('PASS: Play 4.1.3 ' + language + ' search consent, sources, video routes, settings, privacy and reports');
    }
  } finally {
    await browser.close();
  }
})().catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
