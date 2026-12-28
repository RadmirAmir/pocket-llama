'use strict';
// Real Studio screens and RPC calls, synthetic Android replies and no external I/O.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright');
const { checkAccessibility } = require('./ui-accessibility.cjs');

const repo = path.resolve(__dirname, '..');
const assets = path.join(repo, 'app/src/main/assets');
const out = path.join(repo, 'build/model-hub');
const read = file => JSON.parse(fs.readFileSync(path.join(repo, file), 'utf8'));
const models = read('distribution/play/catalog.json').models;
const embedding = read('rag-model.lock.json');
const translations = fs.readFileSync(path.join(assets, 'i18n-en.json'), 'utf8');
const origin = 'https://studio.test';
fs.mkdirSync(out, { recursive: true });

function bridge({ models, embedding, translations, language, isPlay }) {
  const pack = total => ({ total, ready: false, active: false, partial: 0, done: 0, error: '', stage: '' });
  const ocr = { selected: 'paddle', busy: false, active: '', openocrv2: pack(38839548), ovisocr3: pack(734286198) };
  const e = { downloadName: embedding.name, downloadBytes: embedding.bytes, working: false, modelReady: false };
  const catalogue = {
    asr: [
      { id: 'tinyasr-en-ru-uk', languages: ['en', 'ru', 'uk'], installed: true },
      { id: 'tinyasr-tr-az', languages: ['tr', 'az'] },
      { id: 'tinyasr-gu-bn-pa-si-or-as', languages: ['gu', 'pa', 'si', 'or', 'as'], hasSpace: false },
      { id: 'tinyasr-zh', languages: ['zh', 'zh-Hant'] }
    ].map(pack => ({ installed: false, compatible: true, hasSpace: true, bytes: 31313496, diskBytes: 42000000,
      partial: 0, license: 'GPL-3.0-or-later', ...pack })),
    asrPreference: { asr_engine: 'gigaam-v4-ctc', asr_language: '' },
    models: models.map(m => ({ ...m, compatible: true, hasSpace: true, installed: false,
      selected: false, recommended: m.tier === 'balanced', partial: 0, warning: '' })),
    revision: 2026122601, freeBytes: 12 * 1073741824, downloads: [], refreshAvailable: false
  };
  const config = {
    modelName: '', projectorName: '', backend: 'cpu', contextPerSlot: 2048, slots: 1, threads: 4,
    gpuLayers: 99, budgetMiB: 0, systemReserveMiB: 1536, unknownKvMiB: 1024, port: 8080,
    cacheK: 'f16', cacheV: 'f16', mmap: true, lan: false, stayAwake: true, strictMemory: false,
    vulkanCompatibility: true, cpuAcceleration: true
  };
  const state = {
    isPlay, version: '4.1.3', config, catalogue, embedding: e, ocr, active: false, busy: false,
    ready: false, importing: false, appearance: 'light', projectors: [], models: [], backends: ['cpu', 'vulkan'],
    availableBytes: 8 * 1073741824, totalBytes: 12 * 1073741824, status: 'Модель остановлена'
  };
  const q = window.qa = { state, calls: [], changed: () => StudioEvents({ type: 'configChanged', data: {} }) };
  window.Studio = {
    language: () => language,
    translations: () => translations,
    appearance: () => 'light',
    ready() {
      setTimeout(() => StudioEvents({ type: 'boot', data: { isPlay, tinyAsr: true, screen: 'library' } }), 0);
    },
    call(request, action, payload) {
      const a = JSON.parse(payload);
      q.calls.push({ action, args: a });
      let value = { ok: true };
      switch (action) {
        case 'snapshot':
          value = { busy: false, recording: false, modelAvailable: false, library: { items: [], more: false, query: '' } };
          break;
        case 'config':
          value = a.modelHub ? state : { ...state, ocr: null, embedding: null };
          break;
        case 'ocrInstall': {
          if (a.confirmed !== true) throw Error('unconfirmed OCR transfer');
          const m = ocr[a.id];
          Object.assign(m, { active: true, done: Math.floor(m.total / 3), stage: 'Загружаем' });
          ocr.active = a.id;
          break;
        }
        case 'ocrCancel':
          Object.assign(ocr[a.id], { active: false, partial: ocr[a.id].done });
          ocr.active = ['openocrv2', 'ovisocr3'].find(id => ocr[id].active) || '';
          break;
        case 'ocrSelect':
          ocr.selected = a.id;
          break;
        case 'ocrRemove':
          ocr[a.id] = pack(ocr[a.id].total);
          if (ocr.selected === a.id) ocr.selected = 'paddle';
          break;
        case 'deleteAsrModel':
          Object.assign(catalogue.asr.find(x => x.id === a.id), { installed: false, partial: 0 });
          value = state;
          break;
        case 'saveAsrPreference':
          catalogue.asrPreference = a;
          break;
        case 'downloadModel': {
          const m = catalogue.models.concat(catalogue.asr).find(x => x.id === a.id);
          catalogue.downloads = catalogue.downloads.filter(x => x.id !== a.id);
          const waiting = catalogue.downloads.filter(x => x.active && x.state !== 'queued').length >= 2;
          m.partial = waiting ? 0 : Math.floor(m.bytes / 4);
          catalogue.downloads.push({ id: a.id, active: true, state: waiting ? 'queued' : 'downloading',
            done: m.partial, total: m.bytes, stage: waiting ? 'В очереди' : 'Загружаем' });
          break;
        }
        case 'pauseModelDownload':
          for (const job of catalogue.downloads) {
            if (!a.id || a.id === job.id)
              Object.assign(job, { active: false, state: 'paused', stage: 'Можно продолжить загрузку' });
            else if (job.state === 'queued')
              Object.assign(job, { state: 'downloading', stage: 'Загружаем' });
          }
          break;
        case 'embeddingDownload':
          e.working = true;
          e.progress = { total: e.downloadBytes, done: 12345678, detail: 'Загружаем' };
          break;
        case 'embeddingCancel':
          e.working = false;
          e.partial = e.progress.done;
          e.progress = null;
          break;
        case 'embeddingImport':
          Object.assign(e, { custom: true, modelName: 'local-embedding.gguf', modelReady: true, modelBytes: 289100000 });
          setTimeout(q.changed, 30);
          break;
        case 'embeddingRemove':
          Object.assign(e, { modelReady: false, custom: false, partial: 0, modelName: '' });
          break;
        case 'importModel':
          (a.projector ? state.projectors : state.models).push({
            name: a.projector ? 'vision-mmproj.gguf' : 'my-chat-model.gguf', bytes: 123456789
          });
          setTimeout(q.changed, 30);
          break;
        case 'saveConfig':
          Object.assign(config, a);
          value = state;
          break;
      }
      setTimeout(() => StudioEvents({ type: 'reply', data: { request, value } }), 0);
    }
  };
}

