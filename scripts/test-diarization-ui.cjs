'use strict';
const assert = require('node:assert/strict');
const { run } = require('./ui-test.cjs');

function studio({ meeting, english, translations, multilingual, community = false }) {
  const item = {
    id: 'test',
    title: 'Meeting',
    created: 1000,
    samples: 320000,
    state: 'ready',
    diarize: 1,
    expected: 0,
    turnCount: 0,
    asr_done: 0,
    speakers_done: 0,
    diarization_engine: 'nemotron-q8-v1',
    ...meeting
  };
  const emit = (type, data) => window.StudioEvents({ type, data });
  window.requests = [];
  window.jobs = [];
  const catalogue = {
    asr: [
      { id: 'tinyasr-en-ru-uk', languages: ['en', 'ru', 'uk'], installed: true },
      { id: 'tinyasr-tr-az', languages: ['tr', 'az'], installed: false }
    ].map(p => ({ bytes: 31800000, hasSpace: true, compatible: true, license: 'GPL-3.0-or-later', ...p })),
    downloads: []
  };
  window.complete = () => {
    catalogue.asr[1].installed = true;
    catalogue.downloads = [];
  };
  window.Studio = {
    appearance: () => 'light',
    language: () => (english ? 'en' : 'ru'),
    translations: () => translations,
    ready() {
      queueMicrotask(() => {
        emit('boot', { isPlay: !!multilingual && !community, personalVideo: !!multilingual && !community,
          tinyAsr: !!multilingual });
        if (meeting) emit('open', { id: item.id });
      });
    },
    call(request, action, raw) {
      const args = JSON.parse(raw);
      let value = { ok: true };
      if (action === 'snapshot') value = { busy: false, recording: false, meeting: args.id ? item : null,
        library: { items: [], more: false, query: '' } };
      if (action === 'config') value = { config: { modelName: '' }, catalogue };
      if (action === 'catalogue') value = catalogue;
      if (action === 'downloadModel') {
        catalogue.downloads = [{ id: args.id, active: true, state: 'downloading', done: 1024, total: 31800000 }];
      }
      if (action === 'saveAsrPreference') catalogue.asrPreference = args;
      if (action === 'videoRoute') value = { download: true };
      if (action === 'importVideo') value = { id: item.id };
      if (['importVideo', 'importAudio', 'linkVideoFile', 'saveAsrPreference'].includes(action))
        window.jobs.push({ action, args });
      if (action === 'detail') value = item;
      if (action === 'turns') value = { turns: [], total: 0 };
      if (action === 'process') window.requests.push(args);
      queueMicrotask(() => emit('reply', { request, value }));
    }
  };
}

