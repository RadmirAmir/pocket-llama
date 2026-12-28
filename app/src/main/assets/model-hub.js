(function () {
  'use strict';
  const t = window.PocketI18n.t;
  const locale = window.PocketI18n.language();
  const names = typeof Intl.DisplayNames === 'function' && new Intl.DisplayNames([locale], { type: 'language' });
  function language(code) {
    if (code === 'zh') return t('Китайский (упрощённый)');
    if (code === 'zh-Hant') return t('Китайский (традиционный)');
    if (code === 'yue') return t('Кантонский');
    let label = names && names.of(code) || code.toUpperCase();
    return label.charAt(0).toLocaleUpperCase(locale) + label.slice(1);
  }
  const packs = catalogue => (catalogue && catalogue.asr) || [];
  const packTitle = pack => pack.languages.map(language).join(' · ');
  const packFor = (catalogue, code) => packs(catalogue).find(pack => pack.languages.includes(code));
  const preference = code => ({ asr_engine: code ? 'tinyasr' : 'gigaam-v4-ctc', asr_language: code || '' });
  const preferred = item => item && item.asr_engine === 'tinyasr' ? item.asr_language : '';
  function jobs(catalogue) {
    if (!catalogue) return [];
    return catalogue.downloads || (catalogue.download ? [catalogue.download] : []);
  }
  function choices(select, catalogue, code, installedOnly) {
    const options = packs(catalogue).filter(p => !installedOnly || p.installed)
      .flatMap(p => p.languages).map(id => [id, language(id)])
      .sort((a, b) => a[1].localeCompare(b[1], locale));
    const quality = document.createElement('optgroup');
    quality.label = t('Максимальное качество');
    quality.append(new Option(t('GigaAM v4 · качество · RU + EN'), ''));
    select.replaceChildren(quality);
    if (options.length) {
      const group = document.createElement('optgroup');
      group.label = t('TinyASR · быстрый режим');
      for (const [id, label] of options) {
        const pack = packFor(catalogue, id);
        group.append(new Option('TinyASR · ' + label + (pack.installed ? '' : ' ↓'), id));
      }
      select.append(group);
    }
    select.value = options.some(([id]) => id === code) ? code : '';
  }
  const asr = Object.freeze({ packs, packFor, jobs, choices, language, packTitle, preference, preferred });
  function create({ $, el, button, icon, call, toast, fail, confirmSheet, closeSheet, bytes, t, reload, activate }) {
    const groups = [
      ['llm', 'cpu', t('Чат и текст'), t('Языковые модели · LLM')],
      ['ocr', 'image', t('Сканер'), t('Распознавание · OCR')],
      ['embedding', 'folder', t('База знаний'), t('Эмбеддинги')],
      ['files', 'plus', t('Свои модели'), t('Импорт и инструкции')]
    ];
    let section = '', snapshot, previous = '';
    const tr = text => window.PocketI18n.status(text || '');
    const ocrSize = n => Math.ceil(n / 1000000) + t(' МБ');
    function running(data) {
      return jobs(data.catalogue).some(job => job.active) ||
        !!(data.ocr && data.ocr.active) || !!(data.embedding && data.embedding.working);
    }
    function change(page, scroll) {
      section = page;
      previous = '';
      update(snapshot);
      if (!scroll) return;
      const control = $('models-' + (page || 'llm'));
      if (control) control.focus({ preventScroll: true });
      $('modelHub').scrollIntoView({ block: 'start' });
    }
    function mount(host, data) {
      previous = '';
      const speech = packs(data.catalogue);
      if (speech.length && !groups.some(([id]) => id === 'asr'))
        groups.unshift(['asr', 'audio', t('Распознавание речи'), t('GigaAM v4 и языки TinyASR')]);
      if (!snapshot && jobs(data.catalogue).some(job => job.active))
        section = jobs(data.catalogue).some(job => job.active && speech.some(p => p.id === job.id)) ? 'asr' : 'llm';
      const hub = el('section', 'settings-section model-hub');
      hub.id = 'modelHub';
      const head = el('div', 'models-heading');
      head.append(el('h2', '', t('Модели')));
      const free = el('span', 'models-free');
      free.id = 'modelsFree';
      head.append(free);
      const grid = el('div', 'models-grid');
      groups.forEach(([id, symbol, label, caption]) => {
        const entry = button('', 'models-tile', () => change(section === id ? '' : id, true));
        entry.id = 'models-' + id;
        entry.setAttribute('aria-controls', 'modelsPanel');
        const title = el('span', 'models-group');
        title.append(icon(symbol), el('b', '', label));
        entry.append(title, el('span', 'models-caption', caption));
        const state = el('span', 'models-state');
        state.id = 'model-state-' + id;
        entry.append(state);
        grid.append(entry);
      });
      const panel = el('div', 'models-panel');
      panel.id = 'modelsPanel';
      const catalogue = el('div');
      catalogue.id = 'catalogueContent';
      const tools = el('div');
      tools.id = 'modelTools';
      panel.append(catalogue, tools, button(t('Свернуть раздел'), 'text-button full', () => change('', true), 'up'));
      const kits = el('details', 'model-kits');
      kits.id = 'modelKits';
      kits.append(el('summary', '', t('Быстрая установка · чат и сканер')), el('div'));
      kits.ontoggle = function () { if (kits.open) showKits(kits.lastChild, snapshot); };
      hub.append(head, grid, kits, panel);
      host.prepend(hub);
      update(data);
    }
    function update(data) {
      snapshot = data;
      if (!$('modelHub')) return;
      const o = data.ocr || {}, e = data.embedding || {}, c = data.catalogue || {};
      const speech = packs(c);
      const active = jobs(c).filter(job => job.active);
      const transfers = active.filter(job => !speech.some(p => p.id === job.id));
      const asrJobs = active.filter(job => speech.some(p => p.id === job.id));
      const ocrJobs = [o.openocrv2, o.ovisocr3].filter(m => m && m.active);
      const names = { paddle: 'PaddleOCR', 'paddle-en': 'PaddleOCR · EN', openocrv2: 'OpenOCRv2', ovisocr3: 'OvisOCR3' };
      const count = list => t('Загрузок · ') + list.length;
      const states = {
        asr: asrJobs.length ? count(asrJobs) : preferred(c.asrPreference)
          ? 'TinyASR · ' + language(preferred(c.asrPreference)) : 'GigaAM v4',
        llm: transfers.length ? count(transfers) : t('На телефоне · ') + data.models.length,
        ocr: ocrJobs.length ? count(ocrJobs) : names[o.selected] || t('Встроено'),
        embedding: e.working ? t('Обновление…') : e.modelReady ? 'EmbeddingGemma' : t('Установить'),
        files: data.importing ? t('Импорт GGUF') : 'GGUF · mmproj'
      };
      $('modelsFree').textContent = c.freeBytes >= 0 ? t('На диске свободно ') + bytes(c.freeBytes) : '';
      groups.forEach(([id]) => {
        const active = section === id;
        $('models-' + id).setAttribute('aria-expanded', String(active));
        $('model-state-' + id).textContent = states[id];
      });
      const kits = $('modelKits');
      kits.hidden = !!section || !o.openocrv2 || !o.ovisocr3 || !(c.models || []).some(m => m.id === 'qwen35-08b-q5_k_m');
      if (kits.open && !kits.hidden) showKits(kits.lastChild, data);
      $('modelsPanel').hidden = !section;
      $('catalogueContent').hidden = section !== 'llm';
      const tools = $('modelTools');
      tools.hidden = section === 'llm' || !section;
      if (tools.hidden) return;
      const key = JSON.stringify([section, data.busy, data.active, data.importing, data.models, data.projectors,
        section === 'asr' && [c.asrPreference, speech.map(p => [p.id, p.installed, p.hasSpace, p.compatible, p.partial > 0]),
          jobs(c).map(j => [j.id, j.state, j.active, j.error])],
        data.config.modelName, data.config.projectorName, o.selected, o.busy, o.unavailable,
        ...[o.openocrv2, o.ovisocr3].map(m => m && [m.ready, m.active, m.error, m.partial > 0]),
        e.unavailable, e.modelReady, e.modelName, e.custom, e.working, !!e.progress, e.partial > 0]);
      if (previous !== key) {
        previous = key;
        tools.textContent = '';
        if (section === 'asr') renderAsr(tools, c, data.busy || data.active || data.importing);
        if (section === 'ocr') renderOcr(tools, o, names);
        if (section === 'embedding') renderEmbedding(tools, e);
        if (section === 'files') renderFiles(tools, data);
      }
      if (section === 'ocr') {
        ['openocrv2', 'ovisocr3'].forEach(id => meter(id, o[id], o[id] && o[id].stage));
      }
      if (section === 'embedding') meter('embedding', e.progress, e.progress && e.progress.detail);
      if (section === 'asr') for (const job of asrJobs)
        meter(job.id, job, job.state === 'queued' ? t('В очереди') : job.stage);
    }
    function showKits(host, data) {
      const catalogue = data.catalogue;
      const ocr = data.ocr;
      const entries = [
        ['qwen35-08b-q5_k_m', 'openocrv2', t('Лёгкий комплект'), 'OpenOCRv2'],
        ['qwen35-4b-q4_k_m', 'ovisocr3', t('Для сложных задач'), 'OvisOCR3']
      ];
      const current = jobs(catalogue).filter(job => job.active);
      const key = JSON.stringify([current.map(j => j.id), ocr.busy, ...entries.map(([id, scan]) => {
        const m = catalogue.models.find(model => model.id === id);
        return m && [m.installed, m.hasSpace, m.compatible, ocr[scan].ready, ocr[scan].active];
      })]);
      if (host.dataset.key === key) return;
      host.dataset.key = key;
      host.textContent = '';
      note(host, t('Установим недостающие модели вместе. Вы сможете выбрать их после загрузки. Эмбеддинги подключаются отдельно по условиям Gemma.'));
      for (const [id, scan, label, name] of entries) {
        const m = catalogue.models.find(model => model.id === id);
        const o = ocr[scan];
        if (!m || m.license !== 'Apache-2.0') continue;
        const tasks = [];
        let size = 0;
        if (!m.installed && !current.some(job => job.id === id)) {
          tasks.push(['downloadModel', { id }]);
          size += Math.max(0, m.bytes - (m.partial || 0));
        }
        if (!o.ready && !o.active) {
          tasks.push(['ocrInstall', { id: scan, confirmed: true }]);
          size += Math.max(0, o.total - (o.partial || 0));
        }
        const pair = m.title + ' + ' + name;
        const description = 'Hugging Face · Apache-2.0';
        const actions = card(host, label, pair, description, false, 'kit-' + scan);
        let blocked = '';
        if (!m.compatible) blocked = tr(m.warning) || t('Недостаточно памяти');
        else if ((!m.installed && !m.hasSpace) || size + 268435456 > catalogue.freeBytes)
          blocked = t('Недостаточно места для загрузки');
        else if (ocr.busy && !o.ready) blocked = t('Сначала завершите OCR фото');
        if (blocked) actions.before(el('p', 'catalogue-warning', blocked));
        const caption = tasks.length ? t('Скачать · ') + bytes(size) :
          m.installed && o.ready ? t('Установлена') : t('Идёт загрузка');
        add(actions, caption, () => confirmSheet(label, pair + '. ' + description + ' · ' + bytes(size) + '. ' +
          t('Сервис увидит IP-адрес и запрос файлов модели. Документы и фотографии останутся на телефоне.'),
          t('Загрузить'), async () => {
            closeSheet();
            try {
              await Promise.all(tasks.map(([action, args]) => call(action, args)));
            } catch (error) { fail(error); }
            finally { reload(); }
          }), 'download', !!blocked || !tasks.length);
      }
    }
    function meter(id, progress, title) {
      const host = $('meter-' + id);
      if (!host || !progress) return;
      const limit = progress.total || 0, done = progress.done || 0;
      const label = tr(title) || t('Подготавливаем загрузку');
      const size = id === 'embedding' || id.startsWith('tinyasr-') ? bytes : ocrSize;
      host.firstChild.textContent = label + (limit > 0 ? ' · ' + size(done) + ' / ' + size(limit) : '');
      const bar = host.lastChild;
      bar.setAttribute('aria-label', label);
      if (limit > 0) { bar.max = limit; bar.value = done; }
      else bar.removeAttribute('value');
    }
    function note(container, text) {
      container.append(el('p', 'settings-description', text));
    }
    function card(host, title, badge, explanation, selected, id) {
      const row = el('article', 'catalogue-card' + (selected ? ' recommended' : ''));
      row.dataset.tool = id;
      row.append(el('h3', '', title), el('span', 'catalogue-badge', badge));
      if (explanation) row.append(el('p', '', explanation));
      const actions = el('div', 'model-actions');
      row.append(actions);
      host.append(row);
      return actions;
    }
    function progress(actions, id) {
      const status = el('div', 'tool-progress');
      status.id = 'meter-' + id;
      status.append(el('span'), el('progress'));
      actions.before(status);
    }
    function add(actions, label, callback, iconName, disabled, style) {
      const btn = button(label, style || 'primary', callback, iconName);
      btn.disabled = !!disabled;
      actions.append(btn);
    }
    async function invoke(action, args) {
      try {
        await call(action, args);
        closeSheet();
        reload();
      } catch (error) { fail(error); }
    }
    function source(actions, action, id) {
      add(actions, 'Hugging Face ↗', () => call(action, { id }).catch(fail), 'link', false, 'text-button');
    }
    function remove(actions, title, action, args, explanation, disabled) {
      add(actions, t('Удалить'), () => confirmSheet(t('Удалить ') + title + '?', explanation,
        t('Удалить'), () => invoke(action, args)), 'trash', disabled, 'text-button');
    }
    function renderAsr(host, catalogue, busy) {
      const preferenceLabel = el('label', 'sheet-label', t('Для импорта по умолчанию'));
      const select = el('select', 'sheet-select');
      select.id = preferenceLabel.htmlFor = 'asrDefault';
      const current = preferred(catalogue.asrPreference);
      choices(select, catalogue, current, true);
      select.onchange = async () => {
        select.disabled = true;
        try { await call('saveAsrPreference', preference(select.value)); }
        catch (error) { select.value = current; fail(error); }
        finally { select.disabled = false; reload(); }
      };
      host.append(preferenceLabel, select);
      note(host, t('GigaAM v4 встроена для русской и английской речи. Для быстрого режима TinyASR скачайте нужный пакет. Запись с микрофона не изменится.'));
      note(host, t('Веса TinyASR загружаются с Hugging Face. Коммерческое использование разрешено при соблюдении GPL v3 или более поздней версии.'));
      host.append(button(t('Лицензия и исходный код (ZIP)'), 'text-button full',
        () => call('tinyAsrSource').catch(fail), 'download'));
      for (const pack of packs(catalogue)) {
        const { id, installed, partial } = pack;
        const title = packTitle(pack);
        const job = jobs(catalogue).find(j => j.id === id);
        const badge = (installed ? t('Установлена') : t('Размер файла')) + ' · ' +
          bytes(installed && pack.diskBytes || pack.bytes) + ' · ' + pack.license;
        const actions = card(host, title, badge,
          !installed && pack.diskBytes ? t('После установки · ') + bytes(pack.diskBytes) : '',
          pack.languages.includes(current), id);
        if (job && job.active) {
          progress(actions, id);
          add(actions, t('Приостановить'), () => invoke('pauseModelDownload', { id }), 'pause', false, 'secondary');
        } else {
          if (!installed) {
            const warning = !pack.hasSpace ? t('Недостаточно места для загрузки') :
              !pack.compatible ? tr(pack.warning) || t('Недостаточно памяти') : job && tr(job.error);
            if (warning) actions.before(el('p', 'catalogue-warning', warning));
            add(actions, partial ? t('Продолжить загрузку') : t('Скачать'), () =>
              confirmSheet(title, 'TinyASR · ' + bytes(pack.bytes) + ' · ' + pack.license + '. ' +
                t('Hugging Face увидит ваш IP-адрес и запрос языкового пакета. Аудио останется на телефоне.'),
                t('Загрузить'), () => invoke('downloadModel', { id })), 'download', !pack.hasSpace || !pack.compatible);
          }
          if (installed || partial) remove(actions, title, 'deleteAsrModel', { id },
            t('Записи и расшифровки сохранятся. Для повторного распознавания на этих языках снова понадобится пакет.'), busy);
        }
        source(actions, 'catalogueSource', id);
      }
    }
    function renderOcr(host, o, names) {
      if (!o.selected || o.unavailable) return note(host, t('Состояние моделей недоступно. Откройте настройки ещё раз.'));
      note(host, t('Выбор действует для новых документов. Распознавание выполняется на телефоне.'));
      const rows = [
        ['paddle', t('Встроено'), t('Быстрый старт для русских и английских страниц.')],
        ['paddle-en', t('Встроено'), t('Для текста только на английском языке.')],
        ['openocrv2', t('Лёгкая'), t('Для повседневных сканов с небольшим расходом памяти.')],
        ['ovisocr3', t('Максимальное качество'), t('Для сложной вёрстки и таблиц. Требует больше памяти и времени.')]
      ];
      for (const [id, mode, text] of rows) {
        const selected = o.selected === id, m = o[id], ready = !m || m.ready;
        const detail = m ? ' · ' + ocrSize(m.total) + ' · Apache-2.0' : '';
        const actions = card(host, names[id], mode + detail, text, selected, id);
        if (m && m.active) {
          progress(actions, id);
          add(actions, t('Приостановить'), () => invoke('ocrCancel', { id }), 'pause', false, 'secondary');
        } else {
          if (m && m.error) actions.before(el('p', 'catalogue-warning', tr(m.error)));
          if (ready) {
            add(actions, selected ? t('Выбрана') : t('Использовать'),
              () => invoke('ocrSelect', { id }), 'check', selected || o.busy);
          } else {
            add(actions, m.partial > 0 ? t('Продолжить загрузку') : t('Скачать'), () =>
              confirmSheet(t('Загрузить ') + names[id] + '?', 'Hugging Face · ' + ocrSize(m.total) + '. ' +
                t('Сервис увидит IP-адрес и запрос файлов модели. Документы и фотографии останутся на телефоне.'),
                t('Загрузить'), () => invoke('ocrInstall', { id, confirmed: true })), 'download', o.busy);
          }
          if (m && (m.ready || m.partial > 0)) remove(actions, names[id], 'ocrRemove', { id },
            t('Документы и результаты сохранятся. Если эта модель выбрана, сканер вернётся к встроенной.'), o.busy);
        }
        if (m) source(actions, 'ocrSource', id);
      }
    }
    function renderEmbedding(host, e) {
      if (!e.downloadName || e.unavailable) return note(host, t('Состояние моделей недоступно. Откройте настройки ещё раз.'));
      note(host, t('Эмбеддинги помогают искать по смыслу в ваших заметках, записях и документах. Текст обрабатывается локально.'));
      const own = e.modelReady && e.custom;
      const actions = card(host, 'EmbeddingGemma · 300M', 'Q8_0 · ' + bytes(e.downloadBytes) + ' · Gemma',
        own ? t('Выбран свой файл. Установка стандартной версии заменит его.') :
        e.modelReady ? t('Выбрана') : t('Загрузите модель, затем включите базу знаний в инструментах чата.'), e.modelReady && !own, 'embedding');
      if (e.working && e.progress) {
        progress(actions, 'embedding');
        add(actions, t('Отмена'), () => invoke('embeddingCancel'), 'stop', false, 'secondary');
      } else if (!e.modelReady || own) {
        add(actions, e.partial > 0 ? t('Продолжить загрузку') : t('Скачать'), () =>
          confirmSheet(t('Загрузить EmbeddingGemma?'), 'Hugging Face · ' + bytes(e.downloadBytes) + '. ' +
            t('Сервис увидит IP-адрес и запрос файлов модели. Документы и фотографии останутся на телефоне.'),
            t('Условия модели'), () => invoke('embeddingDownload')), 'download', e.working);
      }
      source(actions, 'embeddingSource', '');
      if (e.modelReady || e.partial > 0) {
        const installed = own ? card(host, e.modelName, t('Свой файл') + ' · ' + bytes(e.modelBytes),
          t('Выбрана'), true, 'local-embedding') : actions;
        remove(installed, 'EmbeddingGemma', 'embeddingRemove', {},
          t('Модель и индекс будут удалены. Исходные материалы сохранятся.'), e.working);
      }
      embeddingImport(host, e);
    }
    function embeddingImport(host, e) {
      const actions = card(host, t('Свои эмбеддинги'), 'EmbeddingGemma · GGUF',
        t('Выберите один GGUF EmbeddingGemma 300M до 1,5 ГБ. Нужны 768 измерений, контекст 2048 и усреднение mean. При замене поиск перестроит индекс. Ваши материалы сохранятся.'), false, 'import-embedding');
      add(actions, t('Импорт эмбеддингов'), () => call('embeddingImport').catch(fail), 'folder', e.working || !e.downloadName, 'secondary');
    }
    function renderFiles(host, data) {
      const locked = data.busy || data.active || data.importing;
      note(host, t('Используйте проверенные файлы с подходящей лицензией. Приложение создаст локальную копию. Оригинал останется на месте.'));
      const llm = card(host, t('Языковая модель'), 'llama.cpp · GGUF',
        t('Скачайте один файл .gguf для чата, например Q4_K_M. Если скачан архив, распакуйте его. Остановите работающую модель и выберите файл.'), false, 'import-llm');
      add(llm, t('Импортировать свой GGUF'), () => call('importModel').catch(fail), 'folder', locked);
      const vision = card(host, t('Обработка изображений'), 'mmproj · GGUF',
        t('Сначала импортируйте основную модель. Затем выберите mmproj той же версии от того же автора. Для обычного текста он не нужен.'), false, 'import-mmproj');
      add(vision, t('Импортировать mmproj'), () => call('importModel', { projector: true }).catch(fail), 'image', locked, 'secondary');
      embeddingImport(host, data.embedding || {});
      note(host, t('Сканер принимает проверенные комплекты из раздела OCR. Отдельные файлы GGUF и ONNX к нему не подключаются.'));
      if (data.models.length || data.projectors.length) host.append(el('h3', 'models-subhead', t('На телефоне')));
      for (const projector of [false, true]) {
        const selected = projector ? data.config.projectorName : data.config.modelName;
        for (const m of (projector ? data.projectors : data.models)) {
          const active = selected === m.name;
          const row = card(host, m.name, (projector ? 'mmproj' : 'LLM') + ' · ' + bytes(m.bytes), '', active, m.name);
          add(row, active ? t('Выбрана') : t('Использовать'), () => activate(projector ? { projectorName: m.name } : { modelName: m.name }),
            'check', locked || active);
          remove(row, m.name, 'deleteModel', { name: m.name, projector },
            t('Файл будет удалён из приложения. Ваши записи и исходная модель останутся.'), locked);
        }
      }
    }
    return { mount, update, jobs, running, open: id => change(id, true), back: () => {
      if (!section) return false;
      change('', true);
      return true;
    } };
  }
  window.PocketModelHub = Object.freeze({ create, asr });
})();