async function exercise(browser, language, width, isPlay = true) {
  const page = await browser.newPage({
    viewport: { width, height: width === 320 ? 680 : 844 }, isMobile: true, hasTouch: true,
    deviceScaleFactor: 1, serviceWorkers: 'block'
  });
  page.setDefaultTimeout(6500);
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  await page.route('**/*', async route => {
    const url = new URL(route.request().url());
    const target = path.resolve(assets, decodeURIComponent(url.pathname.slice(1)));
    if (url.origin !== origin || !target.startsWith(assets + path.sep)) {
      errors.push('Unexpected request ' + url.origin);
      return route.abort();
    }
    return fs.existsSync(target) ? route.fulfill({ path: target }) : route.fulfill({ status: 404 });
  });
  await page.addInitScript(bridge, { models, embedding, translations, language, isPlay });
  const dictionary = JSON.parse(translations);
  const t = text => language === 'en' ? dictionary[text] || text : text;
  const tool = id => page.locator('[data-tool="' + id + '"]');
  const button = (row, name) => row.getByRole('button', { name: t(name), exact: true });
  const click = (id, name) => button(tool(id), name).click();
  const called = async (action, args) => {
    await page.waitForFunction(([op, expected]) => qa.calls.some(c => c.action === op &&
      Object.entries(expected).every(([k, v]) => c.args[k] === v)), [action, args]);
  };
  async function open(name) {
    const tile = page.locator('#models-' + name);
    await tile.click();
    assert.equal(await tile.getAttribute('aria-expanded'), 'true');
    assert.equal(await page.locator('#modelHub [aria-expanded=true]').count(), 1);
  }
  async function capture(name, row) {
    await page.locator('#toast').waitFor({ state: 'hidden' });
    if (row) await row.evaluate(el => el.scrollIntoView({ block: 'start', behavior: 'instant' }));
    await page.evaluate(() => document.fonts.ready);
    await page.screenshot({ path: path.join(out, [name, language, width].join('-') + '.png'), animations: 'disabled' });
    const clipped = await page.locator('#modelHub, #modelHub button, #modelHub article, #modelsPanel').evaluateAll(
      els => els.filter(el => el.clientWidth && el.scrollWidth > el.clientWidth + 1)
        .map(el => el.id || el.textContent.slice(0, 60)));
    assert.deepEqual(clipped, [], 'Overflow on ' + name + ' at ' + width + 'px');
    if (language === 'en') assert.doesNotMatch(await page.locator('#modelHub').innerText(), /[а-яЁё]/i);
  }
  async function confirm(expected) {
    const sheet = page.locator('#sheetContent');
    await sheet.waitFor();
    if (expected) assert.match(await sheet.innerText(), expected);
    await sheet.locator('button.primary,button.danger').click();
    await page.locator('#sheetOverlay').waitFor({ state: 'hidden' });
  }
  try {
    await page.goto(origin + '/studio.html');
    await called('snapshot', {});
    await page.locator('#navSettings').click();
    await page.locator('#models-llm').waitFor();
    assert.equal(await page.locator('#modelHub .models-tile').count(), 5);
    assert.equal(await button(page, 'Параметры и локальный API').count(), isPlay ? 0 : 1);
    await capture('settings');
    await checkAccessibility(page, 'hub-' + language);
    await open('asr');
    const tr = 'tinyasr-tr-az';
    assert.equal(await page.locator('#asrDefault').inputValue(), '');
    assert.equal(await page.locator('#asrDefault option[value="tr"]').count(), 0);
    assert.match(await tool(tr).innerText(), language === 'en' ? /Turkish.*Azerbaijani/ : /Турецкий.*Азербайджанский/);
    assert.match(await tool(tr).innerText(), /GPL-3\.0-or-later/);
    assert.match(await tool(tr).innerText(), /40 (MB|МБ)/);
    assert(await button(tool('tinyasr-gu-bn-pa-si-or-as'), 'Скачать').isDisabled());
    await capture('asr', page.locator('#modelsPanel'));
    await checkAccessibility(page, 'languages-' + language);
    await button(page.locator('#modelTools'), 'Лицензия и исходный код (ZIP)').click();
    await called('tinyAsrSource', {});
    await tool(tr).getByRole('button', { name: /Hugging Face/ }).click();
    await called('catalogueSource', { id: tr });
    await click(tr, 'Скачать');
    await confirm(/Hugging Face/);
    await called('downloadModel', { id: tr });
    await page.locator('#meter-' + tr + ' progress').waitFor();
    assert.equal(await page.locator('#catalogueProgress .job-track').count(), 0);
    await click(tr, 'Приостановить');
    await called('pauseModelDownload', { id: tr });
    await button(tool(tr), 'Продолжить загрузку').waitFor();
    await click(tr, 'Продолжить загрузку');
    await confirm(/Hugging Face/);
    await page.locator('#meter-' + tr + ' progress').waitFor();
    await page.evaluate(id => {
      const c = qa.state.catalogue;
      c.downloads = [];
      Object.assign(c.asr.find(m => m.id === id), { installed: true, partial: 0 });
      qa.changed();
    }, tr);
    await page.locator('#asrDefault').selectOption('tr');
    await called('saveAsrPreference', { asr_engine: 'tinyasr', asr_language: 'tr' });
    await page.locator('#asrDefault').selectOption('');
    await called('saveAsrPreference', { asr_engine: 'gigaam-v4-ctc', asr_language: '' });
    await click(tr, 'Удалить');
    await confirm();
    await called('deleteAsrModel', { id: tr });
    await button(tool(tr), 'Скачать').waitFor();
    await open('ocr');
    await capture('ocr', page.locator('#modelsPanel'));
    assert.equal(await page.locator('#modelTools article').count(), 4);
    assert(await button(tool('paddle'), 'Выбрана').isDisabled());
    await tool('openocrv2').getByRole('button', { name: /Hugging Face/ }).click();
    await called('ocrSource', { id: 'openocrv2' });
    await click('paddle-en', 'Использовать');
    await called('ocrSelect', { id: 'paddle-en' });
    await button(tool('paddle-en'), 'Выбрана').waitFor();
    await click('openocrv2', 'Скачать');
    await page.locator('#sheetContent .cancel-button').click();
    assert(!await page.evaluate(() => qa.calls.some(c => c.action === 'ocrInstall')));
    for (const id of ['openocrv2', 'ovisocr3']) {
      await click(id, 'Скачать');
      await confirm(/Hugging Face/);
      await called('ocrInstall', { id, confirmed: true });
      await page.locator('#meter-' + id + ' progress').waitFor();
    }
    assert.equal(await page.locator('#modelTools progress').count(), 2);
    await capture('ocr-transfers', tool('openocrv2'));
    await open('embedding');
    await click('embedding', 'Скачать');
    await confirm(/Hugging Face/);
    await called('embeddingDownload', {});
    await page.locator('#meter-embedding progress').waitFor();
    await open('ocr');
    assert.equal(await page.locator('#modelTools progress').count(), 2);
    await click('ovisocr3', 'Приостановить');
    await called('ocrCancel', { id: 'ovisocr3' });
    await button(tool('ovisocr3'), 'Продолжить загрузку').waitFor();
    assert(await page.locator('#meter-openocrv2').isVisible());
    await click('ovisocr3', 'Продолжить загрузку');
    await confirm(/Hugging Face/);
    await page.locator('#meter-ovisocr3').waitFor();
    await page.evaluate(() => {
      const o = qa.state.ocr;
      for (const id of ['openocrv2', 'ovisocr3']) Object.assign(o[id], { ready: true, active: false, partial: 0 });
      o.active = '';
      qa.changed();
    });
    for (const id of ['openocrv2', 'ovisocr3']) {
      await click(id, 'Использовать');
      await called('ocrSelect', { id });
      await button(tool(id), 'Выбрана').waitFor();
      await click(id, 'Удалить');
      await confirm();
      await called('ocrRemove', { id });
      await button(tool(id), 'Скачать').waitFor();
      assert(await button(tool('paddle'), 'Выбрана').isDisabled());
    }
    await open('llm');
    await capture('llm', page.locator('#modelsPanel'));
    const llm = m => page.locator('[data-model-id="' + m.id + '"]');
    for (const m of models.slice(0, 3)) {
      await button(llm(m), 'Скачать').click();
      await confirm(/Wi-Fi/);
      await called('downloadModel', { id: m.id });
      await button(llm(m), 'Приостановить').waitFor();
    }
    assert.equal(await page.locator('#catalogueProgress .job-track').count(), 2);
    assert((await page.locator('#catalogueProgress').innerText()).includes(t('В очереди')));
    assert(await page.evaluate(() => qa.state.embedding.working), 'Embedding transfer survives LLM queue');
    await capture('queue', page.locator('#catalogueProgress'));
    await button(llm(models[0]), 'Приостановить').click();
    await called('pauseModelDownload', { id: models[0].id });
    await button(llm(models[0]), 'Продолжить загрузку').waitFor();
    assert.equal(await page.locator('#catalogueProgress .job-track').count(), 2);
    await button(page.locator('#catalogueContent'), 'Приостановить всё').click();
    await called('pauseModelDownload', { id: '' });
    await page.locator('#catalogueProgress .job-track').first().waitFor({ state: 'detached' });
    await open('embedding');
    await page.locator('#meter-embedding progress').waitFor();
    await click('embedding', 'Отмена');
    await called('embeddingCancel', {});
    await button(tool('embedding'), 'Продолжить загрузку').waitFor();
    await capture('embedding', page.locator('#modelsPanel'));
    await click('import-embedding', 'Импорт эмбеддингов');
    await called('embeddingImport', {});
    await click('local-embedding', 'Удалить');
    await confirm();
    await called('embeddingRemove', {});
    await button(tool('embedding'), 'Скачать').waitFor();
    await open('files');
    await capture('files', page.locator('#modelsPanel'));
    await click('import-llm', 'Импортировать свой GGUF');
    await called('importModel', {});
    await tool('my-chat-model.gguf').waitFor();
    await click('import-mmproj', 'Импортировать mmproj');
    await called('importModel', { projector: true });
    await tool('vision-mmproj.gguf').waitFor();
    await click('my-chat-model.gguf', 'Использовать');
    await called('saveConfig', { modelName: 'my-chat-model.gguf' });
    await click('vision-mmproj.gguf', 'Использовать');
    await called('saveConfig', { projectorName: 'vision-mmproj.gguf' });
    await button(tool('vision-mmproj.gguf'), 'Выбрана').waitFor();
    await capture('imported', tool('my-chat-model.gguf'));
    await page.locator('#navLibrary').click();
    await page.locator('#navSettings').click();
    await page.locator('#models-files').waitFor();
    await page.reload();
    await page.locator('#navSettings').click();
    await page.locator('#modelKits summary').click();
    await capture('kits', page.locator('#modelKits'));
    await tool('kit-openocrv2').locator('button').click();
    await confirm(/Hugging Face/);
    await called('ocrInstall', { id: 'openocrv2', confirmed: true });
    await called('downloadModel', { id: 'qwen35-08b-q5_k_m' });
    assert.equal(await page.evaluate(() => qa.calls.filter(c => c.action === 'embeddingDownload').length), 0);
    assert.deepEqual(errors, [], 'No unhandled exceptions or external requests');
    console.log('PASS model hub ' + (isPlay ? 'Play ' : 'Community ') + language + ' ' + width + 'px, ASR, OCR, embedding, LLM queue, GGUF and mmproj');
  } catch (error) {
    await page.screenshot({ path: path.join(out, 'failure-' + language + '.png') });
    console.error(errors, await page.evaluate(() => window.qa?.calls.slice(-5)));
    throw error;
  } finally {
    await page.close();
  }
}

(async () => {
  const browser = await chromium.launch({
    headless: true,
    executablePath: process.env.CHAT_QA_BROWSER || undefined,
    args: ['--disable-background-networking', '--disable-component-update', '--disable-sync']
  });
  try {
    await exercise(browser, 'ru', 390);
    await exercise(browser, 'en', 320);
    await exercise(browser, 'ru', 360, false);
  } finally {
    await browser.close();
  }
})().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