run(async (open) => {
  async function sheet(meeting = {}, english = false, multilingual = false, community = false) {
    const page = await open('studio', studio, { meeting, english, multilingual, community });
    await page.waitForFunction(() => document.querySelector('#meetingTitle').textContent === 'Meeting');
    await page.click('#meetingMenu');
    await page
      .locator('#sheetContent button')
      .filter({ hasText: english ? 'Transcription settings' : 'Параметры распознавания' })
      .click();
    const engine = page.locator('#speakerEngine');
    const count = page.locator('#speakerCount');
    const submit = async (restart = false) => {
      const confirm = page.locator('#sheetContent button.primary');
      await confirm.click();
      if (restart) {
        assert.equal(await page.evaluate(() => requests.length), 0, 'No restart before confirmation');
        await confirm.click();
      }
      await page.waitForFunction(() => requests.length === 1);
      const result = await page.evaluate(() => requests[0]);
      await page.close();
      return result;
    };
    return { page, engine, count, submit };
  }

  const fresh = await sheet();
  assert.equal(await fresh.engine.inputValue(), 'nemotron-q8-v1');
  assert.equal(await fresh.count.isHidden(), true);
  assert.deepEqual(await fresh.submit(), {
    id: 'test',
    diarize: true,
    expected: 0,
    diarization_engine: 'nemotron-q8-v1',
    restart: false
  });

  const cam = await sheet();
  await cam.engine.selectOption('cam++');
  assert.equal(await cam.count.isVisible(), true);
  await cam.count.selectOption('2');
  const sent = await cam.submit();
  assert.equal(sent.diarization_engine, 'cam++');
  assert.equal(sent.expected, 2);

  const back = await sheet({ diarization_engine: 'cam++', expected: 2 });
  await back.engine.selectOption('nemotron-q8-v1');
  assert.equal((await back.submit()).expected, 0);

  const partial = await sheet({ diarization_engine: 'cam++', turnCount: 2, speakers_done: 1, expected: 2 });
  assert.equal(await partial.engine.isDisabled(), true);
  assert.equal(await partial.count.isDisabled(), true);
  assert.equal(await partial.page.locator('#sheetContent input[type=checkbox]').isDisabled(), true);
  const resumed = await partial.submit();
  assert.equal(resumed.expected, 2);
  assert.equal(resumed.diarize, true);
  assert.equal(resumed.diarization_engine, 'cam++');
  assert.equal(resumed.restart, false);

  // A saved part can consist entirely of silence and have no visible turns.
  const silent = await sheet({ hasParts: true, diarize: 0, expected: 4 });
  assert.equal(await silent.page.locator('#sheetContent input[type=checkbox]').isDisabled(), true);
  assert.deepEqual(await silent.submit(), {
    id: 'test',
    diarize: false,
    expected: 4,
    diarization_engine: 'nemotron-q8-v1',
    restart: false
  });
  const changed = await sheet({ hasParts: true, expected: 2, diarization_engine: 'cam++' });
  await changed.page
    .locator('#sheetContent button.text-button')
    .filter({ hasText: 'Распознать заново' })
    .click();
  assert.equal(await changed.count.isEnabled(), true);
  await changed.count.selectOption('3');
  const rerun = await changed.submit(true);
  assert.equal(rerun.restart, true);
  assert.equal(rerun.expected, 3);

  for (const prior of [{ asr_done: 1 }, { asr_engine: 'legacy' }]) {
    const old = await sheet({ diarization_engine: 'cam++', turnCount: 2, speakers_done: 1, ...prior });
    assert.equal(await old.engine.isEnabled(), true);
    assert.equal((await old.submit(true)).restart, true);
  }

  const translated = await sheet({}, true);
  const text = await translated.page.locator('#sheetContent').textContent();
  assert.match(text, /up to 8 voices/);
  assert.doesNotMatch(text, /[А-Яа-яЁё]/);
  await translated.page.close();
  for (const { english, community } of [
    { english: false, community: false }, { english: true, community: false },
    { english: false, community: true }, { english: true, community: true }
  ]) {
    const restart = await sheet({ asr_engine: 'tinyasr', asr_language: 'en', asr_done: 1 }, english, true, community);
    await restart.page.locator('#asrLanguage').waitFor();
    assert.equal(await restart.page.locator('#asrLanguage').inputValue(), 'en');
    await restart.page.locator('#asrLanguage').selectOption('uk');
    const repeated = await restart.submit(true);
    assert.equal(repeated.asr_engine, 'tinyasr');
    assert.equal(repeated.asr_language, 'uk');
    const checkpoint = await sheet({ asr_engine: 'tinyasr', asr_language: 'ru', hasParts: true }, english, true, community);
    await checkpoint.page.locator('#asrLanguage').waitFor();
    assert(await checkpoint.page.locator('#asrLanguage').isDisabled());
    assert.equal((await checkpoint.submit()).asr_engine, undefined);
    const page = await open('studio', studio, { multilingual: true, english, community },
      { viewport: { width: 320, height: 680 } });
    const pick = page.locator('#asrLanguage');
    await page.click('#importAudio');
    await pick.waitFor();
    assert.equal(await pick.inputValue(), '');
    await pick.selectOption('ru');
    await page.click('#chooseAudio');
    await page.waitForFunction(() => jobs.some(j => j.action === 'importAudio'));
    assert.deepEqual(await page.evaluate(() => jobs.find(j => j.action === 'importAudio').args),
      { asr_engine: 'tinyasr', asr_language: 'ru' });
    await page.click('#importVideo');
    await pick.waitFor();
    assert.equal(await pick.inputValue(), 'ru', 'Remember the previous choice for new imports');
    const url = 'https://youtu.be/aBc-3_dE456';
    await page.fill('#videoUrl', url);
    if (community) assert.equal(await page.locator('#videoRights').count(), 0);
    else await page.check('#videoRights');
    await pick.selectOption('tr');
    assert(await page.locator('#downloadVideo').isDisabled());
    assert.match(await page.locator('#asrHint').innerText(), /Hugging Face/);
    if (english) assert.doesNotMatch(await page.locator('.asr-choice').innerText(), /[а-яё]/i);
    await page.click('#asrDownload');
    await page.locator('.asr-choice progress').waitFor();
    await page.evaluate(() => complete());
    await page.locator('#downloadVideo:not(:disabled)').waitFor();
    assert.equal(await page.inputValue('#videoUrl'), url);
    assert.equal(await pick.inputValue(), 'tr');
    if (!community) {
      assert(await page.locator('#videoRights').isChecked());
      await page.click('#videoChangeSource');
      await page.check('#videoRights');
      await page.click('#linkVideoFile');
      await page.waitForFunction(() => jobs.some(j => j.action === 'linkVideoFile'));
      assert.equal(await page.evaluate(() => jobs.find(j => j.action === 'linkVideoFile').args.asr_language), 'tr');
      await page.click('#videoChangeSource');
      await page.check('#videoRights');
    }
    await page.click('#downloadVideo');
    await page.waitForFunction(() => jobs.some(j => j.action === 'importVideo'));
    const sent = await page.evaluate(() => jobs.find(j => j.action === 'importVideo').args);
    assert.equal(sent.asr_engine, 'tinyasr');
    assert.equal(sent.asr_language, 'tr');
    assert.equal(sent.authorized, community ? undefined : true);
    assert.equal(sent.url, url);
    await page.close();
  }
  console.log('PASS: TinyASR Play and Community RU/EN import, video, inline pack install, checkpoint and restart');
  console.log('PASS: real RU/EN speaker settings, checkpoint resume and explicit restart');
}).catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
