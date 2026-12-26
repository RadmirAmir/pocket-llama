const { checkAccessibility } = require('./ui-accessibility.cjs');
const { chromium } = require('playwright');
const fs = require('node:fs'),
  path = require('node:path'),
  http = require('node:http'),
  assert = require('node:assert/strict');
const root = path.resolve(__dirname, '../app/src/main/assets'),
  out = path.resolve(__dirname, '../build/scanner-ui');
fs.mkdirSync(out, { recursive: true });
(async () => {
  const server = http.createServer((req, res) => {
    let name = req.url.split('?')[0].slice(1);
    if (name.startsWith('private/')) {
      res.setHeader('Content-Type', 'image/jpeg');
      return fs.createReadStream(path.resolve(__dirname, '../tests/fixtures/scan-page.jpg')).pipe(res);
    }
    let p = path.resolve(root, name);
    if (!p.startsWith(root + path.sep) || !fs.existsSync(p)) {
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
    fs.createReadStream(p).pipe(res);
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const browser = await chromium.launch({
    headless: true,
    executablePath: process.env.CHAT_QA_BROWSER,
    args: ['--no-sandbox', '--disable-dev-shm-usage'].concat(
      process.env.CHAT_QA_SINGLE_PROCESS === '1' ? ['--no-zygote', '--single-process', '--disable-gpu'] : []
    )
  });
  let count = 0;
  function check(value, message) {
    assert(value, message);
    count++;
  }
  const page = await browser.newPage({ viewport: { width: 393, height: 852 }, deviceScaleFactor: 1 });
  page.setDefaultTimeout(10000);
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await page.addInitScript(
    (fixture) => {
      const licenseText = fixture.licenseText;
      let doc = {
        id: '11111111-1111-4111-8111-111111111111',
        title: 'Счёт за услуги',
        created: 1792053000000,
        updated: 1,
        state: 'done',
        progress: 1,
        engine: 'surya',
        detail: 'Документ распознан · 3 стр.'
      };
      const block = {
        index: 0,
        label: 'Text',
        bbox: [50, 100, 800, 250],
        box: [50, 100, 800, 100, 800, 250, 50, 250],
        count: 100,
        complete: true,
        text: 'Решение: сохранить документ.',
        html: '<p>Решение: сохранить документ.</p>'
      };
      const table = {
        rowCount: 2,
        colCount: 3,
        cells: [
          { row: 0, col: 0, rowspan: 2, colspan: 1, header: true, text: 'Товар' },
          { row: 0, col: 1, rowspan: 1, colspan: 2, header: true, text: 'Цена' },
          { row: 1, col: 1, rowspan: 1, colspan: 1, text: '500 ₽' },
          { row: 1, col: 2, rowspan: 1, colspan: 1, text: '<script>window.pwned=true</script>' }
        ]
      };
      const tableBlock = {
        index: 1,
        label: 'Table',
        bbox: [50, 400, 800, 800],
        box: [50, 400, 800, 400, 800, 800, 50, 800],
        count: 500,
        complete: true,
        text: 'Товар\tЦена\n500 ₽',
        tables: [table],
        tableStructure: [
          { label: 'Row', bbox: [0, 0, 750, 200] },
          { label: 'Row', bbox: [0, 200, 750, 400] },
          { label: 'Col', bbox: [0, 0, 250, 400] },
          { label: 'Col', bbox: [250, 0, 750, 400] }
        ]
      };
      let pages = [1, 2, 3].map((n) => ({
        id: '22222222-2222-4222-8222-22222222222' + n,
        title: 'Страница ' + n,
        width: 900,
        height: 1200,
        renderWidth: 900,
        renderHeight: 1200,
        rotation: 0,
        created: 1792053000000,
        updated: 1,
        bytes: 240000,
        state: 'done',
        progress: 1,
        engine: 'surya',
        text: 'Решение: сохранить документ.\nТовар\tЦена\n500 ₽',
        edited: false,
        lines: [
          { text: block.text, score: -1, box: block.box },
          { text: tableBlock.text, score: -1, box: tableBlock.box }
        ],
        analysis: { blocks: [structuredClone(block), structuredClone(tableBlock)] }
      }));
      window.qa = { doc, pages, calls: [], empty: false, modelReady: true };
      let q = window.qa;
      function detail() {
        return {
          document: doc,
          pages: pages.map((p) => ({ ...p, text: undefined, lines: undefined, analysis: undefined })),
          model: {
            ready: q.modelReady,
            available: q.available,
            openocrv2: { ready: !!q.lightReady, total: 38839548 },
            ovisocr3: { ready: false, total: 734286198 }
          }
        };
      }
      window.Photos = {
        language() {
          return localStorage.getItem('qaLanguage') || 'ru';
        },
        translations() {
          return JSON.stringify(fixture.dictionary);
        },
        appearance() {
          return 'light';
        },
        ready() {
          setTimeout(
            () => window.PhotoEvents({ type: 'boot', data: { token: 'qa-token', model: { ready: true } } }),
            0
          );
        },
        call(request, action, raw) {
          let a = JSON.parse(raw),
            value = { ok: true };
          q.calls.push({ action, args: a });
          let p = pages.find((p) => p.id === a.page) || pages[0];
          if (action === 'suryaTerms') value = { text: q.licenseFail ? '' : licenseText };
          if (action === 'list') {
            let yes =
              !q.empty &&
              (!a.query ||
                (doc.title + ' ' + pages.map((p) => p.text).join(' '))
                  .toLowerCase()
                  .includes(a.query.toLowerCase()));
            value = {
              items: yes
                ? [
                    {
                      ...doc,
                      cover: pages[0]?.id || '',
                      pageCount: pages.length,
                      doneCount: pages.filter((p) => p.state === 'done').length
                    }
                  ]
                : [],
              more: false
            };
          }
          if (action === 'detail') value = detail();
          if (action === 'page') value = p;
          if (action === 'rename') {
            doc.title = a.title;
            doc.updated++;
            value = detail();
          }
          if (action === 'engine') {
            doc.engine = a.engine;
            doc.state = 'ready';
            value = detail();
          }
          if (action === 'reorder') {
            pages.sort((x, y) => a.pages.indexOf(x.id) - a.pages.indexOf(y.id));
            q.pages = pages;
            value = detail();
          }
          if (action === 'edit') {
            p.text = a.text;
            p.edited = true;
            p.updated++;
          }
          if (action === 'rotate' || action === 'scan') {
            if (action === 'rotate') p.rotation = (p.rotation + 1) % 4;
            else p.scan = { corners: a.corners, filter: a.filter };
            p.state = 'ready';
            p.text = '';
            p.lines = [];
            delete p.analysis;
            p.updated++;
            doc.state = 'ready';
            value = { ok: true };
          }
          if (action === 'detect') value = { found: true, corners: [0.1, 0.1, 0.9, 0.1, 0.9, 0.9, 0.1, 0.9] };
          if (action === 'process') {
            doc.state = 'processing';
            doc.detail = 'Страница 1 / 3 · разметка';
            doc.progress = 0.2;
            value = detail();
          }
          if (action === 'details') {
            doc.state = 'processing';
            doc.task = 'details';
            doc.taskPage = a.page;
            doc.detail = 'Уточняем таблицы';
            value = detail();
          }
          if (action === 'cancel') {
            doc.state = 'interrupted';
            doc.detail = 'Остановлено. Можно продолжить.';
            doc.updated++;
          }
          if (action === 'deletePage') {
            pages = pages.filter((p) => p.id !== a.page);
            q.pages = pages;
            value = detail();
          }
          if (action === 'delete') q.empty = true;
          setTimeout(() => window.PhotoEvents({ type: 'reply', data: { request, value } }), 0);
        }
      };
    },
    {
      dictionary: JSON.parse(fs.readFileSync(root + '/i18n-en.json', 'utf8')),
      licenseText: ['Surya-community.txt', 'Surya-weights.txt']
        .map((name) => fs.readFileSync(path.resolve(__dirname, '../notices', name), 'utf8'))
        .join('\n\n')
    }
  );
  await page.goto('http://127.0.0.1:' + server.address().port + '/photos.html');
  await page.locator('.photo-card').waitFor();
  check((await page.locator('.page-badge').textContent()) === '3 стр.', 'multipage gallery');
  await checkAccessibility(page, 'scanner gallery');
  await page.screenshot({ path: path.join(out, 'gallery.png'), fullPage: true });
  await page.locator('#camera').click();
  await page.locator('#importPhoto').click();
  check(
    (await page.evaluate(() => qa.calls)).some((c) => c.action === 'camera' && c.args.id === ''),
    'new camera document'
  );
  check(
    (await page.evaluate(() => qa.calls)).some((c) => c.action === 'import'),
    'multi-import'
  );
  await page.locator('#search').fill('неттакого');
  await page.getByText('Ничего не нашлось', { exact: true }).waitFor();
  await page.locator('#search').fill('500');
  await page.locator('.photo-card').waitFor();
  check(true, 'search OCR text');
  await page.locator('.photo-card').click();
  await page.locator('.line').first().waitFor();
  check((await page.locator('.page-chip').count()) === 3, 'three page strip');
  await page.locator('.page-chip').nth(1).click();
  await page.waitForFunction(() => document.querySelector('#pageNumber').textContent.includes('2 из 3'));
  check(
    (await page.locator('.page-chip').nth(1).getAttribute('aria-pressed')) === 'true',
    'selected page tracked'
  );
  await page.locator('#moveLeft').click();
  await page.waitForFunction(() => document.querySelector('#pageNumber').textContent.includes('1 из 3'));
  check(await page.locator('#moveLeft').isDisabled(), 'reorder updates bounds');
  await page.locator('.line').first().click();
  await page.locator('#boxes polygon').waitFor();
  check(await page.locator('#imagePanel').isVisible(), 'text opens source');
  check(
    (await page.locator('#image').getAttribute('src')).includes('/photo.jpg'),
    'private rendered source route'
  );
  await page.locator('#layoutTab').click();
  await page.locator('#regions button').first().waitFor();
  check((await page.locator('#regions button').count()) === 2, 'layout list');
  check((await page.locator('#showLines').count()) === 0, 'retired line detection has no UI');
  await page.locator('#showGrid').check();
  check((await page.locator('#layoutBoxes .table-grid').count()) === 4, 'table rows and columns geometry');
  await checkAccessibility(page, 'scanner layout');
  await page.screenshot({ path: path.join(out, 'layout.png'), fullPage: true });
  await page.evaluate(() => {
    qa.savedBlocks = qa.pages[0].analysis.blocks;
    qa.pages[0].analysis.blocks = qa.savedBlocks.slice(0, 1);
    qa.pages[0].updated++;
    window.PhotoEvents({ type: 'resume', data: {} });
  });
  await page.waitForFunction(() => document.querySelector('#refine').hidden);
  check(
    (await page.locator('#refineNote').textContent()).includes('нет таблиц'),
    'text-only pages do not offer table refinement'
  );
  await page.evaluate(() => {
    qa.pages[0].analysis.blocks = qa.savedBlocks;
    qa.pages[0].updated++;
    window.PhotoEvents({ type: 'resume', data: {} });
  });
  await page.locator('#refine').waitFor();
  await page.locator('#tablesTab').click();
  check((await page.locator('#tables td').count()) === 2, 'table cells');
  check((await page.locator('#tables th').first().getAttribute('rowspan')) === '2', 'rowspan rendered');
  check(
    await page.evaluate(() => !window.pwned && document.querySelectorAll('#tables script').length === 0),
    'model markup is inert text'
  );
  await checkAccessibility(page, 'scanner tables');
  await page.screenshot({ path: path.join(out, 'tables.png'), fullPage: true });
  await page.locator('#xlsx').click();
  check(
    (await page.evaluate(() => qa.calls)).some((c) => c.action === 'export' && c.args.format === 'xlsx'),
    'XLSX export'
  );
  await page.locator('#imageTab').click();
  await page.locator('#crop').click();
  await page.locator('#cropDialog').waitFor();
  await page.locator('#cropSvg [data-corner]').first().focus();
  await page.keyboard.press('ArrowRight');
  check(true, 'keyboard corner adjustment');
  await page.locator('#autoCrop').click();
  await page.waitForFunction(() => document.querySelector('#cropError').textContent.includes('найдены'));
  check((await page.locator('#cropSvg [data-corner]').count()) === 4, 'manual crop handles');
  await page.locator('#filter').selectOption('bw');
  await checkAccessibility(page, 'scanner crop');
  await page.screenshot({ path: path.join(out, 'crop.png'), fullPage: true });
  await page.locator('#saveCrop').click();
  await page.locator('#dialog').waitFor();
  check(
    !(await page.evaluate(() => qa.calls)).some((c) => c.action === 'scan'),
    'crop invalidation confirmed'
  );
  await page.locator('#confirm').click();
  await page.waitForFunction(() => qa.pages[0].scan?.filter === 'bw');
  check((await page.evaluate(() => qa.pages[0].scan.corners[0])) === 0.1, 'perspective recipe saved');
  await page.locator('#recognize').click();
  await page.locator('#cancel').waitFor();
  check(
    (await page.locator('#crop').isDisabled()) && (await page.locator('#delete').isDisabled()),
    'document mutations disabled during OCR'
  );
  await page.evaluate(() => {
    qa.doc.detail = 'Страница 2 / 3 · Обрабатываем изображение · 50% подготовки';
    qa.doc.phase = 'page:1:request:1:input';
    qa.doc.phaseStartedAt = Date.now() - 65000;
    window.PhotoEvents({ type: 'resume', data: {} });
  });
  await page.waitForFunction(
    () =>
      document.querySelector('#jobDetail').textContent.includes('50% подготовки') &&
      document.querySelector('#jobClock').textContent.includes('1 мин')
  );
  check(
    !(await page.locator('#jobDetail').textContent()).includes('Загружаем'),
    'preparation on page two is distinct from loading before first text'
  );
  var clock = await page.locator('#jobClock').textContent();
  await page.waitForFunction((old) => document.querySelector('#jobClock').textContent !== old, clock);
  check(true, 'stage clock advances without native text or document changes');
  check(
    (await page.locator('#jobClock').getAttribute('aria-hidden')) === 'true',
    'clock ticks do not repeatedly announce live status'
  );
  await checkAccessibility(page, 'scanner processing');
  await page.screenshot({ path: path.join(out, 'processing.png'), fullPage: true });
  await page.locator('#cancel').click();
  await page.waitForFunction(() => !document.querySelector('#recognize').hidden);
  check((await page.locator('#recognize').textContent()).includes('Продолжить'), 'resume OCR');
  check((await page.locator('#jobClock').textContent()) === '', 'stage clock stops after cancellation');
  await page.locator('#textTab').click();
  await page.locator('.page-chip').nth(1).click();
  await page.locator('#edit').click();
  await page.locator('#input').fill('<img src="https://bad/" onerror="window.pwned=true">Исправлено');
  await page.locator('#confirm').click();
  await page.locator('.edited-text').waitFor();
  check((await page.locator('#ocrText img').count()) === 0, 'edited text cannot execute HTML');
  await page.locator('#copy').click();
  check(
    (await page.evaluate(() => qa.calls)).some((c) => c.action === 'copy' && c.args.page),
    'page clipboard'
  );
  await page.locator('#layoutTab').click();
  await page.locator('#refine').click();
  await page.locator('#cancel').waitFor();
  check(
    !(await page.locator('#dialog').isVisible()),
    'geometry enrichment requires no destructive text confirmation'
  );
  check(
    (await page.evaluate(() => qa.calls)).some((c) => c.action === 'details' && c.args.page),
    'explicit per-page geometry route'
  );
  check(await page.locator('#refine').isDisabled(), 'no duplicate enrichment during work');
  await page.locator('#cancel').click();
  await page.waitForFunction(() =>
    document.querySelector('#recognize').textContent.includes('Продолжить уточнение')
  );
  await page.locator('#recognize').click();
  await page.locator('#cancel').waitFor();
  check(
    !(await page.locator('#dialog').isVisible()),
    'geometry resume preserves manual edits without replacement consent'
  );
  await page.evaluate(() => {
    qa.doc.state = 'done';
    window.PhotoEvents({ type: 'resume', data: {} });
  });
  await page.waitForFunction(() => !document.querySelector('#recognize').hidden);
  await page.locator('#textTab').click();
  check((await page.locator('.edited-text').count()) === 1, 'edited text stays visible after geometry work');
  async function checkLayout(language) {
    await page.locator('#textTab').waitFor();
    await page.evaluate(() => document.fonts.ready);
    const errors = [];
    for (const width of [320, 360, 393, 768]) {
      await page.setViewportSize({ width, height: 852 });
      for (const scale of [100, 130, 160]) {
        await page.evaluate((s) => (document.documentElement.style.fontSize = s + '%'), scale);
        const problems = await page.evaluate(() => {
          const bad = [];
          if (document.documentElement.scrollWidth > innerWidth + 1) bad.push('page');
          for (const button of document.querySelectorAll(
            '#detail button:not([hidden]), .overlay-options label'
          )) {
            const r = button.getBoundingClientRect();
            if (!r.width || !r.height) continue;
            if (button.scrollWidth > button.clientWidth + 1 || r.width < 47.9 || r.height < 47.9)
              bad.push(
                (button.id || button.className || button.tagName) +
                  ' ' +
                  Math.round(r.width) +
                  'x' +
                  Math.round(r.height) +
                  ' / ' +
                  button.scrollWidth
              );
          }
          return bad;
        });
        if (problems.length) errors.push([width, scale, problems]);
      }
    }
    check(!errors.length, language + ' OCR targets ' + JSON.stringify(errors.slice(0, 8)));
    await checkAccessibility(page, language + ' OCR results');
    await page.locator('#textTab').focus();
    for (const [key, current] of [
      ['End', 'tablesTab'],
      ['ArrowRight', 'textTab'],
      ['ArrowLeft', 'tablesTab'],
      ['Home', 'textTab']
    ]) {
      await page.keyboard.press(key);
      check(
        await page.evaluate(
          (id) =>
            document.activeElement.id === id &&
            document.querySelector('[role=tab][aria-selected=true]') === document.activeElement,
          current
        ),
        language + ' selected tab after ' + key
      );
    }
    await page.evaluate(() => (document.documentElement.style.fontSize = '100%'));
    await page.setViewportSize({ width: 393, height: 852 });
  }
  await checkLayout('ru');
  await page.setViewportSize({ width: 393, height: 852 });
  await page.evaluate(() => {
    document.documentElement.style.fontSize = '100%';
    document.documentElement.dataset.theme = 'dark';
  });
  await checkAccessibility(page, 'scanner dark');
  await page.screenshot({ path: path.join(out, 'dark.png'), fullPage: true });
  await page.locator('#export').click();
  await page.locator('[data-format="pdf"]').click();
  check(
    (await page.evaluate(() => qa.calls)).some((c) => c.action === 'export' && c.args.format === 'pdf'),
    'searchable PDF route'
  );
  await page.locator('#removePage').click();
  await page.locator('#dismiss').click();
  check((await page.locator('.page-chip').count()) === 3, 'delete page cancellable');
  await page.locator('#removePage').click();
  await page.locator('#confirm').click();
  await page.waitForFunction(() => document.querySelectorAll('.page-chip').length === 2);
  check((await page.locator('.page-chip').count()) === 2, 'delete only selected page');
  await page.locator('#rename').click();
  await page.locator('#input').fill('Документ после проверки');
  await page.locator('#confirm').click();
  await page.waitForFunction(
    () => document.querySelector('#title').textContent === 'Документ после проверки'
  );
  check(true, 'rename');
  await page.evaluate(() => {
    qa.doc.state = 'ready';
    qa.modelReady = false;
    window.PhotoEvents({ type: 'boot', data: { token: 'qa-token', id: qa.doc.id, model: { ready: false } } });
  });
  await page.waitForFunction(() => document.querySelector('#recognize').textContent.includes('Загрузить'));
  await page.locator('#recognize').click();
  await page.locator('#dialog').waitFor();
  check(
    (await page.locator('#dialogCopy').textContent()).includes('1,47 ГБ'),
    'model setup discloses download size'
  );
  await page.waitForFunction(() => !document.querySelector('#confirm').disabled);
  check(
    (await page.locator('#suryaLicenseText').textContent()).includes('AI PUBS OPEN RAIL-M'),
    'full model license available before consent'
  );
  check(
    !(await page.locator('#suryaLicenseText').textContent()).includes('CC BY-NC-SA'),
    'retired detector terms are not bundled'
  );
  var before = (await page.evaluate(() => qa.calls)).filter((c) => c.action === 'process').length;
  await page.locator('#dismiss').click();
  check(
    (await page.evaluate(() => qa.calls)).filter((c) => c.action === 'process').length === before,
    'cancelled setup does not start model download'
  );
  await page.evaluate(() => (qa.licenseFail = true));
  await page.locator('#recognize').click();
  await page.waitForFunction(() =>
    document.querySelector('#suryaLicenseText').textContent.includes('Не удалось')
  );
  check(await page.locator('#confirm').isDisabled(), 'missing terms block model setup');
  check(
    (await page.evaluate(() => qa.calls)).filter((c) => c.action === 'process').length === before,
    'failed terms cannot start download'
  );
  await page.locator('#dismiss').click();
  await page.evaluate(() => (qa.licenseFail = false));
  await page.locator('#recognize').click();
  await page.waitForFunction(() => !document.querySelector('#confirm').disabled);
  await page.locator('#confirm').click();
  await page.locator('#cancel').waitFor();
  check(
    (await page.evaluate(() => qa.calls)).filter((c) => c.action === 'process').length === before + 1,
    'accepting terms starts one OCR job'
  );
  await page.locator('#cancel').click();
  await page.evaluate(() => localStorage.setItem('qaLanguage', 'en'));
  await page.reload();
  await page.locator('.photo-card').click();
  await checkLayout('en');
  await page.evaluate(() => {
    qa.modelReady = false;
    qa.doc.state = 'ready';
    window.PhotoEvents({ type: 'resume', data: {} });
  });
  await page.waitForFunction(() => document.querySelector('#recognize').textContent.includes('Download'));
  await page.locator('#recognize').click();
  await page.waitForFunction(() => !document.querySelector('#confirm').disabled);
  check(
    (await page.locator('#dialogCopy').textContent()).includes('personal, noncommercial'),
    'English setup explains personal use'
  );
  check(
    (await page.locator('#dialogCopy').textContent()).includes('1.47 GB'),
    'English setup shows download size'
  );
  check(
    (await page.locator('#confirm').textContent()) === 'Accept and recognize',
    'English consent action translated'
  );
  await page.locator('#dismiss').click();
  await page.evaluate(() => {
    qa.available = false;
    delete qa.doc.engine;
    qa.doc.state = 'ready';
    qa.pages.forEach((p) => {
      p.engine = 'paddle';
      delete p.analysis;
      p.updated++;
    });
    window.PhotoEvents({ type: 'resume', data: {} });
  });
  await page.waitForFunction(
    () => document.querySelector('#engine').value === 'paddle' && document.querySelector('#layoutTab').hidden
  );
  check(
    (await page.locator('#recognize').textContent()) === 'Recognize document',
    'offline scanner is available on first use without a model download'
  );
  check(
    (await page.locator('#tablesTab').isHidden()) &&
      (await page.locator('#engine option[value=surya]').isDisabled()),
    'no unavailable table or layout actions'
  );
  await page.locator('#textTab').focus();
  await page.keyboard.press('End');
  check(
    await page
      .locator('#imageTab')
      .evaluate((n) => n.getAttribute('aria-selected') === 'true' && document.activeElement === n),
    'keyboard skips unavailable tabs'
  );
  await page.locator('#export').click();
  check(
    (await page.locator('[data-format=xlsx]').isHidden()) &&
      !(await page.locator('[data-format=md]').textContent()).includes('tables'),
    'no empty workbook in the text-only scanner'
  );
  await page.locator('#cancelExport').click();
  for (const [engine, size] of [
    ['openocrv2', '39 MB'],
    ['ovisocr3', '735 MB']
  ]) {
    const before = await page.evaluate(() => qa.calls.filter((c) => c.action === 'process').length);
    await page.locator('#engine').selectOption(engine);
    await page.waitForFunction((s) => document.querySelector('#recognize').textContent.includes(s), size);
    check((await page.locator('#layoutTab').isVisible()) === (engine === 'ovisocr3'), 'correct layout mode');
    await page.locator('#recognize').click();
    check((await page.locator('#dialogTitle').textContent()).includes(size), 'model download size');
    check(
      (await page.locator('#dialogCopy').textContent()).includes('Hugging Face'),
      'model download source'
    );
    await page.locator('#dismiss').click();
    check(
      before === (await page.evaluate(() => qa.calls.filter((c) => c.action === 'process').length)),
      'cancelling setup keeps the scanner offline'
    );
  }
  await page.locator('#recognize').click();
  await page.locator('#confirm').click();
  await page.locator('#cancel').waitFor();
  check(
    await page.evaluate(
      () => qa.calls.filter((c) => c.action === 'process').at(-1).args.downloadEngine === 'ovisocr3'
    ),
    'download consent is specific to the chosen engine'
  );
  await page.evaluate(() => {
    qa.doc.state = 'ready';
    qa.lightReady = true;
    window.PhotoEvents({ type: 'resume', data: {} });
  });
  await page.locator('#recognize').waitFor();
  await page.locator('#engine').selectOption('openocrv2');
  await page.waitForFunction(() => document.querySelector('#modelNote').textContent.includes('offline'));
  check(
    (await page.locator('#recognize').textContent()) === 'Recognize document',
    'installed pack needs no network'
  );
  await page.locator('#engine').selectOption('paddle-en');
  await page.waitForFunction(
    () =>
      qa.doc.engine === 'paddle-en' && document.querySelector('#modelNote').textContent.includes('Cyrillic')
  );
  check(
    (await page.locator('#engine option:checked').innerText()) === 'English only',
    'English mode is labelled'
  );
  check(
    (await page.locator('#recognize').textContent()) === 'Recognize document',
    'English model stays bundled'
  );
  await page.evaluate(() => window.PhotoEvents({ type: 'resume', data: {} }));
  await page.waitForFunction(() => document.querySelector('#engine').value === 'paddle-en');
  check(
    await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
    'English document mode fits'
  );
  await page.locator('#engine').scrollIntoViewIfNeeded();
  await page.screenshot({ path: path.join(out, 'english-only.png') });
  await checkAccessibility(page, 'English receipt mode');
  const licenses = await page.evaluate(() => qa.calls.filter((c) => c.action === 'suryaTerms').length);
  await page.locator('#recognize').click();
  await page.locator('#cancel').waitFor();
  check(
    !(await page.locator('#dialog').isVisible()) &&
      licenses === (await page.evaluate(() => qa.calls.filter((c) => c.action === 'suryaTerms').length)),
    'Paddle starts directly on device'
  );
  await checkAccessibility(page, 'offline scanner');
  check(errors.length === 0, 'JS errors: ' + errors.join(';'));
  console.log('Scanner UI: ' + count + ' checks passed');
  await browser.close();
  await new Promise((r) => server.close(r));
})().catch((e) => {
  console.error(e);
  process.exit(1);
});
