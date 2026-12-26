// The Android session is mocked here. The separate emulator job uses real Pokka.
const { checkAccessibility } = require('./ui-accessibility.cjs');
const { chromium } = require('playwright');
const fs = require('node:fs'),
  path = require('node:path'),
  http = require('node:http'),
  assert = require('node:assert/strict');
const root = path.resolve(__dirname, '../app/src/main/assets'),
  out = path.resolve(__dirname, '../build/ux');
const dictionary = fs.readFileSync(root + '/i18n-en.json', 'utf8');
fs.mkdirSync(out, { recursive: true });
const server = http.createServer((req, res) => {
  const file = path.resolve(root, decodeURIComponent(req.url.split('?')[0]).slice(1));
  if (!file.startsWith(root + path.sep) || !fs.existsSync(file)) {
    res.writeHead(404);
    return res.end();
  }
  res.setHeader(
    'Content-Type',
    file.endsWith('.js')
      ? 'text/javascript'
      : file.endsWith('.css')
        ? 'text/css'
        : file.endsWith('.ttf')
          ? 'font/ttf'
          : 'text/html'
  );
  fs.createReadStream(file).pipe(res);
});
(async () => {
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({
    headless: true,
    executablePath: process.env.CHAT_QA_BROWSER || undefined,
    args: ['--no-sandbox', '--disable-dev-shm-usage']
  });
  let checks = 0;
  const check = (ok, message) => {
    assert(ok, message);
    checks++;
  };
  try {
    for (const [language, theme, width, height, isPlay = false] of [
      ['ru', 'light', 393, 852],
      ['ru', 'dark', 320, 640],
      ['en', 'dark', 393, 852],
      ['ru', 'light', 360, 800],
      ['ru', 'dark', 375, 812, true]
    ]) {
      const page = await browser.newPage({ viewport: { width, height }, reducedMotion: 'reduce' });
      const errors = [];
      const tag = language + '-' + width;
      page.setDefaultTimeout(4500);
      page.on('pageerror', (e) => errors.push(e.message));
      await page.addInitScript(
        ({ language, theme, dictionary, reporting, isPlay }) => {
          const common = {
            created: new Date(2026, 9, 15, 12, 40).getTime(),
            samples: 16720000,
            state: 'done',
            asr_done: 1,
            turnCount: 1,
            summaryTag: 'v1',
            has_summary: true,
            summary:
              '## Главное\n- В пятницу откроется новая выставка. [#1]\n- Билеты поступят в продажу в среду. [#2]'
          };
          const items = [
            { ...common, id: 'meeting', title: 'Встреча с куратором' },
            {
              ...common,
              id: 'video',
              title: 'Новая выставка',
              video: true,
              video_platform: 'YouTube'
            },
            { ...common, id: 'draft', title: 'Черновик', has_summary: false, summary: '' }
          ];
          window.events = [];
          window.profiles = [];
          window.reports = [];
          window.Studio = {
            appearance: () => theme,
            language: () => language,
            translations: () => dictionary,
            speechPreferences: () => JSON.stringify({ language: 'auto', voice: 'f', speed: 1 }),
            ready() {
              window.StudioEvents({ type: 'boot', data: { reporting, isPlay } });
            },
            call(request, action, payload) {
              const args = JSON.parse(payload);
              let value = { ok: true };
              if (action === 'speech') window.events.push(args);
              if (action === 'report') window.reports.push(args);
              if (action === 'voiceProfile') {
                window.profiles.push(args);
                value = { ok: true, granted: true };
                if (args.command === 'permission' && window.holdMic) {
                  window.holdMic = false;
                  window.grantMic = () => window.StudioEvents({ type: 'reply', data: { request, value } });
                  return;
                }
              }
              const m = items.find((item) => item.id === args.id);
              if (action === 'snapshot')
                value = args.library ? { library: { items } } : m ? { meeting: { ...m } } : {};
              if (action === 'detail') value = m;
              if (action === 'turns') value = { id: args.id, turns: [], total: 0, offset: 0, query: '' };
              window.StudioEvents({ type: 'reply', data: { request, value } });
            }
          };
        },
        { language, theme, dictionary, reporting: width !== 360, isPlay }
      );
      const pick = (s) => page.locator(s),
        click = (s) => pick(s).click();
      const last = () => page.evaluate(() => window.events.at(-1));
      const profileAction = () => page.evaluate(() => window.profiles.at(-1));
      async function requestMic() {
        await page.evaluate(() => (window.holdMic = true));
        await click('#voiceConsent');
        await click('#voiceCreate');
        check(
          (await profileAction()).command === 'permission' && (await pick('#voiceCreate').isDisabled()),
          'wait for permission'
        );
      }
      const grantMic = () => page.evaluate(() => window.grantMic());
      const samples = () => page.evaluate(() => window.profiles.filter((p) => p.command === 'create').length);
      async function profileState(state, token, progress = 0, level = 0) {
        await page.evaluate(
          ({ state, id, progress, level }) =>
            window.StudioEvents({
              type: 'voiceProfile',
              data: { state, id, progress, level, needsPreview: state === 'ready', error: 'Try again' }
            }),
          { state, id: token, progress, level }
        );
      }
      async function event(state, ticket) {
        await page.evaluate(
          ({ state, ticket }) =>
            window.StudioEvents({
              type: 'speech',
              data: { ticket, state, part: 2, total: 4, error: state === 'failed' ? 'Unavailable' : '' }
            }),
          { state, ticket }
        );
      }
      async function capture(name) {
        const overflow = await page.evaluate(() =>
          Array.from(
            document.querySelectorAll('.screen:not([hidden]), .speech-bar, .speech-options, .library-actions')
          ).some((e) => e.scrollWidth > e.clientWidth + 2)
        );
        check(!overflow, name + ' horizontal overflow on ' + tag);
        await checkAccessibility(page, name + ' ' + tag);
        await page.screenshot({ path: out + '/speech-' + name + '-' + tag + '.png', animations: 'disabled' });
      }
      await page.goto('http://127.0.0.1:' + server.address().port + '/studio.html');
      await page.evaluate(() => document.fonts.ready);
      if (width === 360)
        await page.evaluate(() => {
          document.documentElement.style.fontSize = '21px';
        });
      await capture('library');
      await click('#openSpeech');
      const toggle = '#readerSpeech .speech-toggle',
        input = pick('#speechInput');
      check(await pick(toggle).isDisabled(), 'empty editor');
      check(!(await pick('#newRecording').isVisible()), 'recording action is not under the reader');
      await capture('empty');
      check(
        await page.evaluate(() =>
          [...document.querySelectorAll('#readerSpeech .speech-segment button span')].every(
            (s) => s.getClientRects().length === 1
          )
        ),
        'whole option labels, including large fonts'
      );
      if (language === 'en')
        check(
          !/[а-яё]/i.test(
            (await pick('#speechScreen').innerText()) + (await input.getAttribute('placeholder'))
          ),
          'English reader'
        );
      await input.fill(
        language === 'en'
          ? 'The sky was clear. The city was still asleep.'
          : 'Город ещё спал. На набережной пахло свежим кофе, а над рекой медленно поднималось солнце.\n\nСегодня у нас целый день, чтобы гулять без карты.'
      );
      async function checkReport(surface) {
        const control = pick('#' + surface + 'Report');
        if (width === 360) {
          check((await control.count()) === 0, 'no report endpoint, no action');
          return;
        }
        check(
          (await control.textContent()).includes(
            language === 'en' ? 'Report an issue' : 'Сообщить о проблеме'
          ),
          'localized report'
        );
        const count = await page.evaluate(() => window.reports.length);
        await control.click();
        const reports = await page.evaluate(() => window.reports);
        assert.deepEqual(reports.at(-1), { surface });
        check(reports.length === count + 1, 'one empty native review, no attachment or message id');
      }
      await checkReport('speech');
      await click('#readerSpeech [data-value="m"]');
      await click('#readerSpeech .speech-rate');
      await capture('editor');
      await click(toggle);
      const start = await last();
      check(
        start.command === 'start' &&
          !start.summary &&
          start.text === (await input.inputValue()) &&
          start.voice === 'm' &&
          start.engine === 'auto' &&
          start.language === 'auto' &&
          start.speed === 1.25,
        'standalone payload'
      );
      check(await input.evaluate((e) => e.readOnly), 'freeze submitted text');
      await click(toggle);
      check((await last()).command === 'stop' && (await input.isEditable()), 'stop during model preparation');
      await click('#readerSpeech [data-setting="engine"][data-value="pokka"]');
      await click(toggle);
      const job = await last();
      check(job.engine === 'pokka', 'manual lightweight engine');
      await event('playing', job.ticket);
      await event('ended', start.ticket);
      check((await pick('#readerSpeech').getAttribute('data-state')) === 'playing', 'ignore stale end');
      await capture('playing');
      await click(toggle);
      check((await last()).command === 'pause', 'pause');
      await event('paused', job.ticket);
      await click(toggle);
      check((await last()).command === 'resume', 'resume');
      await event('playing', job.ticket);
      await click('#readerSpeech .speech-rate');
      check((await last()).command === 'speed' && (await last()).speed === 1.5, 'change speed while reading');
      await click('#readerSpeech .speech-stop');
      check((await input.isEditable()) && (await last()).command === 'stop', 'stop releases editor');
      await click('#readerSpeech [data-setting="engine"][data-value="auto"]');
      await click('#speechClear');
      check(!(await input.inputValue()) && (await pick(toggle).isDisabled()), 'clear');
      const mine = '#readerSpeech [data-value="mine"]';
      await click(mine);
      await capture('create');
      check(await pick('#voiceCreate').isDisabled(), 'explicit consent before sampling');
      if (language === 'en') check(!/[а-яё]/i.test(await pick('#sheet').innerText()), 'English voice dialog');
      await requestMic();
      await click('#voiceConsent');
      await grantMic();
      check(
        (await samples()) === 0 && (await pick('#voiceCreate').isDisabled()),
        'revoking consent invalidates a grant'
      );
      await requestMic();
      await page.evaluate(() => window.StudioEvents({ type: 'lock', data: {} }));
      await grantMic();
      check(
        (await samples()) === 0 && !(await pick('#voiceCreate').isVisible()),
        'a locked session drops a late grant'
      );
      await page.evaluate(() => window.StudioEvents({ type: 'resume', data: {} }));
      await click(mine);
      await requestMic();
      await page.evaluate(() => window.StudioEvents({ type: 'visibility', data: { visible: false } }));
      await page.evaluate(() => window.StudioEvents({ type: 'resume', data: {} }));
      await grantMic();
      check((await samples()) === 1, 'ordinary pause during permission dialog preserves explicit consent');
      const token = (await profileAction()).token;
      check(
        (await profileAction()).consent && !('text' in (await profileAction())),
        'capture passes consent and no PCM'
      );
      await profileState('countdown', token, 3);
      await profileState('listening', token, 48, 78);
      await capture('recording');
      await profileState('encoding', token, 100);
      await profileState('ready', token - 1);
      check((await pick('#voiceSave').count()) === 0, 'ignore old candidate');
      await profileState('ready', token);
      await capture('review');
      await click('#voiceListen');
      const demo = await last();
      check(
        demo.voice === 'mine' && demo.audition === token && !demo.summary && demo.text.length > 10,
        'audition before saving'
      );
      await event('playing', demo.ticket);
      await click('#voiceListen');
      check((await last()).command === 'stop', 'stop audition');
      check(await pick('#voiceSave').isDisabled(), 'stopped preview cannot replace the profile');
      await click('#voiceListen');
      await event('failed', (await last()).ticket);
      check(await pick('#voiceSave').isDisabled(), 'failed preview cannot replace the profile');
      await click('#voiceListen');
      await event('ended', (await last()).ticket);
      check(await pick('#voiceSave').isEnabled(), 'successful preview allows save');
      await click('#voiceSave');
      check(
        (await profileAction()).command === 'save' &&
          (await pick(mine).getAttribute('aria-pressed')) === 'true',
        'save and select'
      );
      await input.fill('A new text');
      await click(toggle);
      check((await last()).voice === 'mine' && !('audition' in (await last())), 'use saved voice');
      await page.evaluate(() => window.StudioBack());
      check(
        (await last()).command === 'stop' && (await pick('#openSpeech').isVisible()),
        'Android back stops speech'
      );
      for (const id of ['meeting', 'video', 'draft']) {
        await page.evaluate((id) => window.StudioEvents({ type: 'open', data: { id } }), id);
        await page.waitForFunction(() => document.querySelector('#summaryContent').childElementCount > 0);
        if (id === 'draft') {
          check(!(await pick('#summarySpeech').isVisible()), 'no speech for an absent summary');
          check((await pick('#summaryReport').count()) === 0, 'no report for missing summary');
          break;
        }
        const listen = '#summarySpeech .speech-toggle';
        await pick(listen).waitFor();
        await capture(id);
        await checkReport('summary');
        await click('#summarySpeech .speech-adjust');
        await click('#summarySpeech [data-value="en"]');
        await capture(id + '-settings');
        await click(listen);
        const speech = await last();
        check(
          speech.id === id &&
            speech.summary &&
            !('text' in speech) &&
            speech.language === 'en' &&
            speech.voice === 'mine',
          'personal summary native lookup ' + id
        );
        await event('playing', speech.ticket);
        await capture(id + '-playing');
        if (id === 'meeting') {
          await click('#transcriptTab');
          check((await last()).command === 'stop', 'transcript stops summary');
          await click('#meetingMenu');
          if (isPlay) {
            check(
              (await pick('#sheet').innerText()).indexOf('Создать голос из записи') === -1,
              'Play does not offer enrollment from a stored clip'
            );
            await click('#closeSheet');
            await click('#summaryTab');
            await click('#summarySpeech .speech-adjust');
            await click('#summarySpeech .voice-manage');
            await click('#sheet .voice-profile .secondary');
            check((await pick('.voice-sources').count()) === 0, 'Play offers microphone only');
            check(await pick('#voiceCreate').isDisabled(), 'fresh microphone consent required');
            await click('#closeSheet');
            await click('#detailBack');
            continue;
          }
          await page
            .getByText(language === 'en' ? 'Create voice from recording' : 'Создать голос из записи', {
              exact: false
            })
            .first()
            .click();
          await capture('clip');
          await click('[data-source="mic"]');
          await requestMic();
          await click('[data-source="recording"]');
          await grantMic();
          check(
            (await samples()) === 1 &&
              (await pick('#voiceCreate').isDisabled()) &&
              !(await pick('#voiceConsent').isChecked()),
            'switching source invalidates pending mic and needs fresh consent'
          );
          await pick('.voice-range').fill('42000');
          await click('#clipPreview');
          const sample = await last();
          check(
            sample.command === 'clip' &&
              sample.id === 'meeting' &&
              sample.position === 42000 &&
              !('text' in sample),
            'listen only to chosen range'
          );
          await event('playing', sample.ticket);
          await click('.clip-step:last-child');
          check(
            (await last()).command === 'stop' && (await pick('.voice-range').inputValue()) === '43000',
            'moving by one second stops previous audio'
          );
          await click('.clip-step:first-child');
          check((await pick('.voice-range').inputValue()) === '42000', 'move back one second');
          await click('#clipPreview');
          await click('#voiceConsent');
          await click('#voiceCreate');
          check((await last()).command === 'stop', 'sampling stops range preview');
          const clip = await profileAction();
          check(
            clip.recording === 'meeting' && clip.position === 42000 && clip.consent,
            'encrypted recording excerpt'
          );
          await profileState('ready', clip.token);
          await click('#closeSheet');
          check((await profileAction()).command === 'cancel', 'discard candidate on sheet close');
        } else {
          await event('failed', speech.ticket);
          check(
            (await pick('#toast').isVisible()) &&
              (await pick('#summarySpeech').getAttribute('data-state')) === 'idle',
            'failure recovers'
          );
          await click(listen);
          await page.evaluate(() => window.StudioEvents({ type: 'visibility', data: { visible: false } }));
          check(
            (await pick('#summarySpeech').getAttribute('data-state')) === 'idle',
            'background resets state'
          );
          await page.evaluate(() => window.StudioEvents({ type: 'resume', data: {} }));
          await click('#summarySpeech .speech-adjust');
          await click('#summarySpeech .voice-manage');
          await click('#voiceRemove');
          await click('#confirmVoiceRemove');
          check((await profileAction()).command === 'delete', 'confirmed voice deletion');
          await click('#summarySpeech [data-value="mine"]');
          check((await pick('.voice-sources').count()) === 0, 'video offers microphone only');
          await click('#voiceConsent');
          await click('#voiceCreate');
          await profileState('failed', (await profileAction()).token);
          check(
            (await pick('.voice-error').isVisible()) && (await pick('#voiceCreate').isDisabled()),
            'quality error and retry'
          );
          await click('#closeSheet');
        }
        await click('#detailBack');
      }
      check(errors.length === 0, JSON.stringify(errors));
      await page.close();
    }
    console.log('PASS: ' + checks + ' reader, recording and video UI checks');
  } finally {
    await browser.close();
  }
})()
  .catch((e) => {
    console.error(e);
    process.exitCode = 1;
  })
  .finally(() => server.close());
