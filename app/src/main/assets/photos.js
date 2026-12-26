(function () {
  'use strict';
  var _t = window.PocketI18n.t;
  window.PocketI18n.template(document.documentElement);
  var $ = function (id) {
      return document.getElementById(id);
    },
    native = window.Photos,
    token = '',
    selected = '',
    doc = null,
    rows = [],
    current = '',
    page = null,
    model = {},
    query = '',
    limit = 100,
    listKey = '',
    detailKey = '',
    pageKey = '',
    stripKey = '',
    active = true,
    mutating = false,
    busyImport = false,
    source = -1,
    region = -1,
    tab = 'text',
    toastTimer,
    searchTimer,
    dialogSubmit = null,
    dialogGeneration = 0,
    returnFocus = null,
    corners = [0, 0, 1, 0, 1, 1, 0, 1],
    drag = -1;
  var tabs = ['text', 'image', 'layout', 'tables'],
    labels = {
      Text: _t('Текст'),
      Table: _t('Таблица'),
      'Section-Header': _t('Заголовок'),
      Caption: _t('Подпись'),
      Footnote: _t('Сноска'),
      'Equation-Block': _t('Формула'),
      'List-Group': _t('Список'),
      'Page-Header': _t('Колонтитул сверху'),
      'Page-Footer': _t('Колонтитул снизу'),
      Image: _t('Изображение'),
      Figure: _t('Иллюстрация'),
      'Complex-Block': _t('Сложная область'),
      'Code-Block': _t('Код'),
      Form: _t('Форма'),
      'Table-Of-Contents': _t('Оглавление'),
      'Chemical-Block': _t('Химическая формула'),
      Diagram: _t('Диаграмма'),
      Bibliography: _t('Литература'),
      'Blank-Page': _t('Пустая страница')
    };
  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text !== undefined) n.textContent = text;
    return n;
  }
  var rpc = window.PocketRpc.create({
    send: native
      ? function (request, action, payload) {
          native.call(request, action, payload);
        }
      : null,
    timeoutMs: 60000,
    unavailableMessage: _t('Откройте Pocket на телефоне.'),
    timeoutMessage: _t('Действие занимает больше времени. Обновите документ перед повтором.'),
    formatError: window.PocketI18n.status
  });
  function call(action, args) {
    return rpc.call(action, args);
  }
  function toast(message) {
    clearTimeout(toastTimer);
    $('toast').textContent = message;
    $('toast').hidden = false;
    toastTimer = setTimeout(function () {
      $('toast').hidden = true;
    }, 6500);
  }
  function fail(e) {
    if (e && e.name === 'AbortError') return;
    toast(window.PocketI18n.status(e.message || String(e)));
  }
  function url(id, kind, version) {
    return 'private/' + token + '/' + id + '/' + kind + '.jpg?v=' + version;
  }
  function visual(p) {
    return JSON.stringify([p.rotation || 0, p.scan || {}]);
  }
  function date(ms) {
    return new Date(ms).toLocaleDateString(window.PocketI18n.locale(), {
      day: 'numeric',
      month: 'long',
      year: 'numeric'
    });
  }
  function state(p) {
    return p.state === 'processing'
      ? _t('Распознаётся · ') + Math.round((p.progress || 0) * 100) + '%'
      : p.state === 'done'
        ? _t('Распознано')
        : p.state === 'interrupted'
          ? _t('Можно продолжить')
          : _t('Готово страниц: ') + (p.doneCount || 0) + ' / ' + (p.pageCount || 0);
  }
  function working() {
    return !!doc && doc.state === 'processing';
  }
  var pageVersion = 0,
    jobTimer = 0;
  function visible() {
    return active && !document.hidden && !!token && !mutating && !busyImport;
  }
  function stopRefresh() {
    refresh.suspend();
    clearTimeout(jobTimer);
    pageVersion++;
  }
  function tickJob() {
    clearTimeout(jobTimer);
    if (!visible() || !working() || !(Number(doc.phaseStartedAt) > 0)) return;
    paintJob();
    jobTimer = setTimeout(tickJob, 1000);
  }
  const refresh = window.PocketRefresh.create({
    enabled: visible,
    interval: 1800,
    onError: fail,
    async read(currentRequest) {
      const id = selected,
        q = query;
      if (id) {
        const data = await call('detail', { id });
        if (!currentRequest() || selected !== id) return false;
        renderDetail(data);
        tickJob();
        await loadPage(false);
        return working();
      }
      const result = await call('list', { query: q, limit });
      if (!currentRequest() || selected || q !== query) return false;
      renderList(result);
      return result.items.some((d) => d.state === 'processing');
    }
  });
  function poll() {
    return refresh.request(true);
  }
  function resetPage() {
    pageVersion++;
    page = null;
    pageKey = '';
    source = -1;
    region = -1;
    ['image', 'layoutImage', 'cropImage'].forEach((id) => $(id).removeAttribute('src'));
    ['boxes', 'layoutBoxes', 'regions', 'tables', 'ocrText'].forEach((id) => {
      $(id).textContent = '';
    });
    $('pageContent').hidden = true;
  }
  function renderList(data) {
    var key = JSON.stringify(data);
    if (key === listKey) return;
    listKey = key;
    var host = $('grid');
    host.textContent = '';
    $('more').hidden = !data.more;
    $('notice').hidden = !data.unreadable;
    if (data.unreadable)
      $('notice').textContent = _t(
        'Некоторые записи не удалось открыть. Данные сохранены; не удаляйте приложение.'
      );
    if (!data.items.length) {
      var empty = el('div', 'empty');
      empty.append(
        el('strong', '', query ? _t('Ничего не нашлось') : _t('Первый документ — с одного кадра')),
        el(
          'span',
          '',
          query
            ? _t('Попробуйте другое слово.')
            : _t('Снимите страницу, затем добавьте следующую. Всё останется на телефоне.')
        )
      );
      host.append(empty);
      return;
    }
    data.items.forEach(function (d) {
      var b = el('button', 'photo-card'),
        wrap = el('div', 'thumb-wrap');
      b.type = 'button';
      if (d.cover) {
        var img = el('img');
        img.alt = '';
        img.loading = 'lazy';
        img.src = url(d.cover, 'thumb', encodeURIComponent(d.coverVisual || ''));
        wrap.append(img);
      }
      wrap.append(el('span', 'page-badge', d.pageCount + _t(' стр.')));
      b.append(
        wrap,
        el('strong', '', d.title),
        el('small', d.state === 'processing' ? 'processing' : '', state(d)),
        el('small', '', date(d.created))
      );
      b.onclick = function () {
        open(d.id);
      };
      host.append(b);
    });
  }
  async function open(id, targetPage) {
    if (mutating) return;
    stopRefresh();
    resetPage();
    selected = id;
    doc = null;
    rows = [];
    current = targetPage || '';
    detailKey = stripKey = '';
    $('gallery').hidden = true;
    $('detail').hidden = false;
    $('title').textContent = _t('Открываем документ…');
    $('pages').textContent = '';
    $('pageToolbar').hidden = true;
    $('recognize').disabled = true;
    setTab('text');
    window.scrollTo(0, 0);
    await poll();
  }
  function gallery() {
    if (mutating) return;
    stopRefresh();
    resetPage();
    selected = '';
    doc = null;
    rows = [];
    current = '';
    listKey = detailKey = stripKey = '';
    $('gallery').hidden = false;
    $('detail').hidden = true;
    $('pages').textContent = '';
    poll();
  }
  function optionalPack() {
    if (!doc || !['openocrv2', 'ovisocr3'].includes(doc.engine)) return null;
    const pack = model[doc.engine];
    if (!pack) return null;
    const light = doc.engine === 'openocrv2';
    return {
      name: light ? 'OpenOCRv2' : 'OvisOCR3',
      ready: pack.ready,
      size: Math.ceil(pack.total / 1000000) + _t(' МБ'),
      help: light
        ? _t('Многоязычный текст и координаты строк. Работает на процессоре телефона.')
        : _t('Текст, разметка и таблицы. На сложных страницах распознавание может занять несколько минут.')
    };
  }
  function renderDetail(data) {
    doc = data.document;
    rows = data.pages || [];
    if (data.model) model = data.model;
    var key = JSON.stringify(data);
    if (key === detailKey) return;
    detailKey = key;
    var work = working();
    $('title').textContent = doc.title;
    $('date').textContent = date(doc.created);
    $('meta').textContent = rows.length + _t(' стр. · зашифровано на телефоне');
    paintJob();
    $('job').classList.toggle('processing', work);
    $('progress').hidden = !work;
    $('progress').value = doc.progress || 0;
    var suryaOption = $('engine').querySelector('option[value=surya]');
    if (suryaOption) {
      suryaOption.hidden = model.available === false;
      suryaOption.disabled = model.available === false;
    }
    // On builds without the optional layout engine, avoid offering actions
    // that cannot produce a result. Retain access to any saved layout pages.
    const structure =
      model.available !== false ||
      doc.engine === 'ovisocr3' ||
      rows.some((p) => p.engine === 'surya' || p.engine === 'ovisocr3');
    $('layoutTab').hidden = $('tablesTab').hidden = !structure;
    document.querySelector('[data-format="xlsx"]').hidden = !structure;
    document.querySelector('[data-format="md"]').textContent = structure
      ? _t('Markdown · текст и таблицы')
      : _t('Markdown · текст');
    if ($(tab + 'Tab').hidden) setTab('text');
    $('engine').value = doc.engine || 'paddle';
    $('engine').disabled = work;
    const pack = optionalPack();
    if (pack) {
      $('modelNote').textContent =
        pack.help +
        ' ' +
        (pack.ready ? _t('Модель готова и работает без интернета.') : _t('Разовая загрузка · ') + pack.size);
    } else
      $('modelNote').textContent =
        $('engine').value === 'surya'
          ? model.ready
            ? _t(
                'Surya готова. Текст, разметка и таблицы за один проход. Сетки таблиц можно уточнить отдельно.'
              )
            : model.bundled
              ? _t('Surya уже входит в установку. При первом запуске подготовится на телефоне без интернета.')
              : _t(
                  'При первом запуске загрузится пакет 1,47 ГБ. После загрузки работает без интернета. Текст и фото никуда не отправляются.'
                )
          : $('engine').value === 'paddle-en'
            ? _t(
                'PaddleOCR для чеков и документов на английском. Если есть кириллица, выберите «Русский и английский».'
              )
            : model.available === false
              ? _t('Распознавание русского и английского текста работает на телефоне без интернета.')
              : _t(
                  'Быстрое распознавание русского и английского текста. Структура страницы и таблиц доступна в OvisOCR3 и Surya.'
                );
    $('recognize').hidden = work;
    $('recognize').disabled = work || !rows.length;
    $('recognize').textContent =
      doc.state === 'interrupted'
        ? doc.task === 'details'
          ? _t('Продолжить уточнение таблиц')
          : _t('Продолжить распознавание')
        : doc.state === 'done'
          ? _t('Распознать ещё раз')
          : model.ready || doc.engine !== 'surya'
            ? _t('Распознать документ')
            : model.bundled
              ? _t('Подготовить OCR и распознать')
              : _t('Загрузить Surya и распознать');
    if (pack && !pack.ready) $('recognize').textContent = _t('Загрузить и распознать') + ' · ' + pack.size;
    $('cancel').hidden = !work;
    ['addCamera', 'addImport', 'delete', 'export'].forEach(function (id) {
      $(id).disabled = work;
    });
    $('export').disabled = work || !rows.length;
    $('copyAll').disabled = !rows.some(function (p) {
      return p.state === 'done' || p.progress > 0;
    });
    if (
      !rows.some(function (p) {
        return p.id === current;
      })
    ) {
      current = rows.length ? rows[0].id : '';
      resetPage();
    }
    renderStrip();
    $('pageToolbar').hidden = !current;
    $('pageContent').hidden = !current || !page;
    var index = rows.findIndex(function (p) {
      return p.id === current;
    });
    $('pageNumber').textContent = current ? _t('Страница ') + (index + 1) + _t(' из ') + rows.length : '';
    $('moveLeft').disabled = work || index <= 0;
    $('moveRight').disabled = work || index < 0 || index === rows.length - 1;
    $('removePage').disabled = work;
    ['rotate', 'crop', 'edit'].forEach(function (id) {
      $(id).disabled = work;
    });
  }
  function renderStrip() {
    var key = JSON.stringify([
      rows.map(function (p) {
        return [p.id, visual(p), p.state, p.missing];
      }),
      current
    ]);
    if (key === stripKey) return;
    stripKey = key;
    var host = $('pages'),
      scroll = host.scrollLeft,
      existing = new Map();
    Array.from(host.children).forEach(function (n) {
      existing.set(n.dataset.page, n);
    });
    var wanted = new Set(
      rows.map(function (p) {
        return p.id;
      })
    );
    existing.forEach(function (n, id) {
      if (!wanted.has(id)) n.remove();
    });
    rows.forEach(function (p, i) {
      var b = existing.get(p.id);
      if (!b) {
        b = el('button', 'page-chip');
        b.type = 'button';
        b.dataset.page = p.id;
        var img = el('img');
        img.alt = '';
        img.loading = 'lazy';
        b.append(img, el('span'));
        b.onclick = function () {
          if (mutating) return;
          current = this.dataset.page;
          resetPage();
          detailKey = '';
          renderDetail({ document: doc, pages: rows });
          loadPage(true).catch(fail);
        };
      }
      b.setAttribute('aria-pressed', p.id === current);
      b.setAttribute(
        'aria-label',
        _t('Страница ') + (i + 1) + (p.state === 'done' ? _t(', распознана') : '')
      );
      var image = b.querySelector('img');
      image.hidden = !!p.missing;
      if (!p.missing) {
        var src = url(p.id, 'thumb', encodeURIComponent(visual(p)));
        if (image.getAttribute('src') !== src) image.src = src;
      }
      var label = b.querySelector('span');
      label.className = p.state === 'done' ? 'done' : '';
      label.textContent = String(i + 1) + (p.state === 'done' ? ' ✓' : '');
      if (host.children[i] !== b) host.insertBefore(b, host.children[i] || null);
    });
    host.scrollLeft = scroll;
  }
  async function loadPage(force) {
    if (!current || !selected) return;
    const id = current,
      owner = selected,
      row = rows.find((p) => p.id === id);
    if (row && row.missing) {
      resetPage();
      toast(_t('Эта страница недоступна. Можно удалить её запись из документа.'));
      return;
    }
    const key = id + ':' + (row && row.updated);
    if (!force && pageKey === key) return;
    const version = ++pageVersion;
    const data = await call('page', { id: owner, page: id });
    if (version !== pageVersion || current !== id || selected !== owner) return;
    pageKey = key;
    page = data;
    renderPage();
  }
  function renderPage() {
    if (!page) return;
    $('pageContent').hidden = false;
    var work = working();
    ['rotate', 'crop', 'edit'].forEach(function (id) {
      $(id).disabled = work;
    });
    $('edit').disabled = work || !page.text;
    $('copy').disabled = !page.text;
    var host = $('ocrText');
    host.textContent = '';
    if (page.edited) {
      host.append(
        el('div', 'edited-badge', _t('Текст исправлен вручную. Исходная разметка сохранена отдельно.')),
        el('div', 'edited-text', page.text)
      );
    } else if (page.lines && page.lines.length) {
      const blocks = completedTextBlocks();
      page.lines.forEach(function (line, i) {
        var b = el('button', 'line');
        b.type = 'button';
        b.append(el('span', '', line.text));
        var block = blocks[i];
        if (block) b.append(el('small', '', labels[block.label] || block.label));
        else if (line.score >= 0 && line.score < 0.8) b.append(el('small', '', _t('Проверьте по снимку')));
        b.setAttribute('aria-label', line.text + _t(' — показать область'));
        b.onclick = function () {
          source = i;
          setTab('image');
        };
        host.append(b);
      });
    } else
      host.append(
        el(
          'p',
          'ocr-empty',
          page.state === 'processing'
            ? _t('Страница обрабатывается. Готовый текст появится здесь.')
            : page.state === 'done'
              ? _t('Текст не найден. Проверьте рамку, резкость и ориентацию страницы.')
              : _t('Текст появится после распознавания. Начните с кнопки выше.')
        )
      );
    var perf = page.analysis && page.analysis.performance;
    $('performanceNote').hidden =
      !perf || (!perf.recognition_ms && !perf.geometry_ms && !perf.load_ms && !perf.runtime_reused);
    $('performanceNote').textContent = perf
      ? [
          perf.runtime_reused
            ? _t('Модель в памяти')
            : perf.load_ms
              ? _t('Загрузка модели: ') + duration(perf.load_ms)
              : '',
          perf.recognition_ms ? _t('Распознавание: ') + duration(perf.recognition_ms) : '',
          perf.geometry_ms ? _t('Уточнение таблиц: ') + duration(perf.geometry_ms) : ''
        ]
          .filter(Boolean)
          .join(' · ')
      : '';
    if (tab === 'image') renderImage();
    if (tab === 'layout') renderLayout();
    if (tab === 'tables') renderTables();
  }
  function paintJob() {
    if (!doc) return;
    var detail =
      window.PocketI18n.status(doc.detail) ||
      (rows.length
        ? _t('Выберите режим и распознайте документ.')
        : _t('Добавьте страницы из камеры, галереи или PDF.'));
    var clock =
      doc.state === 'processing' && Number(doc.phaseStartedAt) > 0
        ? ' · ' + duration(Math.max(0, Date.now() - doc.phaseStartedAt))
        : '';
    if ($('jobDetail').textContent !== detail) $('jobDetail').textContent = detail;
    if ($('jobClock').textContent !== clock) $('jobClock').textContent = clock;
  }
  function duration(ms) {
    var seconds = Math.round(ms / 1000);
    return seconds < 60
      ? seconds + _t(' с')
      : Math.floor(seconds / 60) + _t(' мин ') + (seconds % 60) + _t(' с');
  }
  function completedTextBlocks() {
    return ((page && page.analysis && page.analysis.blocks) || []).filter(function (b) {
      return b.complete && b.text;
    });
  }
  function setTab(next) {
    tab = next;
    tabs.forEach(function (t) {
      $(t + 'Tab').setAttribute('aria-selected', t === next);
      $(t + 'Tab').tabIndex = t === next ? 0 : -1;
      $(t + 'Panel').hidden = t !== next;
    });
    if (page) {
      if (next === 'image') renderImage();
      if (next === 'layout') renderLayout();
      if (next === 'tables') renderTables();
    }
  }
  function svgNode(tag, attrs) {
    var n = document.createElementNS('http://www.w3.org/2000/svg', tag);
    Object.keys(attrs).forEach(function (k) {
      n.setAttribute(k, attrs[k]);
    });
    return n;
  }
  function points(box) {
    return box
      .map(function (n, i) {
        return (i % 2 ? ',' : ' ') + Number(n);
      })
      .join('')
      .trim();
  }
  function renderImage() {
    if (!page) return;
    var src = url(page.id, 'photo', encodeURIComponent(visual(page)));
    if ($('image').getAttribute('src') !== src) $('image').src = src;
    var svg = $('boxes');
    svg.setAttribute('viewBox', '0 0 ' + page.renderWidth + ' ' + page.renderHeight);
    svg.textContent = '';
    $('sourceCaption').textContent = '';
    if (source >= 0 && page.lines && page.lines[source] && !page.edited) {
      var line = page.lines[source];
      svg.append(svgNode('polygon', { points: points(line.box), class: 'selected' }));
      $('sourceCaption').textContent = line.text;
    }
  }
  function renderLayout() {
    if (!page) return;
    var src = url(page.id, 'photo', encodeURIComponent(visual(page)));
    if ($('layoutImage').getAttribute('src') !== src) $('layoutImage').src = src;
    var svg = $('layoutBoxes'),
      a = page.analysis,
      regions = $('regions'),
      blocks = (a && a.blocks) || [];
    svg.setAttribute('viewBox', '0 0 ' + page.renderWidth + ' ' + page.renderHeight);
    svg.textContent = '';
    regions.textContent = '';
    var ready =
        page.engine === 'surya' &&
        a &&
        !a.pagePending &&
        !a.layoutPending &&
        blocks.length &&
        blocks.every(function (b) {
          return b.complete;
        }),
      eligible =
        ready &&
        blocks.some(function (b) {
          return b.label === 'Table';
        });
    $('refine').hidden = !eligible || model.available === false;
    $('refineNote').hidden =
      model.available === false || page.engine === 'ovisocr3' || doc.engine === 'ovisocr3';
    $('refine').disabled = working() || !!(a && a.geometryComplete);
    $('refine').textContent =
      a && a.geometryComplete ? _t('Сетки таблиц готовы') : _t('Уточнить сетки таблиц');
    $('refineNote').textContent = eligible
      ? a.geometryComplete
        ? _t('Сетки таблиц сохранены.')
        : _t('Текст уже готов. Отдельно можно уточнить сетки таблиц. Ручные исправления сохранятся.')
      : ready
        ? _t('На этой странице нет таблиц для уточнения.')
        : _t('Сначала завершите распознавание этой страницы в Surya.');
    $('showGrid').disabled =
      working() ||
      !blocks.some(function (b) {
        return b.tableStructure && b.tableStructure.length;
      });
    if (!a) {
      $('layoutNote').textContent =
        doc.engine === 'ovisocr3' || model.available === false
          ? _t('На этой странице нет сохранённой разметки.')
          : _t('Разметка и порядок чтения появятся после распознавания в Surya.');
      return;
    }
    $('layoutNote').textContent =
      (a.layoutFallback ? _t('Разметка не определилась: показана целая страница. ') : '') +
      blocks.length +
      _t(' областей · ') +
      _t('Номер области показывает порядок чтения.');
    (a.blocks || []).forEach(function (b, i) {
      if ($('showBlocks').checked) {
        var polygon = svgNode('polygon', { points: points(b.box), class: region === i ? 'selected' : '' });
        polygon.onclick = function () {
          region = i;
          renderLayout();
        };
        svg.append(polygon);
        var fontSize = Math.max(16, page.renderWidth / 24),
          text = svgNode('text', {
            x: b.bbox[0] + fontSize * 0.2,
            y: b.bbox[1] + fontSize * 1.1,
            'font-size': fontSize
          });
        text.textContent = String(i + 1);
        svg.append(text);
      }
      if ($('showGrid').checked && b.tableStructure) {
        b.tableStructure.forEach(function (r) {
          var q = r.bbox;
          svg.append(
            svgNode('rect', {
              x: b.bbox[0] + q[0],
              y: b.bbox[1] + q[1],
              width: q[2] - q[0],
              height: q[3] - q[1],
              class: 'table-grid'
            })
          );
        });
      }
      var row = el('button');
      row.type = 'button';
      row.append(
        el('span', '', i + 1 + '. ' + (labels[b.label] || b.label)),
        el('small', '', b.complete ? _t('Готово') : b.error ? _t('Нужен повтор') : _t('Ожидает'))
      );
      row.setAttribute('aria-pressed', region === i);
      row.onclick = function () {
        region = i;
        renderLayout();
        $('layoutImage').scrollIntoView({ block: 'center', behavior: 'instant' });
      };
      regions.append(row);
    });
  }
  function safeTable(table) {
    const t = el('table'),
      rowsByIndex = new Map();
    for (const cell of table.cells || []) {
      let row = rowsByIndex.get(cell.row);
      if (!row) {
        row = el('tr');
        row.dataset.row = cell.row;
        rowsByIndex.set(cell.row, row);
        t.append(row);
      }
      const td = el(cell.header ? 'th' : 'td', '', cell.text || '');
      if (cell.rowspan > 1) td.rowSpan = Math.min(200, cell.rowspan);
      if (cell.colspan > 1) td.colSpan = Math.min(200, cell.colspan);
      row.append(td);
    }
    return t;
  }
  function renderTables() {
    var host = $('tables');
    host.textContent = '';
    if (!page) return;
    var count = 0;
    ((page.analysis && page.analysis.blocks) || []).forEach(function (b, i) {
      (b.tables || []).forEach(function (t) {
        count++;
        var card = el('article', 'table-card'),
          scroll = el('div', 'table-scroll');
        card.append(el('h3', '', _t('Таблица ') + count + _t(' · область ') + (i + 1)));
        scroll.tabIndex = 0;
        scroll.setAttribute('aria-label', _t('Распознанная таблица ') + count);
        scroll.append(safeTable(t));
        card.append(scroll);
        if (b.tableStructure)
          card.append(
            el(
              'p',
              'storage-note',
              b.tableStructure.filter(function (r) {
                return r.label === 'Row';
              }).length +
                _t(' строк · ') +
                b.tableStructure.filter(function (r) {
                  return r.label === 'Col';
                }).length +
                _t(' столбцов по геометрии')
            )
          );
        var show = el('button', 'text-button', _t('Показать на странице'));
        show.onclick = function () {
          region = i;
          $('showGrid').checked = true;
          setTab('layout');
        };
        card.append(show);
        host.append(card);
      });
    });
    if (!count)
      host.append(
        el(
          'p',
          'ocr-empty',
          page.analysis || model.available === false || doc.engine === 'ovisocr3'
            ? _t('На этой странице пока нет распознанных таблиц.')
            : _t('Выберите Surya и распознайте документ. Таблицы появятся здесь.')
        )
      );
    $('xlsx').disabled = working() || !count;
  }
  function dialog(title, copy, caption, value, submit, label) {
    dialogGeneration++;
    $('suryaTerms').hidden = true;
    $('suryaLicenseText').textContent = '';
    $('confirm').disabled = false;
    returnFocus = document.activeElement;
    $('dialogTitle').textContent = title;
    $('dialogCopy').textContent = copy;
    $('inputLabel').hidden = !caption;
    $('inputCaption').textContent = caption || '';
    $('input').value = value || '';
    $('input').maxLength = caption === _t('Название') ? 160 : 250000;
    $('input').rows = caption === _t('Название') ? 2 : 10;
    $('confirm').textContent = label || _t('Сохранить');
    dialogSubmit = submit;
    $('dialog').showModal();
    if (caption) $('input').focus();
    else $('dismiss').focus();
  }
  function suryaSetup(start, refine) {
    var copy = model.bundled
      ? _t('Пакет Surya уже установлен. Подготовка проходит на телефоне без интернета.')
      : _t(
          'Загрузится пакет 1,47 ГБ. Нужны интернет и свободное место. Загрузку можно остановить и продолжить. После подготовки Surya работает без интернета; фото и текст никуда не отправляются.'
        );
    copy +=
      ' ' +
      (refine
        ? _t('Текст и ручные исправления сохранятся.')
        : _t('Ручные правки обрабатываемых страниц будут заменены.')) +
      ' ' +
      _t(
        'Surya предлагается для личного некоммерческого использования. У модели есть ограничения использования и условия для результатов OCR. Нажимая «Принять», вы соглашаетесь с полными условиями ниже.'
      );
    dialog(
      _t('Подготовить Surya OCR 2?'),
      copy,
      null,
      null,
      start,
      refine ? _t('Принять и уточнить') : _t('Принять и распознать')
    );
    var generation = dialogGeneration;
    $('suryaTerms').hidden = false;
    $('confirm').disabled = true;
    $('suryaLicenseText').textContent = _t('Открываем условия…');
    call('suryaTerms')
      .then(function (result) {
        if (generation !== dialogGeneration || !$('dialog').open) return;
        if (!result.text) throw new Error('license');
        $('suryaLicenseText').textContent = result.text;
        $('confirm').disabled = false;
      })
      .catch(function () {
        if (generation === dialogGeneration && $('dialog').open)
          $('suryaLicenseText').textContent = _t(
            'Не удалось открыть условия. Закройте окно и повторите подготовку.'
          );
      });
  }
  function closeDialog() {
    dialogGeneration++;
    $('dialog').close();
    dialogSubmit = null;
    if (returnFocus && returnFocus.isConnected) returnFocus.focus();
  }
  async function mutate(action, args) {
    if (mutating) return;
    stopRefresh();
    const id = selected;
    mutating = true;
    try {
      const result = await call(action, Object.assign({ id, page: current }, args || {}));
      if ($('dialog').open) closeDialog();
      if (action === 'delete') {
        mutating = false;
        gallery();
        toast(_t('Документ удалён'));
        return;
      }
      pageKey = detailKey = stripKey = '';
      if (result.document) renderDetail(result);
      else renderDetail(await call('detail', { id }));
      await loadPage(true);
    } catch (e) {
      fail(e);
    } finally {
      mutating = false;
      if (selected === id && working()) {
        tickJob();
        refresh.follow(500, 2400);
      }
    }
  }
  function confirmChange(action, args, title) {
    if (!page) return;
    if (page.text)
      dialog(
        title,
        _t('Распознавание и исправления этой страницы будут сброшены. Исходный снимок сохранён.'),
        null,
        null,
        function () {
          mutate(action, args);
        },
        _t('Применить')
      );
    else mutate(action, args);
  }
  function capture(id) {
    call('camera', { id: id || '' }).catch(fail);
  }
  function importPages(id) {
    call('import', { id: id || '' }).catch(fail);
  }
  $('camera').onclick = function () {
    capture('');
  };
  $('importPhoto').onclick = function () {
    importPages('');
  };
  $('addCamera').onclick = function () {
    capture(selected);
  };
  $('addImport').onclick = function () {
    importPages(selected);
  };
  $('backToRecords').onclick = function () {
    call('back').catch(fail);
  };
  $('detailBack').onclick = gallery;
  $('search').oninput = function () {
    query = this.value.trim();
    limit = 100;
    clearTimeout(searchTimer);
    searchTimer = setTimeout(poll, 250);
  };
  $('more').onclick = function () {
    limit += 100;
    poll();
  };
  tabs.forEach(function (t) {
    $(t + 'Tab').onclick = function () {
      setTab(t);
    };
  });
  document.querySelector('.tabs').onkeydown = function (e) {
    const visible = tabs.filter((t) => !$(t + 'Tab').hidden);
    const i = visible.indexOf(tab);
    const count = visible.length;
    let next;
    if (e.key === 'Home') next = 0;
    else if (e.key === 'End') next = count - 1;
    else if (e.key === 'ArrowRight') next = (i + 1) % count;
    else if (e.key === 'ArrowLeft') next = (i - 1 + count) % count;
    else return;
    e.preventDefault();
    setTab(visible[next]);
    $(tab + 'Tab').focus();
  };
  $('engine').onchange = function () {
    mutate('engine', { engine: this.value });
  };
  $('recognize').onclick = function () {
    if (!doc) return;
    var restart = doc.state === 'done',
      refining = doc.state === 'interrupted' && doc.task === 'details',
      edited =
        !refining &&
        rows.some(function (p) {
          return p.edited;
        }),
      start = function () {
        mutate('process', { restart: restart, replaceEdited: edited });
      };
    const pack = optionalPack();
    if (!refining && pack && !pack.ready) {
      const owner = doc.id,
        engine = doc.engine;
      let copy = _t(
        'С Hugging Face загрузятся файлы модели. Затем распознавание работает без интернета. Фото и текст остаются на телефоне. Загрузку можно продолжить после остановки.'
      );
      if (edited || restart) copy += ' ' + _t('Ручные правки обрабатываемых страниц будут заменены.');
      dialog(
        pack.name + ' · ' + pack.size,
        copy,
        null,
        null,
        function () {
          if (doc && doc.id === owner && doc.engine === engine)
            mutate('process', { restart: restart, replaceEdited: edited, downloadEngine: engine });
        },
        _t('Загрузить и распознать')
      );
    } else if ((refining || doc.engine === 'surya') && !model.ready) suryaSetup(start, refining);
    else if (restart)
      dialog(
        _t('Распознать документ заново?'),
        _t('Результаты и ваши исправления будут заменены. Исходные страницы и рамки сохранятся.'),
        null,
        null,
        start,
        _t('Распознать')
      );
    else if (edited)
      dialog(
        _t('Продолжить с заменой правок?'),
        _t(
          'Ручные исправления будут заменены только на обрабатываемых страницах. Готовые страницы выбранного режима сохранятся.'
        ),
        null,
        null,
        start,
        _t('Продолжить')
      );
    else start();
  };
  $('cancel').onclick = function () {
    call('cancel')
      .then(function () {
        toast(_t('Останавливаем. Готовые результаты сохранятся.'));
      })
      .catch(fail);
  };
  $('refine').onclick = function () {
    if (!page || working()) return;
    var start = function () {
      mutate('details');
    };
    if (!model.ready) suryaSetup(start, true);
    else start();
  };
  $('rename').onclick = function () {
    if (doc)
      dialog(
        _t('Название документа'),
        _t('Название поможет найти его позже.'),
        _t('Название'),
        doc.title,
        function (value) {
          mutate('rename', { title: value });
        }
      );
  };
  $('edit').onclick = function () {
    if (page)
      dialog(
        _t('Исправить текст страницы'),
        _t('Исправления сохранятся отдельно от исходной разметки и таблиц.'),
        _t('Текст'),
        page.text,
        function (value) {
          mutate('edit', { text: value });
        }
      );
  };
  $('copy').onclick = function () {
    call('copy', { id: selected, page: current })
      .then(function () {
        toast(_t('Текст страницы скопирован'));
      })
      .catch(fail);
  };
  $('copyAll').onclick = function () {
    call('copy', { id: selected })
      .then(function () {
        toast(_t('Текст документа скопирован'));
      })
      .catch(fail);
  };
  $('rotate').onclick = function () {
    confirmChange('rotate', {}, _t('Повернуть страницу?'));
  };
  function move(delta) {
    var order = rows.map(function (p) {
        return p.id;
      }),
      i = order.indexOf(current),
      j = i + delta;
    if (i < 0 || j < 0 || j >= order.length) return;
    order[i] = order[j];
    order[j] = current;
    mutate('reorder', { pages: order });
  }
  $('moveLeft').onclick = function () {
    move(-1);
  };
  $('moveRight').onclick = function () {
    move(1);
  };
  $('removePage').onclick = function () {
    dialog(
      _t('Удалить страницу ') +
        (rows.findIndex(function (p) {
          return p.id === current;
        }) +
          1) +
        '?',
      _t('Снимок, текст и разметка этой страницы будут удалены из Pocket.'),
      null,
      null,
      function () {
        mutate('deletePage');
      },
      _t('Удалить')
    );
  };
  $('delete').onclick = function () {
    dialog(
      _t('Удалить документ?'),
      _t(
        'Все его страницы, текст и разметка будут удалены из Pocket. Экспортированные файлы останутся в выбранном вами месте.'
      ),
      null,
      null,
      function () {
        mutate('delete');
      },
      _t('Удалить')
    );
  };
  ['showBlocks', 'showGrid'].forEach(function (id) {
    $(id).onchange = renderLayout;
  });
  function cropDraw() {
    var svg = $('cropSvg');
    svg.textContent = '';
    svg.append(
      svgNode('polygon', {
        points: points(
          corners.map(function (x) {
            return x * 1000;
          })
        )
      })
    );
    var names = [
      _t('Верхний левый угол'),
      _t('Верхний правый угол'),
      _t('Нижний правый угол'),
      _t('Нижний левый угол')
    ];
    for (var i = 0; i < 4; i++) {
      var c = svgNode('g', {
        tabindex: 0,
        role: 'slider',
        'aria-valuemin': 0,
        'aria-valuemax': 100,
        'aria-valuenow': Math.round(corners[i * 2] * 100),
        'aria-label': names[i],
        'aria-valuetext':
          Math.round(corners[i * 2] * 100) + '%, ' + Math.round(corners[i * 2 + 1] * 100) + '%'
      });
      c.append(
        svgNode('circle', {
          cx: corners[i * 2] * 1000,
          cy: corners[i * 2 + 1] * 1000,
          r: 80,
          class: 'corner-hit'
        }),
        svgNode('circle', {
          cx: corners[i * 2] * 1000,
          cy: corners[i * 2 + 1] * 1000,
          r: 22,
          class: 'corner-dot'
        })
      );
      c.dataset.corner = i;
      c.onpointerdown = function (e) {
        e.preventDefault();
        drag = Number(this.dataset.corner);
        $('cropSvg').setPointerCapture(e.pointerId);
      };
      c.onkeydown = function (e) {
        var index = Number(this.dataset.corner),
          step = e.shiftKey ? 0.02 : 0.005;
        if (!['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(e.key)) return;
        e.preventDefault();
        var axis = e.key === 'ArrowLeft' || e.key === 'ArrowRight' ? 0 : 1;
        corners[index * 2 + axis] = Math.max(
          0,
          Math.min(
            1,
            corners[index * 2 + axis] + (e.key === 'ArrowLeft' || e.key === 'ArrowUp' ? -step : step)
          )
        );
        cropDraw();
        $('cropSvg')
          .querySelector('[data-corner="' + index + '"]')
          .focus();
      };
      svg.append(c);
    }
  }
  function validCorners() {
    var area = 0;
    for (var i = 0; i < 4; i++) {
      var j = (i + 1) % 4,
        k = (i + 2) % 4;
      area += corners[i * 2] * corners[j * 2 + 1] - corners[j * 2] * corners[i * 2 + 1];
      var cross =
        (corners[j * 2] - corners[i * 2]) * (corners[k * 2 + 1] - corners[j * 2 + 1]) -
        (corners[j * 2 + 1] - corners[i * 2 + 1]) * (corners[k * 2] - corners[j * 2]);
      if (
        cross < 0.00001 ||
        Math.hypot(corners[j * 2] - corners[i * 2], corners[j * 2 + 1] - corners[i * 2 + 1]) < 0.025
      )
        return false;
    }
    return area / 2 >= 0.015;
  }
  $('crop').onclick = function () {
    if (!page || working()) return;
    corners = page.scan && page.scan.corners ? page.scan.corners.slice() : [0, 0, 1, 0, 1, 1, 0, 1];
    $('cropImage').src = url(page.id, 'original', 0);
    $('filter').value = (page.scan && page.scan.filter) || 'color';
    $('cropError').textContent = '';
    cropDraw();
    $('cropDialog').showModal();
  };
  $('cropSvg').onpointermove = function (e) {
    if (drag < 0) return;
    var rect = this.getBoundingClientRect();
    corners[drag * 2] = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
    corners[drag * 2 + 1] = Math.max(0, Math.min(1, (e.clientY - rect.top) / rect.height));
    cropDraw();
  };
  $('cropSvg').onpointerup = $('cropSvg').onpointercancel = function () {
    drag = -1;
  };
  $('resetCrop').onclick = function () {
    corners = [0, 0, 1, 0, 1, 1, 0, 1];
    cropDraw();
  };
  $('autoCrop').onclick = async function () {
    this.disabled = true;
    try {
      var found = await call('detect', { id: selected, page: current });
      if (found.found) {
        corners = found.corners;
        cropDraw();
        $('cropError').textContent = _t('Границы найдены. Проверьте углы перед применением.');
      } else $('cropError').textContent = _t('Границы не найдены. Укажите углы вручную.');
    } catch (e) {
      $('cropError').textContent = e.message;
    } finally {
      this.disabled = false;
    }
  };
  $('cancelCrop').onclick = function () {
    if (!mutating) $('cropDialog').close();
  };
  $('saveCrop').onclick = function () {
    if (!validCorners()) {
      $('cropError').textContent = _t('Разведите углы и сохраните их порядок. Рамка не должна пересекаться.');
      return;
    }
    var args = { corners: corners.slice(), filter: $('filter').value };
    $('cropDialog').close();
    confirmChange('scan', args, _t('Применить новую рамку и обработку?'));
  };
  function exportFile(format) {
    $('exportDialog').close();
    call('export', { id: selected, format: format }).catch(fail);
  }
  $('export').onclick = function () {
    $('exportDialog').showModal();
  };
  document.querySelectorAll('[data-format]').forEach(function (b) {
    b.onclick = function () {
      exportFile(b.dataset.format);
    };
  });
  $('cancelExport').onclick = function () {
    $('exportDialog').close();
  };
  $('xlsx').onclick = function () {
    exportFile('xlsx');
  };
  $('form').onsubmit = function (e) {
    e.preventDefault();
    if (dialogSubmit && !mutating) dialogSubmit($('input').value);
  };
  $('dismiss').onclick = closeDialog;
  $('dialog').addEventListener('cancel', function (e) {
    if (mutating) e.preventDefault();
  });
  window.PhotoBack = function () {
    if (mutating || busyImport) return true;
    var modal = ['cropDialog', 'exportDialog'].find(function (id) {
      return $(id).open;
    });
    if (modal) {
      $(modal).close();
      return true;
    }
    if ($('dialog').open) {
      closeDialog();
      return true;
    }
    if (selected) {
      gallery();
      return true;
    }
    return false;
  };
  window.PhotoEvents = function (event) {
    var d = event.data || {};
    switch (event.type) {
      case 'reply':
        rpc.receive(d);
        break;
      case 'boot':
        token = d.token;
        model = d.model || {};
        if (d.id) open(d.id, d.page);
        else poll();
        break;
      case 'open':
        open(d.id);
        break;
      case 'error':
        toast(d.message);
        break;
      case 'importing':
        busyImport = !!d.active;
        if (busyImport) stopRefresh();
        ['camera', 'importPhoto', 'addCamera', 'addImport', 'recognize'].forEach(function (id) {
          $(id).disabled = busyImport;
        });
        if (d.active)
          toast(d.count ? _t('Сохранено страниц: ') + d.count : _t('Импортируем страницы на телефон…'));
        else poll();
        break;
      case 'exporting':
        $('export').disabled = !!d.active;
        if (d.active) toast(_t('Готовим файл…'));
        break;
      case 'exported':
        toast(_t('Файл ') + d.format.toUpperCase() + _t(' сохранён'));
        break;
      case 'lock':
        active = false;
        stopRefresh();
        rpc.cancel(_t('Введите код входа'));
        break;
      case 'resume':
        active = true;
        if (typeof d.exporting === 'boolean') $('export').disabled = d.exporting || working();
        if (typeof d.importing === 'boolean' && d.importing !== busyImport) {
          window.PhotoEvents({ type: 'importing', data: { active: d.importing } });
        } else poll();
        break;
      case 'pause':
        active = false;
        stopRefresh();
        break;
    }
  };
  document.addEventListener('visibilitychange', function () {
    if (document.hidden) stopRefresh();
    else poll();
  });
  if (native) native.ready();
  else $('grid').textContent = _t('Откройте Pocket на телефоне.');
})();
