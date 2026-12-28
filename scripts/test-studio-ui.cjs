// UI-only fixtures. Never packaged into the application.
const { checkAccessibility } = require('./ui-accessibility.cjs');
const { chromium } = require('playwright');
const fs = require('node:fs'),
  path = require('node:path'),
  http = require('node:http'),
  assert = require('node:assert/strict');
const root = path.resolve(__dirname, '../app/src/main/assets'),
  out = path.resolve(__dirname, '../build/ux');
fs.mkdirSync(out, { recursive: true });
const ID = 'e105e1c0-39f6-4355-a467-dbe017099d7f';
function fixture() {
  const now = new Date('2026-10-15T12:40:00').getTime();
  return {
    id: ID,
    title: 'Продукт, которым хочется пользоваться',
    created: now,
    samples: 35760000,
    state: 'done',
    detail: 'Готово',
    progress: 1,
    diarize: 1,
    expected: 0,
    vad_done: 1,
    speakers_done: 1,
    asr_done: 1,
    turnCount: 3,
    summaryTag: 'test',
    has_summary: true,
    names: ['Спикер не определён', 'Александра', 'Михаил'],
    summary:
      '## Главное\n- Оставить на главном экране только записи, поиск и одну кнопку для начала разговора. [#1]\n- Всё должно работать без интернета, в том числе распознавание и конспекты. [#2]\n\n## Решения\n- Сначала довести сценарий записи и возвращения к нужному моменту. [#2]\n\n## Следующие шаги\n- Проверить новый интерфейс на небольшом телефоне · Ответственный: Михаил · Срок: пятница [#3]'
  };
}
(async () => {
  const server = http.createServer((req, res) => {
    const name = decodeURIComponent(req.url.split('?')[0]).replace(/^\//, '');
    const file = path.resolve(root, name);
    if (!file.startsWith(root + path.sep) || !fs.existsSync(file)) {
      res.writeHead(404);
      return res.end();
    }
    res.setHeader(
      'Content-Type',
      name.endsWith('.css')
        ? 'text/css'
        : name.endsWith('.js')
          ? 'application/javascript'
          : name.endsWith('.ttf')
            ? 'font/ttf'
            : 'text/html'
    );
    fs.createReadStream(file).pipe(res);
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const browser = await chromium.launch({
    headless: true,
    executablePath: process.env.CHAT_QA_BROWSER || undefined,
    args: ['--no-sandbox', '--disable-dev-shm-usage']
  });
  let checks = 0;
  const accessibility = [];
  const a11y = (label) => checkAccessibility(page, label, accessibility);
  const check = (condition, message) => {
    assert(condition, message);
    checks++;
  };
  const page = await browser.newPage({ viewport: { width: 393, height: 852 }, deviceScaleFactor: 2 });
  let errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  async function checkLibraryLayout(label) {
    const layout = await page.evaluate(() => {
      const box = (id) => document.querySelector(id).getBoundingClientRect();
      const screen = box('#libraryScreen'),
        dock = box('.record-dock'),
        nav = box('#bottomNav');
      return { screenBottom: screen.bottom, dockTop: dock.top, dockBottom: dock.bottom, navTop: nav.top };
    });
    check(layout.screenBottom <= layout.dockTop + 1, 'record dock does not cover library ' + label);
    check(layout.dockBottom <= layout.navTop + 1, 'record dock does not cover navigation ' + label);
    await page.locator('.empty-library h2').scrollIntoViewIfNeeded();
    check(
      await page.evaluate(() => {
        const screen = document.querySelector('#libraryScreen').getBoundingClientRect(),
          heading = document.querySelector('.empty-library h2').getBoundingClientRect();
        return heading.top >= screen.top - 1 && heading.bottom <= screen.bottom + 1;
      }),
      'empty heading is reachable ' + label
    );
    await page.evaluate(() => {
      document.querySelector('#libraryScreen').scrollTop = 0;
    });
  }
  await page.addInitScript(
    ({ meeting, id }) => {
      const now = meeting.created;
      window.qa = {
        meeting: meeting,
        empty: false,
        calls: [],
        recording: false,
        paused: false,
        position: 0,
        playing: false,
        query: '',
        savedTheme: 'auto'
      };
      const q = window.qa;
      const turns = [
        {
          index: 1,
          start: 0,
          end: 8000,
          speaker: 1,
          name: 'Александра',
          text: 'Давайте оставим на главном экране только записи, поиск и одну кнопку. Сложное не должно мешать простому.'
        },
        {
          index: 2,
          start: 8200,
          end: 18000,
          speaker: 2,
          name: 'Михаил',
          text: 'Согласен. Важнее всего — сохранить разговор и потом быстро найти нужный момент. Всё работает без интернета.'
        },
        {
          index: 3,
          start: 18500,
          end: 27000,
          speaker: 1,
          name: 'Александра',
          text: 'Тогда проверим интерфейс на небольшом телефоне к пятнице. Михаил, возьмёшь это на себя?'
        }
      ];
      const config = {
        modelName: 'Qwen3-1.7B-Q4_K_M-1234abcd.gguf',
        projectorName: '',
        backend: 'cpu',
        contextPerSlot: 2048,
        slots: 1,
        threads: 4,
        gpuLayers: 99,
        budgetMiB: 0,
        systemReserveMiB: 1536,
        unknownKvMiB: 1024,
        port: 8080,
        cacheK: 'f16',
        cacheV: 'f16',
        mmap: true,
        lan: false,
        stayAwake: true,
        strictMemory: false,
        vulkanCompatibility: true,
        cpuAcceleration: true
      };
      const models = [{ name: config.modelName, bytes: 1288490188 }];
      function all() {
        if (q.empty) return [];
        return [
          Object.assign({}, q.meeting, { speakers: 2 }),
          {
            id: 'e105e1c0-39f6-4355-a467-dbe017099d70',
            title: 'Лекция о внимании',
            created: now - 3600000,
            samples: 24960000,
            state: 'ready',
            asr_done: 1,
            has_summary: false,
            speakers: 1
          },
          {
            id: 'e105e1c0-39f6-4355-a467-dbe017099d71',
            title: 'Идея для нового проекта',
            created: now - 86400000,
            samples: 1248000,
            state: 'ready',
            asr_done: 0,
            has_summary: false,
            speakers: 0
          },
          {
            id: 'e105e1c0-39f6-4355-a467-dbe017099d72',
            title: 'Разговор с командой',
            created: now - 172800000,
            samples: 45312000,
            state: 'done',
            asr_done: 1,
            has_summary: true,
            speakers: 4
          }
        ];
      }
      const settings = () => ({
        config: Object.assign({}, config, q.noModel ? { modelName: '' } : {}),
        models: models,
        projectors: [],
        backends: ['cpu', 'vulkan'],
        active: false,
        ready: false,
        status: 'Модель остановлена',
        availableBytes: 3.2 * 1073741824,
        totalBytes: 8 * 1073741824,
        importing: false,
        appearance: q.savedTheme,
        busy: false,
        version: '0.5.0'
      });
      window.Studio = {
        appearance() {
          return 'light';
        },
        ready() {
          setTimeout(() => window.StudioEvents({ type: 'boot', data: {} }), 0);
        },
        call(request, action, raw) {
          const a = JSON.parse(raw);
          q.calls.push({ action, args: a });
          let value = { ok: true };
          if (action === 'snapshot') {
            value = {
              busy: false,
              recording: q.recording,
              recordId: q.recording ? id : '',
              modelAvailable: true
            };
            if (a.library) {
              let items = all();
              if (a.query)
                items = items.filter(
                  (m) =>
                    m.title.toLowerCase().includes(a.query.toLowerCase()) ||
                    turns.some((t) => t.text.toLowerCase().includes(a.query.toLowerCase()))
                );
              value.library = { items, more: false, query: a.query || '' };
            }
            if (a.id)
              value.meeting =
                a.summaryTag === q.meeting.summaryTag
                  ? Object.assign({}, q.meeting, { summary: undefined, names: undefined })
                  : Object.assign({}, q.meeting, { hasSummaryModel: !q.noModel });
          }
          if (action === 'turns' && q.sourcePage && !a.query && (a.offset || 0) === q.sourcePage.offset)
            value = q.sourcePage;
          else if (action === 'turns') {
            let filtered = turns.filter(
              (t) => !a.query || t.text.toLowerCase().includes(a.query.toLowerCase())
            );
            value = {
              id,
              query: a.query || '',
              offset: a.offset || 0,
              total: filtered.length,
              turns: filtered.slice(a.offset || 0, (a.offset || 0) + 100)
            };
            if (!q.meeting.asr_done && !q.meeting.turnCount) value = { turns: [], total: 0 };
          }
          if (action === 'sourceTurns')
            value = q.sourcePage || { id, query: '', offset: 0, total: turns.length, turns: turns };
          if (action === 'importVideo') {
            if (q.videoError) {
              setTimeout(
                () => window.StudioEvents({ type: 'reply', data: { request, error: q.videoError } }),
                0
              );
              return;
            }
            q.empty = false;
            Object.assign(q.meeting, {
              video: true,
              video_platform: 'YouTube',
              video_stage: 'queued',
              state: 'downloading',
              samples: 0,
              asr_done: 0,
              summary: '',
              turnCount: 0,
              has_summary: false,
              imported: true
            });
            value = { id };
          }
          if (action === 'cancel') q.meeting.state = 'interrupted';
          if (action === 'rename') q.meeting.title = a.title;
          if (action === 'edit') {
            Object.assign(
              turns.find((t) => t.index === a.index),
              { text: a.text, speaker: a.speaker }
            );
            q.meeting.summary = '';
            q.meeting.summaryTag = 'edited';
            q.meeting.has_summary = false;
          }
          if (action === 'name') {
            q.meeting.names[a.speaker] = a.name;
            turns.filter((t) => t.speaker === a.speaker).forEach((t) => (t.name = a.name));
            q.meeting.summary = '';
            q.meeting.summaryTag = 'named';
          }
          if (action === 'delete') q.empty = true;
          if (action === 'process') {
            q.meeting.state = 'processing';
            q.meeting.progress = 0.35;
            q.meeting.detail = 'Распознаём речь';
            q.meeting.summary = '';
            q.meeting.asr_done = 0;
          }
          if (action === 'summarize') {
            q.meeting.state = 'summarizing';
            q.meeting.progress = 0.45;
          }
          if (action === 'record') {
            q.recording = true;
            q.paused = false;
            value = { id };
          }
          if (action === 'pauseRecord') q.paused = !q.paused;
          if (action === 'stopRecord') {
            q.recording = false;
            q.meeting.state = 'ready';
            q.meeting.summary = '';
            q.meeting.turnCount = 0;
            q.meeting.asr_done = 0;
          }
          if (action === 'play') {
            q.playing = !q.playing;
            if ('position' in a) q.position = a.position;
          }
          if (action === 'seek') q.position = a.position;
          if (action === 'config') value = settings();
          if (action === 'saveConfig') {
            Object.assign(config, a);
            value = settings();
          }
          if (action === 'theme') q.savedTheme = a.value;
          if (action === 'logs')
            value = { logs: 'Тест UI: локальный движок.', memory: 'Доступно 3,2 ГБ', endpoint: '' };
          // Like the WebView bridge, each reply owns a JSON snapshot. An edit
          // cannot mutate a previously delivered page in place.
          const data = JSON.parse(JSON.stringify({ request, value }));
          setTimeout(() => window.StudioEvents({ type: 'reply', data }), 0);
        }
      };
      let samples = 0;
      setInterval(() => {
        if (q.recording && !q.paused) samples += 1920;
        window.StudioEvents &&
          window.StudioEvents({
            type: 'pulse',
            data: {
              recording: q.recording,
              paused: q.paused,
              id: q.recording ? id : '',
              samples,
              level: q.recording ? 0.16 + Math.random() * 0.65 : 0,
              playerId: id,
              playing: q.playing,
              position: q.position,
              duration: q.meeting.samples / 16
            }
          });
      }, 120);
    },
    { meeting: fixture(), id: ID }
  );
  try {
    await page.goto('http://127.0.0.1:' + server.address().port + '/studio.html');
    await page.locator('.meeting-row').first().waitFor();
    await page.evaluate(() => document.fonts.ready);
    await page.locator('#navPhotos').click();
    check(
      (await page.evaluate(() => qa.calls)).some((c) => c.action === 'photos'),
      'photo module navigation'
    );
    await page.locator('#navNotes').click();
    check(
      (await page.evaluate(() => qa.calls)).some((c) => c.action === 'notes'),
      'notes module navigation'
    );
    check((await page.locator('.meeting-row').count()) === 4, 'library rows');
    check(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), 'mobile page fits');
    await page.screenshot({ path: out + '/library-light.png' });
    await a11y('library');
    await page.locator('.meeting-row').first().click();
    await page.locator('.summary-prose').waitFor();
    check((await page.locator('.source-ref').count()) === 4, 'citations');
    await page.screenshot({ path: out + '/meeting-light.png' });
    await a11y('meeting');
    check(
      (await page.locator('.task-details dt').allTextContents()).join('|') === 'Ответственный|Срок',
      'task owner and due labels'
    );
    check(
      (await page.locator('.task-details dd').allTextContents()).join('|') === 'Михаил|пятница',
      'task values retain original text'
    );
    await page.locator('.task-details').scrollIntoViewIfNeeded();
    await page.screenshot({ path: out + '/meeting-task.png' });
    await a11y('meeting-task');
    await page.evaluate(() => {
      qa.originalSummary = qa.meeting.summary;
      qa.meeting.summary =
        '## Tasks\n- Confirm. · Owner: <strong>Maria</strong> · Due: by Monday morning [#3]\n- Draft. · Owner: not specified · Due: not specified [#2]';
      qa.meeting.summaryTag = 'task-english';
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.locator('.task-details').nth(1).waitFor();
    check(
      (await page.locator('.task-details dd').first().textContent()) === '<strong>Maria</strong>' &&
        (await page.locator('.task-details strong').count()) === 0,
      'summary names treated as text'
    );
    check((await page.locator('.task-missing').count()) === 2, 'unknown metadata explicitly labelled');
    await page.setViewportSize({ width: 320, height: 660 });
    await page.evaluate(() => {
      document.documentElement.style.fontSize = '150%';
    });
    await page.locator('.task-details').first().scrollIntoViewIfNeeded();
    check(
      await page.evaluate(() =>
        Array.from(document.querySelectorAll('.task-details')).every(
          (x) => x.scrollWidth <= x.clientWidth && x.getBoundingClientRect().right <= innerWidth
        )
      ),
      'English task fields at large type on narrow screens'
    );
    await page.screenshot({ path: out + '/meeting-task-narrow.png' });
    await a11y('meeting-task-narrow');
    await page.setViewportSize({ width: 393, height: 852 });
    await page.evaluate(() => {
      document.documentElement.style.removeProperty('font-size');
      qa.meeting.summary = qa.originalSummary;
      qa.meeting.summaryTag = 'test-original';
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.waitForFunction(() => document.querySelector('.task-details')?.textContent.includes('Михаил'));
    await page.locator('.task-details').locator('..').locator('.source-ref').click();
    await page.waitForFunction(() => document.activeElement.closest('.turn')?.dataset.index === '3');
    check(await page.locator('#sheet').isHidden(), 'task citation opens the exact transcript turn');
    await page.locator('#summaryTab').click();

    await page.evaluate(() => {
      qa.summaryBeforeRetry = qa.meeting.summary;
      Object.assign(qa.meeting, {
        state: 'interrupted',
        asr_done: 1,
        summary: '',
        summaryTag: 'interrupted',
        has_summary: false,
        detail: 'Конспект прерван. Завершённые части сохранены [SUMMARY_LIMIT]'
      });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.getByRole('button', { name: 'Продолжить конспект', exact: true }).waitFor();
    check(
      (await page.locator('#jobStatus').innerText()).includes('SUMMARY_LIMIT'),
      'summary recovery status visible'
    );
    await a11y('summary-recovery');
    await page.getByRole('button', { name: 'Продолжить конспект', exact: true }).click();
    await page.waitForFunction(() => qa.calls.some((c) => c.action === 'summarize'));
    check(
      await page.evaluate(() => qa.calls.some((c) => c.action === 'summarize' && c.args.restart === false)),
      'continue summary preserves checkpoints'
    );
    const cancelsBeforeBackground = await page.evaluate(
      () => qa.calls.filter((c) => c.action === 'cancel').length
    );
    await page.evaluate(() => {
      window.StudioEvents({ type: 'visibility', data: { visible: false } });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    check(
      (await page.evaluate(() => qa.calls.filter((c) => c.action === 'cancel').length)) ===
        cancelsBeforeBackground,
      'background UI event does not cancel summary'
    );
    await page.evaluate(() => {
      Object.assign(qa.meeting, {
        state: 'done',
        asr_done: 1,
        summary: qa.summaryBeforeRetry,
        summaryTag: 'restored',
        has_summary: true,
        detail: 'Готово'
      });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.waitForFunction(() =>
      document.querySelector('#summaryContent').textContent.includes('Оставить на главном экране')
    );
    await page.locator('.source-ref').first().click();
    await page.waitForFunction(
      () => document.querySelector('#transcriptTab').getAttribute('aria-selected') === 'true'
    );
    check(await page.locator('#sheet').isHidden(), 'source opens transcript without a modal');
    check(
      (await page.evaluate(() => document.activeElement.closest('.turn').dataset.index)) === '1',
      'source moves keyboard focus to its transcript turn'
    );
    await page.locator('.turn-time').first().click();
    check(
      (await page.evaluate(() => qa.calls)).some((c) => c.action === 'play' && c.args.position === 0),
      'source playback is explicit'
    );
    await page.locator('#transcriptTab').click();
    await page.locator('.turn').first().waitFor();
    check((await page.locator('.turn').count()) === 3, 'transcript rows');
    await page.screenshot({ path: out + '/transcript-light.png' });
    await a11y('transcript');
    await page.locator('.edit-turn').first().click();
    await page.locator('#editText').fill('Исправленная реплика <img src=x onerror="window.attacker=true">');
    await page.getByRole('button', { name: 'Сохранить исправление' }).click();
    await page.waitForFunction(() =>
      document.querySelector('.turn-text').textContent.includes('Исправленная')
    );
    check((await page.locator('#transcriptContent img').count()) === 0, 'transcript escaping');
    check(await page.evaluate(() => !window.attacker), 'no injected code');
    await page.locator('.speaker-button').first().click();
    await page.locator('.sheet-input').fill('Саша');
    await page.getByRole('button', { name: 'Сохранить', exact: true }).click();
    await page.waitForFunction(() => document.querySelector('.speaker-button').textContent.includes('Саша'));
    check(true, 'speaker naming');
    await page.locator('#meetingMenu').click();
    await page.getByRole('button', { name: 'Переименовать', exact: true }).click();
    await page.locator('.sheet-input').fill('Наш разговор');
    await page.getByRole('button', { name: 'Сохранить', exact: true }).click();
    await page.waitForFunction(() => document.querySelector('#meetingTitle').textContent === 'Наш разговор');
    check(true, 'rename');
    await page.locator('#meetingMenu').click();
    await page.getByRole('button', { name: 'Сохранить в файл', exact: false }).click();
    await page.getByRole('button', { name: /Субтитры/ }).click();
    check(
      (await page.evaluate(() => qa.calls)).some((c) => c.action === 'export' && c.args.format === 'srt'),
      'SRT export intent'
    );
    await page.locator('#detailBack').click();
    await page.locator('#librarySearch').fill('неизвестная фраза');
    await page.waitForFunction(() => document.querySelector('.search-empty'));
    check(true, 'empty search');
    await page.locator('#clearSearch').click();
    await page.locator('.meeting-row').first().waitFor();
    await page.locator('#navSettings').click();
    await page.locator('.model-card').waitFor();
    check(await page.locator('.record-dock').isHidden(), 'record dock hidden in settings');
    await page.screenshot({ path: out + '/settings-light.png' });
    await a11y('settings');
    await page.getByRole('button', { name: 'Сменить код входа', exact: true }).click();
    await page.getByRole('button', { name: 'Заблокировать Pocket', exact: true }).click();
    check(
      await page.evaluate(
        () => qa.calls.some((c) => c.action === 'security') && qa.calls.some((c) => c.action === 'lock')
      ),
      'native PIN change and lock actions'
    );
    check(await page.locator('#advancedFields').isHidden(), 'advanced collapsed');
    await page.getByRole('button', { name: 'Параметры и локальный API' }).click();
    await page.locator('input[data-key=threads]').fill('3');
    await page.locator('.save-settings').click();
    await page.waitForFunction(() => qa.calls.some((c) => c.action === 'saveConfig' && c.args.threads === 3));
    check(true, 'advanced native config');
    await page.getByRole('button', { name: 'Тёмная', exact: true }).click();
    await page.waitForFunction(() => document.documentElement.dataset.theme === 'dark');
    await page.locator('#navLibrary').click();
    await page.locator('.meeting-row').first().waitFor();
    await page.screenshot({ path: out + '/library-dark.png' });
    check(true, 'dark theme');
    await page.locator('#newRecording').click();
    await page.waitForFunction(() => !document.querySelector('#recordingScreen').hidden);
    await page.waitForTimeout(1600);
    await page.screenshot({ path: out + '/recording-dark.png' });
    await a11y('recording-dark');
    check(
      await page.evaluate((id) => {
        const hint = document.querySelector('#recordingHint');
        const pause = document.querySelector('#pauseRecording');
        const liveText = '#1 · private transcription';
        const pulse = () => window.StudioEvents({ type: 'pulse', data: { recording: true, id, liveText } });
        for (const type of ['visibility', 'lock']) {
          pulse();
          if (hint.textContent !== liveText) return false;
          window.StudioEvents({ type, data: { visible: false } });
          if (hint.textContent || pause._live) return false;
          pulse();
          if (hint.textContent.includes(liveText) || pause._live) return false;
          window.StudioEvents({ type: 'resume', data: {} });
        }
        return true;
      }, ID),
      'lock and visibility remove the live preview and suppress late pulses'
    );
    await page.locator('#pauseRecording').click();
    await page.waitForFunction(() =>
      document.querySelector('#recordingState').textContent.includes('На паузе')
    );
    check(true, 'record pause');
    await page.locator('#pauseRecording').click();
    await page.waitForFunction(() =>
      document.querySelector('#recordingState').textContent.includes('Слушаю')
    );
    check(true, 'record resume');
    await page.locator('#minimizeRecord').click();
    check(await page.locator('#recordingBanner').isVisible(), 'recording banner');
    async function checkBannerLayout(screen) {
      const bounds = await page.evaluate((screen) => {
        const box = (s) => document.querySelector(s).getBoundingClientRect();
        const banner = box('#recordingBanner');
        return (
          banner.top >= box(screen).bottom - 1 &&
          banner.bottom <= box('#bottomNav').top + 1 &&
          banner.left >= 0 &&
          banner.right <= innerWidth &&
          box('#newRecording').height === 0
        );
      }, screen);
      check(bounds, screen + ' has a dedicated recording control without covering content');
    }
    await checkBannerLayout('#libraryScreen');
    check(
      await page.evaluate(() => document.activeElement.id === 'recordingBanner'),
      'restore focus after minimizing'
    );
    await page.locator('#importVideo').click();
    check(
      await page.evaluate(() => !!document.querySelector('#recordingBanner').closest('[inert]')),
      'inert banner under a dialog'
    );
    await page.keyboard.press('Escape');
    check(await page.evaluate(() => document.activeElement.id === 'importVideo'), 'return focus from dialog');
    await page.locator('#navSettings').click();
    await checkBannerLayout('#settingsScreen');
    await page.locator('#navLibrary').click();
    await page.locator('#recordingBanner').click();
    await page.locator('#finishRecording').click();
    await page.waitForFunction(() => document.querySelector('#recordingScreen').hidden);
    check(true, 'finish recording');
    await page.locator('#navLibrary').click();
    await page.evaluate(() => {
      qa.empty = true;
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.locator('.empty-library').waitFor();
    await page.evaluate(() => PocketTheme.set('light'));
    await page.screenshot({ path: out + '/empty-light.png' });
    check(await page.locator('#newRecording').isVisible(), 'empty record action');
    for (const size of [
      { width: 320, height: 640 },
      { width: 360, height: 640 },
      { width: 768, height: 1024 },
      { width: 852, height: 393 }
    ]) {
      await page.setViewportSize(size);
      check(
        await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
        'viewport fits ' + size.width
      );
      await checkLibraryLayout(size.width + 'x' + size.height);
      await page.screenshot({ path: out + '/empty-' + size.width + '.png' });
    }
    await page.setViewportSize({ width: 393, height: 852 });
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.locator('#navSettings').click();
    await page.locator('.theme-picker').waitFor();
    await page.getByRole('button', { name: 'Диагностика', exact: true }).isHidden();
    await page.evaluate(() => {
      document.documentElement.style.fontSize = '130%';
    });
    await page.screenshot({ path: out + '/settings-large-text.png' });
    check(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      'settings text at 130%'
    );
    await page.locator('#navLibrary').click();
    await checkLibraryLayout('large text');
    await page.screenshot({ path: out + '/empty-large-text.png' });
    check(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      'library text at 130%'
    );
    await page.evaluate(() => {
      document.documentElement.style.fontSize = '';
    });
    await page.locator('#importVideo').click();
    await page.locator('#videoAutoSummary:not(:disabled)').waitFor();
    check(await page.locator('#videoAutoSummary').isChecked(), 'video summary automatic with model');
    check(!(await page.locator('#videoDiarize').isChecked()), 'video avoids speaker model by default');
    await page.locator('#videoUrl').fill('https://youtu.be/test123');
    assert.equal(await page.locator('#sheetTitle').innerText(), 'Расшифровать видео по ссылке');
    assert.equal(await page.locator('#videoUrl').getAttribute('placeholder'), 'https://…');
    assert.doesNotMatch(await page.locator('.video-form').innerText(), /youtube|youtu\.be|ютуб/i);
    await page.screenshot({ path: out + '/video-import-light.png' });
    await a11y('video-import');
    await page.evaluate(() => (qa.videoError = 'Платформа ограничила загрузку'));
    await page.getByRole('button', { name: 'Загрузить и расшифровать', exact: true }).click();
    await page.locator('.video-inline-error:not([hidden])').waitFor();
    check(
      (await page.locator('#videoUrl').inputValue()) === 'https://youtu.be/test123',
      'video error retains input'
    );
    await page.evaluate(() => (qa.videoError = ''));
    await page.getByRole('button', { name: 'Загрузить и расшифровать', exact: true }).click();
    await page.locator('#videoSource:not([hidden])').waitFor();
    check(
      await page.evaluate(() =>
        qa.calls.some((c) => c.action === 'importVideo' && c.args.summarize && !c.args.diarize)
      ),
      'video import submits pipeline options'
    );
    check(
      (await page.locator('#jobStatus').innerText()).includes('Сохраняем звук'),
      'video downloading state'
    );
    assert.equal(await page.locator('#videoPlatform').innerText(), 'Видео по ссылке');
    await a11y('video-download');
    await page.getByRole('button', { name: 'Остановить обработку', exact: true }).click();
    await page.getByRole('button', { name: 'Остановить', exact: true }).click();
    await page.waitForFunction(() => qa.calls.some((c) => c.action === 'cancel'));
    await page.waitForFunction(() =>
      document.querySelector('#jobStatus').textContent.includes('Повторить импорт')
    );
    check(true, 'video cancellation is recoverable');
    await page.getByRole('button', { name: 'Повторить импорт', exact: true }).click();
    await page.waitForFunction(() => qa.calls.some((c) => c.action === 'process'));
    check(true, 'video retry uses existing recording');
    await page.evaluate(() => {
      Object.assign(qa.meeting, {
        state: 'interrupted',
        detail:
          'Импорт видео прерван: Не удалось запустить встроенный загрузчик. Обновите Pocket [VIDEO_METADATA, yt-dlp 2] · ERROR: [youtube] no such option: <img src=x onerror="window.attacker=true">'
      });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.waitForFunction(() =>
      document.querySelector('#jobStatus').textContent.includes('VIDEO_METADATA, yt-dlp 2')
    );
    assert.doesNotMatch(await page.locator('#jobStatus').innerText(), /youtube|youtu\.be|ютуб/i);
    check(
      (await page.getByRole('button', { name: 'Повторить импорт', exact: true }).isVisible()) &&
        (await page.locator('#jobStatus img').count()) === 0,
      'loader diagnosis is visible and escaped'
    );
    await page.evaluate(() => {
      Object.assign(qa.meeting, {
        state: 'done',
        asr_done: 1,
        samples: 1600000,
        turnCount: 3,
        summary: '## Кратко\n- Дату встречи пока не согласовали. [#1]',
        summaryTag: 'video-summary'
      });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.locator('.source-ref').first().waitFor();
    await page.locator('.source-ref').first().click();
    await page.waitForFunction(
      () => document.querySelector('#transcriptTab').getAttribute('aria-selected') === 'true'
    );
    check(
      await page.locator('#sheet').isHidden(),
      'video citation shows its transcript without opening a sheet'
    );
    await page.evaluate(() => { qa.position = 12345; });
    await page.waitForFunction(() => Number(document.querySelector('#seek').value) === 12345);
    check(
      await page.evaluate(() => !qa.calls.some((c) => c.action === 'openVideo')),
      'moving the local playhead never opens an external site'
    );
    await page.locator('#videoSource').getByRole('button', { name: 'Открыть видео', exact: true }).click();
    check(
      await page.evaluate(() => qa.calls.some((c) => c.action === 'openVideo' && c.args.position === 12345)),
      'external video opening uses the current position after an explicit tap'
    );
    await page.evaluate(() => {
      qa.sourcePage = {
        offset: 0,
        total: 84,
        turns: [
          {
            index: 65,
            start: 65000,
            end: 66000,
            speaker: 1,
            name: 'Бабич',
            text: 'Встречу предложили провести в среду, но дату ещё не согласовали.'
          },
          {
            index: 66,
            start: 66000,
            end: 67000,
            speaker: 2,
            name: 'Песков',
            text: 'До согласования точную дату называть рано.'
          }
        ]
      };
      Object.assign(qa.meeting, {
        summary:
          '## Кратко\n- Фрагмент про Пескова и Токаева [#66] [#66] [#66]\n- Фрагмент про Бабича и Пескова [#65] [#65] [#65]',
        summaryTag: 'reported-defect',
        summaryNeedsUpdate: true,
        turnCount: 84
      });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.locator('#summaryTab').click();
    await page.waitForFunction(() =>
      document.querySelector('#summaryContent').textContent.includes('Фрагмент про Пескова')
    );
    check(
      (await page.locator('.source-ref').count()) === 2,
      'legacy repeated source numbers are deduplicated per point'
    );
    check(
      await page.getByRole('button', { name: 'Обновить итоги', exact: true }).isVisible(),
      'outdated video summary offers visible one-click update without re-transcribing'
    );

    await page.locator('.source-ref').first().click();
    await page.locator('.turn[data-index="66"]').waitFor();
    check(
      (await page.locator('#sheet').isHidden()) &&
        (await page.locator('.turn[data-index="66"] .turn-text').innerText()) ===
          'До согласования точную дату называть рано.',
      'reported citation opens the actual numbered transcript turn'
    );
    await page.locator('#summaryTab').click();
    const priorAsr = await page.evaluate(() => qa.calls.filter((c) => c.action === 'process').length);
    await page.getByRole('button', { name: 'Обновить итоги', exact: true }).click();
    await page.waitForFunction(
      () =>
        qa.meeting.state === 'summarizing' &&
        qa.calls.some((c) => c.action === 'summarize' && c.args.restart === true)
    );
    check(
      (await page.evaluate(() => qa.calls.filter((c) => c.action === 'process').length)) === priorAsr,
      'update reuses the transcript without rerunning ASR'
    );
    await page.getByText('Предыдущий конспект', { exact: true }).waitFor();
    check(
      (await page.locator('#summaryContent').innerText()).includes('Фрагмент про Пескова'),
      'the existing summary is readable during replacement'
    );
    await page.evaluate(() => {
      Object.assign(qa.meeting, {
        state: 'interrupted',
        summaryPending: true,
        detail: 'Конспект остановлен. Промежуточные заметки сохранены.'
      });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.getByRole('button', { name: 'Продолжить конспект', exact: true }).waitFor();
    check(
      (await page.locator('#summaryContent .source-ref').count()) === 2 &&
        (await page.getByRole('button', { name: 'Обновить итоги', exact: true }).count()) === 0,
      'cancel preserves citations and offers resume without forcing a restart'
    );
    await page.getByRole('button', { name: 'Продолжить конспект', exact: true }).click();
    await page.waitForFunction(
      () =>
        qa.meeting.state === 'summarizing' &&
        qa.calls.filter((c) => c.action === 'summarize').slice(-1)[0].args.restart === false
    );
    await page.evaluate(() => {
      qa.meeting.summaryPending = false;
      qa.sourcePage = {
        offset: 100,
        total: 184,
        turns: [
          {
            index: 166,
            start: 166000,
            end: 167000,
            speaker: 1,
            name: 'Автор',
            text: 'Конкретный вывод на второй странице расшифровки.'
          }
        ]
      };
      Object.assign(qa.meeting, {
        summary: '## Кратко\n- Конкретный вывод со второй страницы. [#166]',
        summaryTag: 'second-page',
        state: 'done',
        summaryNeedsUpdate: false,
        turnCount: 184
      });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.locator('#summaryTab').click();
    await page.getByRole('button', { name: 'Открыть реплику 166', exact: true }).click();
    await page.locator('.turn[data-index="166"]').waitFor();
    const beforeRefresh = await page.evaluate(
      () => qa.calls.filter((c) => c.action === 'turns' && c.args.offset === 100).length
    );
    await page.evaluate(() => window.StudioEvents({ type: 'resume', data: {} }));
    await page.waitForFunction(
      (n) => qa.calls.filter((c) => c.action === 'turns' && c.args.offset === 100).length > n,
      beforeRefresh
    );
    check(
      await page.locator('.turn[data-index="166"]').isVisible(),
      'source page survives metadata refresh without returning to the first 100 turns'
    );
    await page.locator('#summaryTab').click();
    await page.getByRole('button', { name: 'Создать заново', exact: true }).click();
    await page.waitForFunction(
      () =>
        qa.meeting.state === 'summarizing' &&
        qa.calls.some((c) => c.action === 'summarize' && c.args.restart === true)
    );
    check(true, 'existing poor summaries can be regenerated directly from the summary');
    await page.evaluate(() => {
      qa.sourcePage = null;
      Object.assign(qa.meeting, {
        state: 'done',
        summary: '## Кратко\n- Дату встречи пока не согласовали. [#1]',
        summaryTag: 'regenerated',
        summaryNeedsUpdate: false,
        turnCount: 3
      });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.waitForFunction(() =>
      document.querySelector('#summaryContent').textContent.includes('Дату встречи пока не согласовали.')
    );
    check(
      (await page.getByRole('button', { name: 'Обновить итоги', exact: true }).count()) === 0,
      'updated takeaways remove the update prompt'
    );
    await page.waitForFunction(() => document.querySelector('#toast').hidden);
    await page.getByRole('button', { name: 'Создать заново', exact: true }).scrollIntoViewIfNeeded();
    await page.screenshot({ path: out + '/video-summary-fixed.png' });
    await a11y('video-summary-fixed');
    await page.locator('#detailBack').click();
    await page.evaluate(() => (qa.noModel = true));
    await page.evaluate(() =>
      window.StudioEvents({ type: 'videoLink', data: { url: 'https://rutube.ru/video/example' } })
    );
    await page.waitForFunction(
      () =>
        !document.querySelector('#videoAutoSummary').disabled &&
        document.querySelector('#videoUrl').value.includes('rutube')
    );
    check(
      (await page.locator('#videoAutoSummary').isChecked()) &&
        (await page.locator('#sheetContent').textContent()).includes('Без языковой модели'),
      'shared video has offline excerpts without a model'
    );
    await page.setViewportSize({ width: 320, height: 640 });
    await page.evaluate(() => {
      document.documentElement.style.fontSize = '130%';
      PocketTheme.set('dark');
    });
    check(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      'video form small screen large text fits'
    );
    await page.screenshot({ path: out + '/video-import-dark-large.png' });
    await a11y('video-import-dark-large');
    await page.locator('#videoAutoSummary').uncheck();
    check(
      (await page.locator('#sheetContent').textContent()).includes('только расшифровку'),
      'explicit transcript only mode'
    );
    await page.getByRole('button', { name: 'Загрузить и расшифровать', exact: true }).click();
    await page.locator('#videoSource:not([hidden])').waitFor();
    check(
      await page.evaluate(() =>
        qa.calls.some((c) => c.action === 'importVideo' && !c.args.summarize && c.args.url.includes('rutube'))
      ),
      'transcription-only share import'
    );
    await page.evaluate(() => {
      Object.assign(qa.meeting, {
        state: 'ready',
        asr_done: 1,
        turnCount: 9,
        summary: '',
        summaryTag: 'quick-start',
        summaryPending: false,
        summaryCheckpoint: false,
        has_summary: false,
        samples: 56000
      });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    await page.locator('#summaryTab').click();
    const quick = page.getByRole('button', { name: 'Ключевые реплики', exact: true });
    await quick.waitFor();
    const primary = page.locator('#summaryContent button.primary');
    const modelAction = page.getByRole('button', { name: 'Конспект с моделью', exact: true });
    check((await primary.textContent()) === 'Ключевые реплики', 'first install favors the ready action');
    await modelAction.click();
    await page.locator('#sheetContent').getByText('Добавить модель', { exact: true }).waitFor();
    await page.keyboard.press('Escape');
    await page.locator('#sheetOverlay').waitFor({ state: 'hidden' });
    await page.evaluate(() => {
      qa.noModel = false;
      window.StudioEvents({ type: 'configChanged', data: {} });
    });
    await primary.filter({ hasText: 'Создать конспект' }).waitFor();
    check((await quick.count()) === 1, 'model selection keeps quick excerpts available');
    await page.evaluate(() => {
      qa.noModel = true;
      qa.calls.length = 0;
      window.StudioEvents({ type: 'configChanged', data: {} });
    });
    await primary.filter({ hasText: 'Ключевые реплики' }).waitFor();
    check(
      await page.evaluate(() => !qa.calls.some((c) => c.action === 'config' || c.action === 'summarize')),
      'model availability uses the existing snapshot without loading all settings or starting work'
    );
    await quick.scrollIntoViewIfNeeded();
    await page.waitForFunction(() => document.querySelector('#toast').hidden);
    await page.screenshot({ path: out + '/quick-choice.png' });
    await a11y('quick-choice');
    await quick.click();
    await page.waitForFunction(() =>
      qa.calls.some((c) => c.action === 'summarize' && c.args.highlights === true && !c.args.restart)
    );
    check(await page.locator('#sheetOverlay').isHidden(), 'quick action avoids downloading a model');
    await page.evaluate(() => {
      Object.assign(qa.meeting, {
        state: 'done',
        asr_done: 1,
        turnCount: 9,
        summary: '## Кратко\n- Выставку откроют в пятницу. [#1]',
        summaryTag: 'quick-summary',
        highlights: true,
        has_summary: true
      });
      window.StudioEvents({ type: 'resume', data: {} });
    });
    // The selection button and the completed view share their visible name.
    await page
      .locator('#summaryContent .summary-label')
      .getByText('Ключевые реплики', { exact: true })
      .waitFor();
    check(
      (await page.locator('#summaryContent .source-ref').count()) === 1 &&
        (await page.getByRole('button', { name: 'Конспект с моделью', exact: true }).count()) === 1,
      'extract has source navigation and optional upgrade'
    );
    await page.waitForFunction(() => document.querySelector('#toast').hidden);
    await page.screenshot({ path: out + '/quick-video.png' });
    await a11y('quick-video');
    await page.evaluate(() => {
      Object.assign(qa.meeting, {
        state: 'interrupted',
        asr_done: 1,
        summary: '',
        summaryTag: 'quick-retry',
        summaryCheckpoint: true,
        highlights: false,
        has_summary: false
      });
      window.StudioEvents({ type: 'resume', data: {} });
      qa.calls.length = 0;
    });
    await quick.click();
    await page.getByText('Выбрать реплики вместо конспекта?', { exact: true }).waitFor();
    check(
      await page.evaluate(() => !qa.calls.some((c) => c.action === 'summarize')),
      'paused model work requires explicit replacement'
    );
    await page.getByRole('button', { name: 'Выбрать реплики', exact: true }).click();
    await page.waitForFunction(() =>
      qa.calls.some((c) => c.action === 'summarize' && c.args.highlights && c.args.restart)
    );
    fs.writeFileSync(out + '/accessibility.json', JSON.stringify(accessibility, null, 2));
    check(
      accessibility.every((r) => r.violations.length === 0),
      'accessibility violations: ' + JSON.stringify(accessibility.filter((r) => r.violations.length))
    );
    check(errors.length === 0, 'no JavaScript errors: ' + errors.join('; '));
    await require('./test-notes-ui.cjs')();
    console.log('Studio UI checks passed:', checks);
  } finally {
    await browser.close();
    server.close();
  }
})().catch((e) => {
  console.error(e);
  process.exit(1);
});
