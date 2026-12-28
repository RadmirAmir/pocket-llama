(function () {
  'use strict';
  var _t = window.PocketI18n.t;
  window.PocketI18n.template(document.documentElement);
  var $ = function (id) {
    return document.getElementById(id);
  };
  var native = window.Studio || null,
    screen = 'library',
    selected = '',
    meeting = null;
  var summaryKey = '',
    pendingSource = null,
    libraryQuery = '',
    tab = 'summary';
  var startingUntil = 0,
    recordingRevision = 0,
    viewActive = true,
    recordPending = false,
    recording = false,
    liveText = '',
    recordId = '',
    paused = false;
  var dialogReturn = null,
    toastTimer = 0,
    searchTimer = 0,
    waveHistory = new Array(64).fill(0),
    waveFrame = 0,
    recordSamples = 0,
    localBusy = false;
  var transcriptCopying = false;
  var icons = {
    headphones:
      'M3 14v-2a9 9 0 0 1 18 0v2M3 14a2 2 0 0 1 2-2h2v9H5a2 2 0 0 1-2-2Zm18 0a2 2 0 0 0-2-2h-2v9h2a2 2 0 0 0 2-2Z',
    mark: 'M3 10v4m4-8v12m5-15v18m5-14v10m4-7v4',
    lock: 'M7 11V7a5 5 0 0 1 10 0v4M6 11h12a1 1 0 0 1 1 1v8H5v-8a1 1 0 0 1 1-1Zm6 4v2',
    search: 'm20 20-4-4M17 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0Z',
    import: 'M12 3v12m-4-4 4 4 4-4M4 16v5h16v-5',
    plus: 'M12 5v14M5 12h14',
    back: 'm14 5-7 7 7 7',
    more: 'M5 12h.01M12 12h.01M19 12h.01',
    library: 'M5 3h14v18H5zM9 7h6M9 11h6M9 15h3',
    chat: 'M5 4h14a2 2 0 0 1 2 2v11H9l-6 4V6a2 2 0 0 1 2-2Z',
    settings: 'M4 7h16M4 17h16M9 4v6M15 14v6',
    audio: 'M4 10v4m4-7v10m4-13v16m4-13v10m4-7v4',
    play: 'm9 5 11 7-11 7V5Z',
    pause: 'M8 5v14M16 5v14',
    rewind: 'M5 6v5h5M5 11a8 8 0 1 1 1 8',
    forward: 'M19 6v5h-5M19 11a8 8 0 1 0-1 8',
    download: 'M12 3v12m-5-5 5 5 5-5M4 16v5h16v-5',
    down: 'm6 9 6 6 6-6',
    up: 'm6 15 6-6 6 6',
    close: 'm6 6 12 12M6 18 18 6',
    spark: 'm12 3 2.7 6.3L21 12l-6.3 2.7L12 21l-2.7-6.3L3 12l6.3-2.7L12 3Z',
    file: 'M14 3H5v18h14V8l-5-5ZM14 3v6h5M9 13h6M9 17h4',
    check: 'm5 12 4 4L19 6',
    clock: 'M12 7v5l3 2M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z',
    people:
      'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2M16 4a4 4 0 0 1 0 8M22 21v-2a4 4 0 0 0-3-3.9M13 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0Z',
    chevron: 'm9 5 7 7-7 7',
    edit: 'm15 4 5 5M4 20l5-1L21 7l-5-5L4 14v6Z',
    trash: 'M3 6h18M9 6V3h6v3M6 6l1 15h10l1-15M10 10v7M14 10v7',
    export: 'M12 16V3m-4 4 4-4 4 4M5 12v9h14v-9',
    copy: 'M8 8h13v13H8zM16 4V2H2v14h2',
    info: 'M12 11v6M12 7h.01M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z',
    cpu: 'M6 6h12v12H6zM9 9h6v6H9zM9 2v4m6-4v4M9 18v4m6-4v4M2 9h4m-4 6h4M18 9h4m-4 6h4',
    sun: 'M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0Z',
    moon: 'M20 14A8 8 0 0 1 10 4a8.5 8.5 0 1 0 10 10Z',
    auto: 'M12 3v18M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z',
    folder: 'M3 7h18v13H3V7Zm0 0V4h6l3 3',
    image: 'M3 3h18v18H3zM7 7h.01M3 17l6-6 4 4 3-3 5 5',
    stop: 'M6 6h12v12H6z',
    reload: 'M20 4v6h-6M20 10a8 8 0 1 0-1 9',
    mic: 'M9 5a3 3 0 0 1 6 0v7a3 3 0 0 1-6 0V5ZM5 10v2a7 7 0 0 0 14 0v-2M12 19v3',
    link: 'm10 13 4-4M8 15l-1 1a4 4 0 0 1-6-6l4-4a4 4 0 0 1 6 0M13 9l1-1a4 4 0 0 1 6 6l-4 4a4 4 0 0 1-6 0'
  };
  function icon(name) {
    var s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    s.setAttribute('viewBox', '0 0 24 24');
    s.setAttribute('class', 'icon');
    s.setAttribute('aria-hidden', 'true');
    var p = document.createElementNS(s.namespaceURI, 'path');
    p.setAttribute('d', icons[name] || icons.file);
    s.appendChild(p);
    return s;
  }
  function hydrate(root) {
    root.querySelectorAll('[data-icon]').forEach(function (n) {
      n.replaceWith(icon(n.dataset.icon));
    });
  }
  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text !== undefined) n.textContent = text;
    return n;
  }
  function button(text, cls, fn, ic) {
    var b = el('button', cls);
    b.type = 'button';
    if (ic) b.appendChild(icon(ic));
    if (text) b.appendChild(el('span', '', text));
    if (fn) b.onclick = fn;
    return b;
  }
  function setIcon(node, name) {
    if (node._icon === name) return;
    node._icon = name;
    node.textContent = '';
    node.append(icon(name));
  }
  function text(node, value) {
    if (node.textContent !== value) node.textContent = value;
  }
  var rpc = window.PocketRpc.create({
    send: native
      ? function (request, action, payload) {
          native.call(request, action, payload);
        }
      : null,
    timeoutMs: 30000,
    unavailableMessage: _t('Откройте приложение Pocket Llama на телефоне.'),
    timeoutMessage: _t('Действие занимает больше времени. Попробуйте ещё раз.'),
    formatError: window.PocketI18n.status
  });
  function call(action, args) {
    return rpc.call(action, args);
  }
  function dismissToast() {
    clearTimeout(toastTimer);
    $('toast').hidden = true;
  }
  function toast(text, error) {
    clearTimeout(toastTimer);
    $('toast').textContent = text;
    $('toast').classList.toggle('error-toast', !!error);
    $('toast').hidden = false;
    toastTimer = setTimeout(
      function () {
        $('toast').hidden = true;
      },
      error ? 7000 : 3000
    );
  }
  function fail(e) {
    if (e && e.name === 'AbortError') return;
    toast(window.PocketI18n.status(e.message || String(e)), true);
  }
  function time(ms, pad) {
    var n = Math.max(0, Math.floor((ms || 0) / 1000)),
      s = String(n % 60).padStart(2, '0'),
      m = String(Math.floor(n / 60) % 60);
    return n >= 3600
      ? Math.floor(n / 3600) + ':' + m.padStart(2, '0') + ':' + s
      : (pad ? m.padStart(2, '0') : m) + ':' + s;
  }
  function durationText(samples) {
    var sec = Math.floor((samples || 0) / 16000);
    if (sec < 60) return sec + _t(' сек');
    var m = Math.floor(sec / 60);
    return m < 60 ? m + _t(' мин') : Math.floor(m / 60) + _t(' ч ') + (m % 60) + _t(' мин');
  }
  function plural(n, one, few, many) {
    if (window.PocketI18n.language() === 'en') return n === 1 ? one : many;
    return n % 10 === 1 && n % 100 !== 11
      ? one
      : n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 12 || n % 100 > 14)
        ? few
        : many;
  }
  function busyState(s) {
    return ['recording', 'paused', 'preparing', 'processing', 'summarizing', 'downloading'].indexOf(s) >= 0;
  }
  function observeRecorder(running, id) {
    const confirmed = running && startingUntil !== 0;
    if (running) startingUntil = 0;
    const next = !!running || (recording && Date.now() < startingUntil);
    if (confirmed || next !== recording || (id && id !== recordId)) recordingRevision++;
    recording = next;
    if (id) recordId = id;
  }
  var booted = false,
    isPlay = true,
    asrSelection = false,
    personalVideo = false,
    reporting = false;
  function visible() {
    return booted && viewActive && !document.hidden;
  }
  var refresh = window.PocketRefresh.create({
    enabled: () => visible() && (screen === 'library' || screen === 'detail'),
    interval: 2000,
    onError: fail,
    async read(current, force) {
      const id = screen === 'detail' ? selected : '',
        revision = recordingRevision,
        query = libraryQuery,
        page = library.page();
      const data = await call('snapshot', {
        summaryTag: id && meeting && !force ? meeting.summaryTag || '' : '',
        id,
        library: screen === 'library' && (!query || force || localBusy),
        query,
        limit: page.limit,
        offset: page.offset
      });
      if (!current()) return false;
      const wasBusy = localBusy;
      localBusy = !!data.busy;
      // An older background snapshot cannot undo a recorder transition.
      if (revision === recordingRevision) observeRecorder(data.recording, data.recordId);
      if (data.library && screen === 'library' && query === libraryQuery)
        library.render(data.library, query, page);
      if (data.meeting && id === selected && screen === 'detail') applyMeeting(data.meeting, force);
      updateRecordUI();
      return (
        wasBusy ||
        localBusy ||
        data.importing ||
        recording ||
        !!(data.meeting && busyState(data.meeting.state))
      );
    }
  });
  function poll(force) {
    return refresh.request(!!force);
  }
  function navigate(next) {
    if (screen !== next) {
      dismissToast();
      if (screen === 'detail') {
        player.leave();
        transcript.reset();
        speech.showSummary(null);
        pendingSource = meeting = null;
        selected = summaryKey = '';
        $('summaryContent').textContent = '';
      }
      speech.stop();
      refresh.suspend();
      settings.suspend();
    }
    screen = next;
    ['library', 'detail', 'speech', 'settings'].forEach((n) => ($(n + 'Screen').hidden = n !== next));
    $('navLibrary').setAttribute('aria-current', next === 'settings' ? 'false' : 'page');
    $('navSettings').setAttribute('aria-current', next === 'settings' ? 'page' : 'false');
    closeSheet();
    if (next === 'settings') settings.refresh(true);
    else return poll(true);
  }
  function openMeeting(id, source = null) {
    refresh.suspend();
    speech.showSummary(null);
    transcript.reset();
    selected = id;
    meeting = null;
    updateTranscriptTools();
    summaryKey = '';
    recordingStatus.reset();
    $('turnCount').textContent = '';
    $('summaryContent').textContent = '';
    $('detailScreen').scrollTop = 0;
    dismissToast();
    player.select(id);
    setTab('summary');
    pendingSource = source;
    return navigate('detail');
  }
  function reloadMeeting() {
    refresh.suspend();
    return poll(true);
  }
  function applyMeeting(m, force) {
    if (m.id !== selected) return;
    const previous = meeting;
    meeting = previous ? Object.assign({}, previous, m) : m;
    recordingStatus.render(meeting);
    const sk = [
      meeting.summaryTag,
      meeting.summaryNeedsUpdate,
      meeting.summaryPending,
      meeting.summaryCheckpoint,
      meeting.highlights,
      meeting.hasSummaryModel,
      meeting.state,
      meeting.asr_done,
      !!meeting.turnCount,
      !!meeting.video,
      !!meeting.imported,
      meeting.diarize,
      meeting.expected,
      !meeting.samples ? 0 : meeting.samples < 8000 ? 1 : 2
    ].join('|');
    if (!previous || previous.summary !== meeting.summary || sk !== summaryKey) {
      summaryKey = sk;
      renderSummary();
    }
    text($('turnCount'), String(meeting.turnCount || ''));
    updateTranscriptTools();
    transcript.update(meeting, force);
    if (tab === 'transcript') transcript.visible(true);
    if (pendingSource) {
      const target = pendingSource;
      pendingSource = null;
      transcript.jump(target);
    }
  }
  function setTab(next) {
    if (next !== 'summary') speech.stop();
    tab = next;
    $('summaryTab').setAttribute('aria-selected', next === 'summary');
    $('transcriptTab').setAttribute('aria-selected', next === 'transcript');
    $('summaryTab').tabIndex = next === 'summary' ? 0 : -1;
    $('transcriptTab').tabIndex = next === 'transcript' ? 0 : -1;
    $('summaryPanel').hidden = next !== 'summary';
    $('transcriptPanel').hidden = next !== 'transcript';
    pendingSource = null;
    transcript.visible(next === 'transcript');
  }
  function updateTranscriptTools() {
    $('transcriptTools').hidden = !(meeting && meeting.turnCount > 0);
    $('copyTranscript').disabled = transcriptCopying;
  }
  async function copyTranscript() {
    if (!meeting || !(meeting.turnCount > 0) || transcriptCopying) return;
    var id = selected;
    transcriptCopying = true;
    updateTranscriptTools();
    try {
      await call('copyTranscript', { id: id });
      if (id === selected && screen === 'detail') toast(_t('Расшифровка скопирована'));
    } catch (e) {
      if (id === selected) fail(e);
    } finally {
      transcriptCopying = false;
      updateTranscriptTools();
    }
  }
  function panelEmpty(host, ic, title, text, cta, fn, secondary, secondaryFn, disabled) {
    var box = el('div', 'panel-empty'),
      symbol = el('div', 'empty-icon');
    symbol.append(icon(ic));
    box.append(symbol, el('h2', '', title), el('p', '', text));
    if (cta) {
      var b = button(cta, 'primary', fn);
      b.disabled = !!disabled;
      box.append(b);
    }
    if (secondary) box.append(button(secondary, 'text-button', secondaryFn));
    host.append(box);
  }
  function reportButton(surface) {
    const report = button(
      _t('Сообщить о проблеме'),
      'text-button',
      function () {
        if (!reporting || !visible()) return;
        speech.stop();
        // Only the surface name crosses the bridge. The native form starts empty.
        call('report', { surface }).catch(fail);
      },
      'info'
    );
    report.id = surface + 'Report';
    return report;
  }
  function renderSummary() {
    var host = $('summaryContent'),
      m = meeting;
    speech.showSummary(m.summary && !busyState(m.state) ? m : null);
    host.textContent = '';
    if (m.summary) {
      var previous = m.state === 'summarizing' || m.summaryPending;
      if (!previous && m.summaryNeedsUpdate && !busyState(m.state)) {
        var update = el('div', 'inline-hint');
        update.append(
          el(
            'p',
            '',
            _t('Обновите итоги: сохранённая расшифровка уже готова, распознавать видео заново не нужно.')
          ),
          button(
            _t('Обновить итоги'),
            'primary',
            function () {
              startSummary(true);
            },
            'spark'
          )
        );
        host.append(update);
      }
      var label = el('div', 'summary-label');
      label.append(
        icon('spark'),
        el(
          'span',
          '',
          previous
            ? _t('Предыдущий конспект')
            : m.highlights
              ? _t('Ключевые реплики')
              : m.video
                ? _t('Главное из видео')
                : _t('Главное из разговора')
        )
      );
      host.append(label);
      var prose = el('div', 'summary-prose');
      renderMarkdown(prose, m.summary);
      host.append(prose);
      var note = el('p', 'draft-note');
      note.append(
        icon('info'),
        document.createTextNode(
          m.highlights
            ? _t('Реплики выбраны автоматически. Сверьте задачи и сроки с записью.')
            : _t('Конспект составлен моделью. Проверьте важные детали по ссылкам на реплики.')
        )
      );
      var footer = el('div', 'summary-footer');
      footer.append(
        button(
          _t('Скопировать'),
          'text-button',
          function () {
            call('copy', { text: m.summary })
              .then(function () {
                toast(_t('Конспект скопирован'));
              })
              .catch(fail);
          },
          'copy'
        ),
        button(_t('Сохранить'), 'text-button', exportSheet, 'export')
      );
      if (!busyState(m.state))
        footer.append(
          button(
            m.highlights ? _t('Конспект с моделью') : _t('Создать заново'),
            'text-button',
            function () {
              startSummary(true);
            },
            'spark'
          )
        );
      if (reporting) footer.append(reportButton('summary'));
      host.append(note, footer);
      return;
    }
    if (busyState(m.state)) {
      panelEmpty(
        host,
        'spark',
        m.state === 'summarizing' ? _t('Главное скоро будет здесь.') : _t('Сначала — расшифровка.'),
        _t('Можно свернуть приложение. Результат сохранится в этой записи.')
      );
      return;
    }
    if (m.video && !m.samples) {
      panelEmpty(
        host,
        'link',
        _t('Видео по ссылке.'),
        _t('Загрузим аудиодорожку и распознаем речь. После загрузки интернет для обработки не нужен.'),
        _t('Начать импорт'),
        startProcess
      );
      return;
    }
    if (!m.asr_done && m.samples < 8000 && !m.imported) {
      panelEmpty(
        host,
        'mic',
        m.samples > 0 ? _t('Запись слишком короткая.') : _t('Пока без звука.'),
        _t('Для распознавания нужно хотя бы полсекунды звука. Попробуйте записать разговор ещё раз.'),
        _t('Новая запись'),
        newRecording
      );
      return;
    }
    if (!m.asr_done) {
      panelEmpty(
        host,
        'audio',
        m.imported ? _t('Продолжим с исходного файла.') : _t('Запись сохранена.'),
        _t('Превратите разговор в текст, чтобы найти нужные слова и собрать главное.'),
        _t('Распознать запись'),
        startProcess,
        _t('Спикеры · ') + (m.diarize ? (m.expected ? m.expected : _t('Авто')) : _t('Один голос')),
        processSheet,
        false
      );
      return;
    }
    if (!m.turnCount) {
      panelEmpty(
        host,
        'audio',
        _t('Речь не найдена.'),
        _t('Возможно, в записи было слишком тихо. Оригинал доступен в плеере.'),
        _t('Распознать заново'),
        processSheet
      );
      return;
    }
    const quickFirst = m.hasSummaryModel === false;
    panelEmpty(
      host,
      'spark',
      m.video ? _t('Главное из видео') : _t('Суть разговора.'),
      m.video
        ? _t('Выберите главное из расшифровки. Каждая ссылка откроет нужный момент видео.')
        : _t('Главные мысли, решения и следующие шаги — в коротком конспекте со ссылками на источник.'),
      quickFirst ? _t('Ключевые реплики') : _t('Создать конспект'),
      quickFirst ? startHighlights : startSummary,
      quickFirst ? _t('Конспект с моделью') : _t('Ключевые реплики'),
      quickFirst ? startSummary : startHighlights
    );
    var hint = el('div', 'inline-hint');
    hint.append(
      icon('cpu'),
      el(
        'span',
        '',
        quickFirst
          ? _t(
              'Ключевые реплики можно читать и слушать сразу. Для подробного конспекта выберите модель в Настройках.'
            )
          : _t('Для быстрого обзора выберите «Ключевые реплики». Модель чата для них не нужна.')
      )
    );
    host.append(hint);
  }
  function appendRefs(node, text) {
    var re = /\[#(\d+)\]/g,
      last = 0,
      match,
      seen = new Set();
    while ((match = re.exec(text))) {
      node.appendChild(document.createTextNode(text.slice(last, match.index)));
      var idx = Number(match[1]);
      if (!seen.has(idx)) {
        seen.add(idx);
        var ref = button(
          String(idx),
          'source-ref',
          (function (n) {
            return function () {
              transcript.jump({ index: n });
            };
          })(idx),
          'file'
        );
        ref.setAttribute('aria-label', _t('Открыть реплику ') + idx);
        node.append(ref);
      }
      last = re.lastIndex;
    }
    node.appendChild(document.createTextNode(text.slice(last)));
  }
  // Keep the original Markdown for copying, export and speech. Only known task
  // rows get this presentation. All transcript and speaker text stays inert.
  function appendTask(item, line) {
    const fields =
      /^(.+?) · (Ответственный|Owner): ([^·]{1,96}) · (Срок|Due): ([^·]{1,96})((?: \[#\d{1,9}\])+)$/.exec(
        line
      );
    if (!fields || fields.slice(1, 6).some((value) => value.includes('[#'))) return false;
    const details = el('dl', 'task-details');
    function field(label, value, glyph) {
      const group = el('div'),
        term = el('dt'),
        definition = el('dd');
      term.append(icon(glyph), document.createTextNode(label));
      definition.append(el('bdi', '', value));
      if (value === 'не указан' || value === 'not specified') definition.className = 'task-missing';
      group.append(term, definition);
      details.append(group);
    }
    field(fields[2], fields[3], 'people');
    field(fields[4], fields[5], 'clock');
    appendRefs(item, fields[1] + fields[6]);
    item.append(details);
    return true;
  }
  function renderMarkdown(host, text) {
    var list = null,
      tasks = false;
    text.split('\n').forEach(function (line) {
      line = line.trim();
      if (!line) {
        list = null;
        return;
      }
      if (/^#{1,4}\s/.test(line)) {
        tasks = !meeting.video && /^#{1,4}\s+(?:Задачи|Следующие шаги|Tasks|Next steps)$/.test(line);
        var h = el('h2');
        appendRefs(h, line.replace(/^#{1,4}\s+/, ''));
        host.appendChild(h);
        list = null;
      } else if (/^[-*]\s/.test(line)) {
        if (!list) {
          list = el('ul');
          host.appendChild(list);
        }
        var li = el('li');
        var content = line.replace(/^[-*]\s+/, '');
        if (!tasks || !appendTask(li, content)) appendRefs(li, content);
        list.appendChild(li);
      } else {
        var p = el('p');
        appendRefs(p, line);
        host.appendChild(p);
        list = null;
      }
    });
  }
  async function startProcess() {
    if (!meeting) return;
    if (meeting.asr_done || meeting.asr_engine === 'legacy' || (asrSelection && (!meeting.video || meeting.samples))) {
      processSheet();
      return;
    }
    await perform('process', { id: selected, diarize: !!meeting.diarize, expected: meeting.expected || 0 });
  }
  function startHighlights() {
    if (!meeting || meeting.summary || busyState(meeting.state)) return;
    const id = selected,
      restart = !!meeting.summaryCheckpoint;
    const begin = () => {
      if (
        !visible() ||
        screen !== 'detail' ||
        id !== selected ||
        !meeting ||
        meeting.summary ||
        busyState(meeting.state)
      )
        return;
      return perform('summarize', { id, restart, highlights: true });
    };
    if (restart)
      confirmSheet(
        _t('Выбрать реплики вместо конспекта?'),
        _t(
          'Сохранённые шаги прерванного конспекта удалятся, когда реплики будут готовы. Аудио и текст сохранятся.'
        ),
        _t('Выбрать реплики'),
        begin
      );
    else return begin();
  }
  function startSummary(restart) {
    if (!visible() || screen !== 'detail' || !meeting) return;
    if (meeting.hasSummaryModel === false) return modelNeededSheet();
    // The job validates the current selection before starting the model.
    return perform('summarize', { id: selected, restart: restart === true });
  }
  async function perform(action, args) {
    if (localBusy && !busyState((meeting && meeting.state) || '')) {
      toast(_t('Сначала завершите текущую задачу'), true);
      return;
    }
    try {
      await call(action, args);
      closeSheet();
      toast(
        action === 'summarize'
          ? args.highlights
            ? _t('Выбираем главные реплики…')
            : _t('Собираем конспект на телефоне')
          : _t('Начинаем распознавание')
      );
      refresh.follow(250);
    } catch (e) {
      fail(e);
    }
  }
  function openSheet(title, content) {
    dismissToast();
    if ($('sheetOverlay').hidden) dialogReturn = document.activeElement;
    $('sheetTitle').textContent = title;
    $('sheetContent').textContent = '';
    $('sheetContent').append(content);
    $('sheetOverlay').hidden = false;
    $('sheet').scrollTop = 0;
    $('app').inert = true;
    $('recordingScreen').inert = true;
    requestAnimationFrame(function () {
      $('sheet').focus({ preventScroll: true });
    });
  }
  function closeSheet() {
    if ($('sheetOverlay').hidden) return;
    if (speech) speech.profile.close();
    $('sheetOverlay').hidden = true;
    $('app').inert = !$('recordingScreen').hidden;
    $('recordingScreen').inert = false;
    if (dialogReturn && document.contains(dialogReturn)) dialogReturn.focus({ preventScroll: true });
    else
      $(screen === 'detail' ? 'meetingMenu' : screen === 'settings' ? 'navSettings' : 'newRecording').focus({
        preventScroll: true
      });
    dialogReturn = null;
  }
  function actionRow(text, sub, ic, fn, danger) {
    var b = button('', 'sheet-action' + (danger ? ' danger-text' : ''), fn, ic),
      copy = el('span', '', text);
    if (sub) copy.appendChild(el('small', '', sub));
    b.appendChild(copy);
    return b;
  }
  function menuSheet() {
    if (!meeting) return;
    var box = el('div');
    box.append(
      actionRow(_t('Переименовать'), '', 'edit', renameSheet),
      actionRow(_t('Сохранить в файл'), _t('Конспект, текст, субтитры или оригинал'), 'export', exportSheet),
      actionRow(_t('Параметры распознавания'), _t('Спикеры и повторная обработка'), 'people', processSheet)
    );
    if (voiceSource())
      box.append(
        actionRow(_t('Создать голос из записи'), _t('Выбрать короткий фрагмент'), 'mic', function () {
          closeSheet();
          speech.fromRecording();
        })
      );
    if (meeting.summary)
      box.append(
        actionRow(_t('Создать новый конспект'), _t('Текущий конспект будет заменён'), 'spark', function () {
          confirmSheet(
            _t('Обновить конспект?'),
            _t('Модель заново прочитает расшифровку. Текущий конспект будет заменён.'),
            _t('Создать заново'),
            function () {
              closeSheet();
              startSummary(true);
            }
          );
        })
      );
    box.append(actionRow(_t('Удалить запись'), '', 'trash', deleteSheet, true));
    openSheet(_t('Эта запись'), box);
  }
  function exportSheet() {
    var box = el('div');
    [
      ['md', _t('Конспект и текст'), _t('Markdown · удобно читать и редактировать'), 'file'],
      ['srt', _t('Субтитры'), _t('SRT · с временными метками'), 'chat'],
      ['json', _t('Все данные'), _t('JSON · для других приложений'), 'folder'],
      ['wav', _t('Оригинал записи'), _t('WAV · без изменения качества'), 'audio']
    ].forEach(function (f) {
      box.append(
        actionRow(f[1], f[2], f[3], function () {
          call('export', { id: selected, format: f[0] }).then(closeSheet).catch(fail);
        })
      );
    });
    openSheet(_t('Сохранить в файл'), box);
  }
  function confirmSheet(title, text, label, fn, danger) {
    var box = el('div');
    box.append(
      el('p', 'sheet-copy', text),
      button(label, (danger ? 'danger' : 'primary') + ' full', fn),
      button(_t('Отмена'), 'text-button full cancel-button', closeSheet)
    );
    openSheet(title, box);
  }
  function deleteSheet() {
    confirmSheet(
      _t('Удалить эту запись?'),
      _t('Аудио, расшифровка и конспект будут удалены с телефона. Это действие нельзя отменить.'),
      _t('Удалить запись'),
      async function () {
        try {
          await call('delete', { id: selected });
          closeSheet();
          selected = '';
          meeting = null;
          navigate('library');
          toast(_t('Запись удалена'));
        } catch (e) {
          fail(e);
        }
      },
      true
    );
  }
  function confirmCancel() {
    confirmSheet(
      _t('Остановить обработку?'),
      _t('Запись и готовые фрагменты останутся. Вы сможете продолжить позже.'),
      _t('Остановить'),
      async function () {
        try {
          await call('cancel', { id: selected });
          closeSheet();
          toast(_t('Останавливаем. Готовые фрагменты сохранены.'));
          setTimeout(function () {
            poll(true);
          }, 500);
        } catch (e) {
          fail(e);
        }
      }
    );
  }
  // Keep the URL and the permissions in place while installing a language.
  // Checkpoints keep their original engine until the user requests a restart.
  function asrChoice(changed, item, frozen) {
    const asr = window.PocketModelHub.asr;
    const root = el('div', 'asr-choice');
    const select = el('select', 'sheet-select');
    const label = el('label', 'sheet-label', _t('Язык и модель распознавания'));
    select.id = label.htmlFor = 'asrLanguage';
    const hint = el('p');
    hint.id = 'asrHint';
    hint.setAttribute('role', 'status');
    select.setAttribute('aria-describedby', hint.id);
    const meter = el('progress');
    meter.setAttribute('aria-label', _t('Загрузка языкового пакета'));
    const download = button('', 'secondary full', transfer);
    download.id = 'asrDownload';
    root.hidden = true;
    root.append(label, select, hint, meter, download);
    let catalogue, ready = false, pending = false, timer = 0, initialized = false;
    const alive = () => root.isConnected && !$('sheetOverlay').hidden;
    const size = n => Math.round(n / 1048576) + _t(' МБ');
    const current = () => asr.packFor(catalogue, select.value);
    const active = pack => asr.jobs(catalogue).find(j => j.id === pack.id && j.active);
    function update(data) {
      clearTimeout(timer);
      if (data) {
        catalogue = data.catalogue;
        const saved = item && (frozen || item.asr_engine === 'tinyasr' || item.asr_engine === 'gigaam-v4-ctc')
          ? item : catalogue && catalogue.asrPreference;
        asr.choices(select, catalogue, initialized ? select.value : asr.preferred(saved), false);
        initialized = true;
      }
      const pack = current();
      const job = pack && active(pack);
      root.hidden = !asr.packs(catalogue).length;
      select.disabled = frozen || pending;
      ready = !pending && (!pack || pack.installed);
      meter.hidden = !job;
      download.hidden = !pack || pack.installed;
      hint.hidden = ready && !frozen;
      if (frozen && ready) hint.textContent = _t('Чтобы изменить язык или модель, начните распознавание заново.');
      if (pack && !pack.installed) {
        const error = asr.jobs(catalogue).find(j => j.id === pack.id && j.error);
        const info = asr.packTitle(pack) + ' · ' + size(pack.bytes) + ' · ' + pack.license;
        download.disabled = pending || (!job && (!pack.hasSpace || !pack.compatible));
        if (job) {
          const done = job.done || 0;
          const status = job.state === 'queued' ? _t('В очереди') :
            window.PocketI18n.status(job.stage || '') || _t('Загрузка языкового пакета');
          hint.textContent = status + ' · ' + size(done) + ' / ' + size(job.total || pack.bytes);
          meter.max = job.total || pack.bytes;
          meter.value = done;
          download.textContent = _t('Приостановить');
          if (!pending) timer = setTimeout(refreshPack, 1300);
        } else {
          const warning = !pack.hasSpace ? _t('Недостаточно места для установки TinyASR') :
            !pack.compatible ? _t('Недостаточно памяти') : error ? window.PocketI18n.status(error.error) : '';
          hint.textContent = info + '. ' + (warning ? warning + '. ' : '') +
            _t('Hugging Face увидит ваш IP-адрес и запрос языкового пакета. Аудио останется на телефоне.');
          download.textContent = pack.partial ? _t('Продолжить загрузку') : _t('Скачать языковой пакет');
        }
      }
      changed();
    }
    async function refreshPack() {
      if (!alive()) return;
      if (!visible()) { timer = setTimeout(refreshPack, 1500); return; }
      const id = select.value;
      try {
        const result = await call('catalogue');
        if (alive() && !pending && select.value === id && asr.packs(result).length) update({ catalogue: result });
      } catch (e) {
        if (alive() && select.value === id) {
          fail(e);
          timer = setTimeout(refreshPack, 3000);
        }
      }
    }
    async function transfer() {
      const pack = current();
      if (!pack || pending) return;
      pending = true;
      update();
      try {
        await call(active(pack) ? 'pauseModelDownload' : 'downloadModel', { id: pack.id });
      } catch (error) { if (alive()) fail(error); }
      finally {
        pending = false;
        if (alive()) { update(); await refreshPack(); }
      }
    }
    select.onchange = () => update();
    return {
      root, update,
      ready: () => ready,
      args: () => root.hidden || frozen ? {} : asr.preference(select.value),
      remember(choice) {
        if (choice.asr_engine && asr.preferred(choice) !== asr.preferred(catalogue.asrPreference)) {
          catalogue.asrPreference = choice;
          call('saveAsrPreference', choice).catch(fail);
        }
      }
    };
  }
  function audioSheet() {
    if (!asrSelection) return call('importAudio').catch(fail);
    const box = el('div');
    const choose = button(_t('Выбрать файл и расшифровать'), 'primary full', async () => {
      if (!choice.ready() || choose.disabled) return;
      choose.disabled = true;
      try {
        const args = choice.args();
        await call('importAudio', args);
        choice.remember(args);
        if (box.isConnected) closeSheet();
      } catch (e) { fail(e); }
      finally { choose.disabled = false; }
    }, 'folder');
    choose.id = 'chooseAudio';
    choose.disabled = true;
    const choice = asrChoice(() => { choose.disabled = !choice.ready(); });
    box.append(choice.root, choose);
    openSheet(_t('Импортировать аудио или видео'), box);
    call('config').then(choice.update).catch(() => choice.update({}));
  }
  async function videoSheet(shared) {
    var box = el('div', 'video-form'),
      input = el('input', 'sheet-input'),
      label = el('label', 'url-label', _t('Ссылка на ролик'));
    input.type = 'url';
    input.inputMode = 'url';
    input.autocomplete = 'off';
    input.maxLength = 4096;
    input.id = 'videoUrl';
    label.htmlFor = input.id;
    input.placeholder = 'https://…';
    input.value = shared || '';
    box.append(
      el('p', 'sheet-copy', _t('Вставьте ссылку на один публичный ролик. Pocket скачает звук и расшифрует речь на телефоне.')),
      label,
      input
    );
    function option(id, title, description) {
      var row = el('label', 'video-option'),
        check = el('input'),
        copy = el('span', '', title);
      check.type = 'checkbox';
      check.id = id;
      copy.append(el('small', '', description));
      row.append(check, copy);
      box.append(row);
      return check;
    }
    // A direct import is the default. An optional alternate source keeps the original link for timestamps.
    const changeSource = button('', 'secondary full', () => setSource(false, !referenceOnly));
    changeSource.id = 'videoChangeSource';
    const guide = el('div', 'video-guide');
    const modes = el('div', 'video-source-modes');
    const fromDevice = button(_t('На устройстве'), '', () => setSource(false, true));
    const fromAuthor = button(_t('Ссылка автора'), '', () => setSource(true, true));
    const onDevice = el('div');
    const onWeb = el('div');
    const media = el('input', 'sheet-input');
    const intro = box.firstElementChild;
    let referenceOnly = false;
    let publisher = false;
    if (isPlay) {
      guide.id = 'youtubeGuide';
      modes.setAttribute('role', 'group');
      modes.setAttribute('aria-label', _t('Где взять файл'));
      fromDevice.id = 'videoDevice';
      fromAuthor.id = 'videoPublisher';
      modes.append(fromDevice, fromAuthor);
      const studio = button(_t('Открыть студию автора'), 'secondary full', () => {
        call('openYoutubeStudio', {}).catch(fail);
      });
      studio.id = 'openYoutubeStudio';
      onDevice.append(
        el('p', '', _t('Эта ссылка нужна для таймкодов. Выберите аудио или видео с устройства. Свой ролик можно сохранить через студию автора.')),
        studio
      );
      const mediaLabel = el('label', 'url-label', _t('Ссылка на файл от автора'));
      media.type = 'url';
      media.inputMode = 'url';
      media.autocomplete = 'off';
      media.maxLength = 4096;
      media.id = 'videoMediaUrl';
      media.placeholder = 'https://…';
      mediaLabel.htmlFor = media.id;
      onWeb.append(
        el('p', '', _t('Нужна разрешённая копия с другого сайта. Если монтаж отличается, таймкоды могут не совпасть.')),
        mediaLabel,
        media
      );
      guide.append(modes, onDevice, onWeb);
      box.append(guide);
    }
    var rights = isPlay && option(
      'videoRights',
      _t('У меня есть право на импорт'),
      _t('Для загрузки нужно разрешение автора и сервиса. Сайт и его CDN увидят запрос и IP-адрес.')
    );
    var saveMp4 = personalVideo && option(
      'videoSaveMp4',
      _t('Сохранить видео в «Загрузки»'),
      _t('MP4 до 480p вне защищённого хранилища. Если видео сохранить не удастся, останутся звук и расшифровка.')
    );
    var automatic = option(
        'videoAutoSummary',
        _t('Создать конспект после распознавания'),
        _t('Через вашу локальную GGUF-модель')
      ),
      diarize = option(
        'videoDiarize',
        _t('Различать спикеров'),
        _t('Полезно для интервью; обработка займёт больше времени')
      );
    let highlights = false;
    automatic.disabled = true;
    var hint = el('p', 'video-model-hint', _t('Проверяем модель…')),
      issue = el('p', 'video-inline-error');
    issue.setAttribute('role', 'alert');
    issue.hidden = true;
    var working = false;
    var blocked = false;
    var submit = button(_t('Загрузить и расшифровать'), 'primary full', () => sendVideo(false), 'link');
    submit.id = 'downloadVideo';
    var local = button(_t('Привязать свой файл'), 'secondary full', () => sendVideo(true));
    local.id = 'linkVideoFile';
    const recognition = asrChoice(updateButtons);
    automatic.parentElement.before(recognition.root);
    const options = el('details', 'video-settings');
    const optionsLabel = el('summary');
    optionsLabel.setAttribute('title', _t('Параметры расшифровки'));
    function describeOptions() {
      const parts = [_t('Расшифровка')];
      if (automatic.checked) parts.push(highlights ? _t('ключевые реплики') : _t('конспект'));
      if (diarize.checked) parts.push(_t('спикеры'));
      optionsLabel.textContent = parts.join(' · ');
    }
    diarize.onchange = describeOptions;
    options.append(optionsLabel);
    const limit = el('p', 'video-limit');
    const defaultLimit = personalVideo
      ? _t('До 6 ч и 512 МБ. Если сайт ограничивает загрузку, можно привязать свой файл.')
      : isPlay
        ? _t('Прямые ссылки HTTPS, открытый HLS, разрешённые загрузки на сайтах, PeerTube и Wikimedia Commons. До 6 ч и 512 МБ. Можно привязать файл без обращения к сайту.')
        : _t('Публичный ролик до 6 часов · аудиодорожка до 512 МБ. Для загрузки нужен интернет. Кадры и слайды не анализируются.');
    limit.textContent = defaultLimit;
    function setSource(usePublisher, alternate = false) {
      const first = input.value.match(/https?:\/\/[^\s<>"\x00-\x1f]+/i);
      const isVideoPage = !!first && /^https?:\/\/(?:[a-z0-9-]+\.)*(?:youtube\.com|youtube-nocookie\.com|youtu\.be)\.?(?::\d+)?(?:[/?#]|$)/i.test(first[0]);
      referenceOnly = isVideoPage && (!personalVideo || alternate);
      const direct = personalVideo && isVideoPage && !referenceOnly;
      changeSource.hidden = !personalVideo || !isVideoPage;
      changeSource.textContent = referenceOnly
        ? _t('Вернуться к прямой загрузке') : _t('Другие способы импорта');
      if (saveMp4) {
        saveMp4.checked = false;
        saveMp4.parentElement.hidden = !direct || !/^https:\/\/(?:(?:www\.|m\.)?youtube\.com|(?:www\.)?youtube-nocookie\.com|youtu\.be)(?::443)?\//i.test(first[0]);
      }
      publisher = referenceOnly && usePublisher;
      const device = referenceOnly && !publisher;
      guide.hidden = !referenceOnly;
      intro.hidden = referenceOnly;
      if (isVideoPage && !options.isConnected) {
        automatic.parentElement.before(options);
        options.append(automatic.parentElement, diarize.parentElement, hint);
      } else if (!isVideoPage && options.isConnected) {
        options.replaceWith(automatic.parentElement, diarize.parentElement, hint);
      }
      describeOptions();
      onDevice.hidden = publisher;
      onWeb.hidden = !publisher;
      fromDevice.setAttribute('aria-pressed', String(!publisher));
      fromAuthor.setAttribute('aria-pressed', String(publisher));
      label.textContent = referenceOnly ? _t('Ссылка на видео для таймкодов') : _t('Ссылка на ролик');
      local.hidden = publisher || direct;
      local.className = device ? 'primary full' : 'secondary full';
      local.querySelector('span').textContent = device ? _t('Выбрать файл и расшифровать') : _t('Привязать свой файл');
      submit.hidden = device;
      rights.parentNode.querySelector('small').textContent = device
        ? _t('Pocket обработает выбранный файл на телефоне. Ссылка останется для перехода к репликам.')
        : _t('Для загрузки нужно разрешение автора и сервиса. Сайт и его CDN увидят запрос и IP-адрес.');
      limit.textContent = device ? _t('Аудио или видео до 6 ч. Исходный файл останется на устройстве.') :
        publisher ? _t('До 6 ч и 512 МБ. Скачаем файл с сайта автора. Таймкоды откроют исходное видео.') : defaultLimit;
      resetPermission();
    }
    function resetPermission() {
      rights.checked = false;
      issue.hidden = true;
      updateButtons();
    }
    function updateButtons() {
      submit.disabled = local.disabled = blocked || working || !recognition.ready() || (isPlay && !rights.checked);
      if (isPlay) {
        changeSource.disabled = working;
        fromDevice.disabled = fromAuthor.disabled = media.disabled = working;
        if (publisher && !media.value.trim()) submit.disabled = true;
      }
      if (isPlay) rights.disabled = working;
      if (saveMp4) saveMp4.disabled = working;
      input.disabled = working;
    }
    box.append(hint, limit, issue, submit);
    if (isPlay) {
      box.append(local, changeSource);
      rights.onchange = updateButtons;
      input.oninput = function () {
        media.value = '';
        setSource(false);
      };
      media.oninput = resetPermission;
      setSource(false);
    }
    async function sendVideo(useFile) {
      if (working || blocked || !recognition.ready() || (isPlay && !rights.checked)) return;
      if (referenceOnly && (publisher === useFile || publisher && !media.value.trim())) return;
      if (!input.value.trim()) {
        input.focus();
        return;
      }
      working = true;
      updateButtons();
      issue.hidden = true;
      const speech = recognition.args();
      var args = {
        ...speech,
        url: input.value.trim(),
        summarize: automatic.checked,
        highlights: automatic.checked && highlights,
        diarize: diarize.checked
      };
      try {
        if (isPlay) {
          args.authorized = true;
          if (useFile) {
            // The picker acknowledges opening, even if cancelled. Only the imported event closes the sheet.
            await call('linkVideoFile', args);
            recognition.remember(speech);
            return;
          }
          if (saveMp4 && saveMp4.checked && !saveMp4.parentElement.hidden) args.saveMp4 = true;
          if (publisher) {
            args.youtubeReference = args.url;
            args.url = media.value.trim();
          }
          const route = await call('videoRoute', publisher
            ? { url: args.url, youtubeReference: args.youtubeReference } : { url: args.url });
          if (!route.download) {
            issue.textContent = publisher
              ? _t('Проверьте обе ссылки. Нужны адрес одного ролика и отдельная HTTPS-ссылка на файл от автора.')
              : _t('По этой ссылке автозагрузка недоступна. Привяжите свой файл, чтобы сохранить ссылку и таймкоды.');
            issue.hidden = false;
            (publisher ? media : local).focus();
            return;
          }
        }
        var result = await call('importVideo', args);
        recognition.remember(speech);
        closeSheet();
        await openMeeting(result.id);
        refresh.follow(500);
        toast(_t('Загружаем аудиодорожку'));
      } catch (e) {
        issue.textContent = e.message || String(e);
        issue.hidden = false;
      } finally {
        working = false;
        updateButtons();
      }
    }
    openSheet(_t('Расшифровать видео по ссылке'), box);
    try {
      var config = await call('config');
      recognition.update(config);
      highlights = !config.config.modelName;
      if (highlights) {
        const label = automatic.parentNode.querySelector('span');
        label.firstChild.textContent = _t('Выбрать ключевые реплики');
        label.querySelector('small').textContent = _t('Без языковой модели, по тексту видео');
      }
      automatic.disabled = false;
      automatic.checked = true;
      function describe() {
        describeOptions();
        hint.textContent = !automatic.checked
          ? _t('Сохраним только расшифровку и звук. Конспект можно создать позже.')
          : highlights
            ? _t('Выберем ключевые реплики из разных частей видео. Их можно прослушать.')
            : _t('После расшифровки Pocket автоматически соберёт главное.');
      }
      automatic.onchange = describe;
      describe();
      blocked = !!config.busy || !!config.importing;
      updateButtons();
      if (config.busy) hint.textContent = _t('Сначала завершите текущую задачу.');
    } catch (e) {
      recognition.update({});
      hint.textContent = _t('Можно добавить расшифровку, а конспект создать позже.');
    }
  }
  function inputSheet(title, value, max, save) {
    var box = el('div'),
      input = el('input', 'sheet-input');
    input.type = 'text';
    input.maxLength = max;
    input.value = value;
    input.setAttribute('aria-label', title);
    box.append(
      input,
      button(_t('Сохранить'), 'primary full', async function () {
        if (!input.value.trim()) {
          input.focus();
          return;
        }
        try {
          await save(input.value.trim());
          closeSheet();
          reloadMeeting();
          toast(_t('Сохранено'));
        } catch (e) {
          fail(e);
        }
      })
    );
    openSheet(title, box);
  }
  function renameSheet() {
    inputSheet(_t('Название записи'), meeting.title, 120, function (title) {
      return call('rename', { id: selected, title: title });
    });
  }
  function nameSheet(speaker, name) {
    if (!meeting.asr_done || busyState(meeting.state)) return;
    inputSheet(_t('Имя спикера'), name, 80, function (value) {
      return call('name', { id: selected, speaker: speaker, name: value });
    });
  }
  function editSheet(t) {
    var box = el('div'),
      label = el('label', 'sheet-label', _t('Текст реплики')),
      input = el('textarea', 'sheet-textarea');
    input.value = t.text;
    input.maxLength = 8000;
    input.id = 'editText';
    label.htmlFor = 'editText';
    var sl = el('label', 'sheet-label', _t('Кто говорит')),
      select = el('select', 'sheet-select');
    select.id = 'editSpeaker';
    sl.htmlFor = select.id;
    (meeting.names || []).forEach(function (name, n) {
      var o = el('option', '', name);
      o.value = n;
      select.append(o);
    });
    select.value = t.speaker;
    box.append(
      label,
      input,
      sl,
      select,
      el('p', 'sheet-copy', _t('После исправления можно создать новый конспект.')),
      button(_t('Сохранить исправление'), 'primary full', async function () {
        try {
          await call('edit', {
            id: selected,
            index: t.index,
            speaker: Number(select.value),
            text: input.value
          });
          closeSheet();
          await reloadMeeting();
          toast(_t('Исправление сохранено'));
        } catch (e) {
          fail(e);
        }
      })
    );
    openSheet(_t('Реплика · ') + time(t.start), box);
  }
  function processSheet(cleanStart) {
    if (!meeting) return;
    var box = el('div'),
      nemotron = 'nemotron-q8-v1';
    var legacy = meeting.asr_engine === 'legacy';
    if (legacy && !meeting.asr_done)
      box.append(
        el(
          'p',
          'sheet-copy',
          _t('Часть записи распознана прежней моделью. Для перехода на GigaAM v4 начните заново.')
        )
      );
    box.append(
      el(
        'p',
        'sheet-copy',
        cleanStart === true || meeting.asr_done || legacy
          ? _t(
              'Повторное распознавание заменит текст, имена спикеров, исправления и конспект. Оригинал записи сохранится.'
            )
          : _t('Голоса будут обозначены номерами. Имена можно добавить после распознавания.')
      )
    );
    var label = el('label', 'choice'),
      check = el('input');
    check.type = 'checkbox';
    check.checked = !!meeting.diarize;
    label.append(el('span', '', _t('Различать спикеров')), check);
    var engineLabel = el('label', 'sheet-label', _t('Определение спикеров')),
      engine = el('select', 'sheet-select');
    engine.id = 'speakerEngine';
    engineLabel.htmlFor = engine.id;
    [
      [nemotron, _t('Nemotron · до 8 голосов')],
      ['cam++', _t('CAM++ · до 12 голосов')]
    ].forEach(function (pair) {
      var option = el('option', '', pair[1]);
      option.value = pair[0];
      engine.append(option);
    });
    engine.value = meeting.diarization_engine === 'fastdiar-medium' ? nemotron : meeting.diarization_engine || 'cam++';
    var frozen =
        cleanStart !== true &&
        !legacy &&
        !meeting.asr_done &&
        !!(meeting.turnCount || meeting.speakers_done || meeting.hasParts),
      select = el('select', 'sheet-select');
    select.id = 'speakerCount';
    for (var i = 0; i <= 12; i++) {
      var opt = el(
        'option',
        '',
        i === 0 ? _t('Авто · до 12 голосов') : i + ' ' + plural(i, _t('голос'), _t('голоса'), _t('голосов'))
      );
      opt.value = i;
      select.append(opt);
    }
    select.value = meeting.expected || 0;
    var sl = el('label', 'sheet-label', _t('Максимум спикеров'));
    sl.htmlFor = select.id;
    var hint = el(
      'p',
      'sheet-copy',
      _t('Nemotron автоматически определяет до 8 голосов. Всё обрабатывается на телефоне.')
    );
    function update() {
      var neural = engine.value === nemotron;
      engine.disabled = frozen || !check.checked;
      select.disabled = frozen || !check.checked;
      check.disabled = frozen;
      sl.hidden = select.hidden = neural;
      hint.hidden = !neural;
    }
    check.onchange = update;
    engine.onchange = update;
    update();
    function options(restart) {
      if (frozen)
        return {
          id: selected,
          diarize: !!meeting.diarize,
          expected: meeting.expected || 0,
          diarization_engine: meeting.diarization_engine || 'cam++',
          restart: false
        };
      return {
        ...recognition.args(),
        id: selected,
        diarize: check.checked,
        expected: engine.value === nemotron ? 0 : Number(select.value),
        diarization_engine: engine.value,
        restart: restart
      };
    }
    var restart = cleanStart === true || !!meeting.asr_done || legacy;
    const recognition = asrChoice(() => { submit.disabled = !recognition.ready(); }, meeting, frozen);
    const submit = button(restart ? _t('Распознать заново') : _t('Распознать запись'), 'primary full', function () {
      if (!recognition.ready()) return;
      var request = options(restart);
      if (restart)
        confirmSheet(
          _t('Распознать заново'),
          _t(
            'Повторное распознавание заменит текст, имена спикеров, исправления и конспект. Оригинал записи сохранится.'
          ),
          _t('Создать заново'),
          function () {
            perform('process', request);
          }
        );
      else perform('process', request);
    });
    submit.disabled = true;
    box.append(recognition.root, label, engineLabel, engine, hint, sl, select, submit);
    if (frozen) box.append(button(_t('Распознать заново'), 'text-button full', () => processSheet(true)));
    openSheet(_t('Распознавание'), box);
    if (asrSelection) call('config').then(recognition.update).catch(() => recognition.update({}));
    else recognition.update({});
  }
  function modelNeededSheet() {
    var box = el('div');
    box.append(
      el(
        'p',
        'sheet-copy',
        _t(
          'Для конспектов выберите небольшую модель в каталоге. Pocket подскажет подходящую для телефона. После загрузки всё работает без интернета.'
        )
      ),
      button(_t('Добавить модель'), 'primary full', function () {
        navigate('settings');
      })
    );
    if (meeting && !meeting.summary)
      box.append(button(_t('Ключевые реплики'), 'text-button full', startHighlights));
    openSheet(_t('Конспект с моделью'), box);
  }
  async function newRecording() {
    if (recording) {
      showRecording();
      return;
    }
    if (recordPending) return;
    recordPending = true;
    $('newRecording').disabled = true;
    try {
      var data = await call('record');
      startingUntil = recording && recordId === data.id ? 0 : Date.now() + 1800;
      recordingRevision++;
      recordId = data.id;
      liveText = '';
      recording = true;
      paused = false;
      recordSamples = 0;
      waveHistory.fill(0);
      showRecording();
      refresh.follow(500, 3500);
    } catch (e) {
      fail(e);
    } finally {
      recordPending = false;
      $('newRecording').disabled = false;
    }
  }
  function showRecording() {
    $('recordingScreen').hidden = false;
    $('app').inert = true;
    requestAnimationFrame(function () {
      $('minimizeRecord').focus({ preventScroll: true });
    });
    $('recordingBanner').hidden = true;
    $('recordDock').hidden = true;
    updateRecordUI();
    drawWave();
    $('finishRecording').disabled = false;
    $('pauseRecording').disabled = false;
  }
  function minimizeRecord() {
    $('recordingScreen').hidden = true;
    if ($('sheetOverlay').hidden) $('app').inert = false;
    cancelAnimationFrame(waveFrame);
    updateRecordUI();
    if (!$('recordingBanner').hidden) $('recordingBanner').focus({ preventScroll: true });
  }
  function clearLiveText() {
    liveText = '';
    text($('recordingHint'), '');
    $('pauseRecording')._live = null;
  }
  function updateRecordUI() {
    var active = recording || recordPending;
    var banner = $('recordingBanner');
    const hideBanner = !recording || !$('recordingScreen').hidden;
    if (banner.hidden !== hideBanner) banner.hidden = hideBanner;
    if ($('recordDock').hidden !== recording) $('recordDock').hidden = recording;
    const disabled = recordPending || (!active && localBusy);
    if ($('newRecording').disabled !== disabled) $('newRecording').disabled = disabled;
    if (!active && !$('recordingScreen').hidden) {
      minimizeRecord();
      if (screen !== 'detail' || selected !== recordId) openMeeting(recordId);
      else {
        navigate('detail');
      }
      setTab('transcript');
    }
    if (!active) return;
    var p = $('pauseRecording');
    if (p._paused !== paused || p._live !== liveText) {
      text(
        $('recordingHint'),
        paused
          ? _t('Можно перевести дух.\nПродолжите, когда будете готовы.')
          : liveText || _t('Можно говорить свободно.\nЭкран разрешается выключить.')
      );
      p._live = liveText;
    }
    if (p._paused !== paused) {
      $('recordingState').classList.toggle('paused', paused);
      text($('recordingState').querySelector('span'), paused ? _t('На паузе') : _t('Слушаю вас'));
      text(banner.querySelector('span'), paused ? _t('Запись на паузе') : _t('Идёт запись'));
      p._paused = paused;
      p.textContent = '';
      p.append(icon(paused ? 'play' : 'pause'), el('span', '', paused ? _t('Продолжить') : _t('Пауза')));
    }
    var value = time(recordSamples / 16, true);
    text($('bannerTimer'), value);
    text($('recordingTimer'), value);
    $('recordingTimer').classList.toggle('long', value.length > 5);
  }
  function drawWave() {
    cancelAnimationFrame(waveFrame);
    if ($('recordingScreen').hidden || document.hidden) return;
    var canvas = $('wave'),
      ctx = canvas.getContext('2d'),
      dpr = Math.min(2, window.devicePixelRatio || 1),
      w = canvas.clientWidth,
      h = canvas.clientHeight;
    if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr)) {
      canvas.width = Math.round(w * dpr);
      canvas.height = Math.round(h * dpr);
    }
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);
    var color = getComputedStyle(document.documentElement)
        .getPropertyValue(paused ? '--muted' : '--accent')
        .trim(),
      gap = w / waveHistory.length;
    ctx.fillStyle = color;
    waveHistory.forEach(function (value, n) {
      var height = 3 + Math.min(1, value) * h * 0.78,
        x = n * gap,
        alpha = 0.25 + (0.75 * n) / waveHistory.length;
      ctx.globalAlpha = alpha;
      var bw = Math.max(2, gap * 0.42),
        y = (h - height) / 2;
      if (ctx.roundRect) {
        ctx.beginPath();
        ctx.roundRect(x, y, bw, height, Math.min(3, bw / 2));
        ctx.fill();
      } else ctx.fillRect(x, y, bw, height);
    });
    ctx.globalAlpha = 1;
  }
  const library = window.PocketLibrary.create({
    $,
    el,
    button,
    icon,
    text,
    setIcon,
    busyState,
    plural,
    durationText,
    open(id, state) {
      if ((state === 'recording' || state === 'paused') && recording) showRecording();
      else openMeeting(id);
    },
    reload() {
      poll(true);
    },
    importAudio() {
      audioSheet();
    }
  });
  const transcript = window.PocketTranscript.create({
    $,
    el,
    button,
    icon,
    text,
    time,
    plural,
    busyState,
    panelEmpty,
    call,
    fail,
    toast,
    playAt: (ms) => player.playAt(ms),
    nameSheet,
    editSheet,
    startProcess,
    processSheet,
    openTab: () => setTab('transcript')
  });
  const player = window.PocketPlayer.create({
    $,
    call,
    fail,
    text,
    time,
    t: _t,
    setIcon,
    highlight: transcript.highlight
  });
  const recordingStatus = window.PocketRecordingStatus.create({ $, text, durationText, busyState, player });
  $('openSourceVideo').onclick = () => {
    if (meeting && meeting.video) call('openVideo', { id: selected, position: player.position() }).catch(fail);
  };
  $('jobCancel').onclick = confirmCancel;
  $('jobRetry').onclick = () => {
    if (!meeting) return;
    if (meeting.asr_done) startSummary();
    else if (meeting.video && !meeting.samples) startProcess();
    else processSheet();
  };
  var settings = window.PocketSettings.create({
    $,
    el,
    button,
    icon,
    setIcon,
    call,
    toast,
    fail,
    openSheet,
    closeSheet,
    confirmSheet,
    actionRow,
    enabled: () => visible() && screen === 'settings',
    t: _t
  });
  window.StudioEvents = function (event) {
    var d = event.data || {};
    switch (event.type) {
      case 'reply':
        rpc.receive(d);
        break;
      case 'speech':
        if (d.state === 'loading') player.pause();
        speech.event(d);
        break;
      case 'voiceProfile':
        speech.profile.event(d);
        break;
      case 'boot':
        booted = true;
        isPlay = d.isPlay === true;
        asrSelection = isPlay || d.tinyAsr === true;
        personalVideo = isPlay && d.personalVideo === true;
        document.body.classList.toggle('google-play', isPlay);
        $('importVideo').hidden = false;
        $('syntheticSpeech').hidden = !isPlay;
        reporting = d.reporting === true;
        if (reporting && !$('speechReport'))
          document.querySelector('#speechScreen .reader-note').append(reportButton('speech'));
        if (d.knowledgeSource && d.selection)
          openMeeting(d.selection, d.sourceSummary ? null : { start: Number(d.sourceStart) || 0 });
        else if (d.screen === 'settings') navigate('settings');
        else if (d.selection) {
          recordId = d.selection;
          poll(true);
        } else poll(true);
        break;
      case 'open':
        openMeeting(d.id);
        if (d.imported) refresh.follow(500);
        break;
      case 'videoLink':
        videoSheet(d.url);
        break;
      case 'navigate':
        if (d.screen === 'settings') navigate('settings');
        else navigate('library');
        break;
      case 'lock':
        viewActive = false;
        dismissToast();
        player.clear();
        speech.reset();
        speech.profile.background(true);
        schedule();
        rpc.cancel(_t('Введите код входа'));
        break;
      case 'resume':
        viewActive = true;
        schedule();
        break;
      case 'visibility':
        viewActive = !!d.visible;
        if (!viewActive) {
          player.pause();
          speech.reset();
          speech.profile.background();
        }
        schedule();
        break;
      case 'pulse': {
        var wasRecording = recording;
        observeRecorder(d.recording, d.id);
        if (recording && visible() && d.id === recordId) liveText = d.liveText || '';
        else clearLiveText();
        paused = !!d.paused;
        player.status(d);
        if (!recording && !wasRecording && !recordPending) break;
        if (recording) recordSamples = d.samples || 0;
        waveHistory.shift();
        waveHistory.push(paused ? 0 : Math.max(0, Math.min(1, d.level || 0)));
        if (!$('recordingScreen').hidden) {
          cancelAnimationFrame(waveFrame);
          waveFrame = requestAnimationFrame(drawWave);
        }
        updateRecordUI();
        if (wasRecording && !recording) {
          setTimeout(function () {
            poll(true);
          }, 150);
        }
        break;
      }
      case 'playbackEnd':
        player.ended(d);
        break;
      case 'error':
        toast(d.message, true);
        break;
      case 'toast':
        toast(d.message);
        break;
      case 'configChanged':
        if (screen === 'detail' && visible()) poll(true);
        else settings.refresh(true);
        break;
      case 'importProgress':
        settings.updateImport(d);
        break;
    }
  };
  window.StudioBack = function () {
    if (!$('sheetOverlay').hidden) {
      closeSheet();
      return true;
    }
    if (!$('recordingScreen').hidden) {
      minimizeRecord();
      return true;
    }
    if (screen === 'library') return false;
    if (screen === 'settings' && settings.back()) return true;
    settings.leave(() => navigate('library'));
    return true;
  };
  $('navLibrary').onclick = function () {
    if (settings.dirty()) {
      window.StudioBack();
      return;
    }
    if (screen === 'library') {
      library.reset();
      $('libraryScreen').scrollTop = 0;
    }
    navigate('library');
  };
  $('navSettings').onclick = function () {
    navigate('settings');
  };
  $('navNotes').onclick = function () {
    call('notes').catch(fail);
  };
  $('navPhotos').onclick = function () {
    call('photos').catch(fail);
  };
  $('navChat').onclick = function () {
    call('chat').catch(fail);
  };
  $('detailBack').onclick = function () {
    navigate('library');
  };
  $('meetingMenu').onclick = menuSheet;
  $('renameTitle').onclick = renameSheet;
  $('importAudio').onclick = audioSheet;
  $('importVideo').onclick = function () {
    videoSheet('');
  };
  $('newRecording').onclick = newRecording;
  $('librarySearch').oninput = function () {
    clearTimeout(searchTimer);
    library.reset();
    libraryQuery = this.value.trim();
    $('clearSearch').hidden = !libraryQuery;
    searchTimer = setTimeout(function () {
      poll(true);
    }, 260);
  };
  $('clearSearch').onclick = function () {
    $('librarySearch').value = '';
    clearTimeout(searchTimer);
    library.reset();
    libraryQuery = '';
    poll(true);
    $('librarySearch').focus();
  };
  $('summaryTab').onclick = function () {
    setTab('summary');
  };
  $('transcriptTab').onclick = function () {
    setTab('transcript');
  };
  document.querySelector('.detail-tabs').onkeydown = function (e) {
    if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') {
      setTab(tab === 'summary' ? 'transcript' : 'summary');
      $(tab + 'Tab').focus();
      e.preventDefault();
    }
  };
  $('copyTranscript').onclick = copyTranscript;
  $('closeSheet').onclick = closeSheet;
  $('sheetOverlay').onclick = function (e) {
    if (e.target === this) closeSheet();
  };
  document.addEventListener('keydown', function (e) {
    if (e.key === 'Escape' && !$('sheetOverlay').hidden) {
      closeSheet();
      e.preventDefault();
    }
    if (e.key === 'Tab' && !$('sheetOverlay').hidden) {
      var focusable = Array.from(
          $('sheet').querySelectorAll('button,input,textarea,select,[tabindex="0"]')
        ).filter(function (n) {
          return !n.disabled && !n.hidden && n.offsetParent !== null;
        }),
        first = focusable[0],
        last = focusable[focusable.length - 1];
      if (e.shiftKey && (document.activeElement === first || document.activeElement === $('sheet'))) {
        last.focus();
        e.preventDefault();
      } else if (!e.shiftKey && document.activeElement === last) {
        first.focus();
        e.preventDefault();
      }
    }
  });
  $('minimizeRecord').onclick = minimizeRecord;
  $('recordingBanner').onclick = showRecording;
  $('pauseRecording').onclick = function () {
    call('pauseRecord', { id: recordId }).catch(fail);
  };
  $('finishRecording').onclick = function () {
    this.disabled = true;
    $('pauseRecording').disabled = true;
    const id = recordId;
    call('stopRecord', { id }).catch(function (e) {
      if (recordId !== id) return;
      $('finishRecording').disabled = false;
      $('pauseRecording').disabled = false;
      fail(e);
    });
  };
  function schedule() {
    if (!visible()) {
      clearLiveText();
      refresh.suspend();
      transcript.visible(false);
      settings.suspend();
      cancelAnimationFrame(waveFrame);
      return;
    }
    if (screen === 'settings') settings.refresh(false);
    else poll(true);
    if (!$('recordingScreen').hidden) drawWave();
  }
  document.addEventListener('visibilitychange', schedule);
  window.addEventListener('resize', function () {
    if (!$('recordingScreen').hidden) drawWave();
  });
  function voiceSource() {
    if (
      isPlay ||
      screen !== 'detail' ||
      !meeting ||
      meeting.video ||
      busyState(meeting.state) ||
      !(meeting.samples >= 48000)
    )
      return null;
    return {
      id: meeting.id,
      title: meeting.title,
      position: player.position(),
      duration: meeting.samples / 16
    };
  }
  var speech = window.PocketSpeech.create({
    $,
    el,
    button,
    setIcon,
    call,
    fail,
    navigate,
    t: _t,
    openSheet,
    closeSheet,
    toast,
    time,
    source: voiceSource
  });
  document.addEventListener('visibilitychange', function () {
    if (document.hidden) speech.stop();
  });
  hydrate(document);
  if (native) {
    native.ready();
  } else {
    $('libraryList').textContent = '';
    $('libraryList').append(el('p', 'loading-line', _t('Откройте Pocket Llama на телефоне.')));
  }
})();
