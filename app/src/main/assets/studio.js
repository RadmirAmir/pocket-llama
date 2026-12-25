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
  var libraryKey = '',
    detailKey = '',
    summaryKey = '',
    turnKey = '',
    libraryLimit = 100,
    libraryQuery = '',
    transcriptQuery = '',
    turns = [],
    turnTotal = 0,
    tab = 'summary';
  var turnNodes = new Map(),
    highlightedTurn = null,
    startingUntil = 0,
    viewActive = true,
    turnsAgain = false;
  var detailsLoading = false,
    turnsLoading = false,
    recordPending = false,
    recording = false,
    recordId = '',
    paused = false,
    position = 0,
    duration = 0,
    playing = false,
    speed = 1,
    seekDragging = false;
  var dialogReturn = null,
    toastTimer = 0,
    searchTimer = 0,
    transcriptTimer = 0,
    waveHistory = new Array(64).fill(0),
    waveFrame = 0,
    recordSamples = 0,
    localBusy = false;
  var transcriptCopying = false,
    turnOffset = 0,
    turnEpoch = 0;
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
    node.replaceChildren(icon(name));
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
    return n % 10 === 1 && n % 100 !== 11
      ? one
      : n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 12 || n % 100 > 14)
        ? few
        : many;
  }
  function dateGroup(ms) {
    var a = new Date(ms),
      now = new Date();
    a.setHours(0, 0, 0, 0);
    now.setHours(0, 0, 0, 0);
    var d = Math.round((now - a) / 86400000);
    return d === 0
      ? _t('Сегодня')
      : d === 1
        ? _t('Вчера')
        : new Date(ms).toLocaleDateString(window.PocketI18n.locale(), {
            day: 'numeric',
            month: 'long',
            year: a.getFullYear() !== now.getFullYear() ? 'numeric' : undefined
          });
  }
  function busyState(s) {
    return ['recording', 'paused', 'preparing', 'processing', 'summarizing', 'downloading'].indexOf(s) >= 0;
  }
  function statusLabel(m) {
    if (m.state === 'downloading') return _t('Загружаем аудио');
    return m.state === 'recording'
      ? _t('Идёт запись')
      : m.state === 'paused'
        ? _t('На паузе')
        : m.state === 'summarizing'
          ? _t('Создаём конспект')
          : m.state === 'preparing' || m.state === 'processing'
            ? _t('Распознаём · ') + Math.round((m.progress || 0) * 100) + '%'
            : m.state === 'interrupted'
              ? _t('Можно продолжить')
              : m.state === 'error'
                ? _t('Нужна проверка')
                : m.has_summary
                  ? _t('Есть конспект')
                  : m.asr_done
                    ? _t('Распознано')
                    : _t('Аудиозапись');
  }
  var booted = false;
  function visible() {
    return booted && viewActive && !document.hidden;
  }
  var refresh = window.PocketRefresh.create({
    enabled: () => visible() && (screen === 'library' || screen === 'detail'),
    interval: 2000,
    onError: fail,
    async read(current, force) {
      const id = screen === 'detail' ? selected : '',
        query = libraryQuery;
      const data = await call('snapshot', {
        id,
        library: screen === 'library' && (!query || force || localBusy),
        query,
        limit: libraryLimit
      });
      if (!current()) return false;
      const wasBusy = localBusy;
      localBusy = !!data.busy;
      recording = !!data.recording || (recording && Date.now() < startingUntil);
      recordId = data.recordId || recordId;
      if (data.library && screen === 'library' && query === libraryQuery) renderLibrary(data.library);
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
    else poll(true);
  }
  function renderLibrary(data) {
    var key = JSON.stringify(data);
    if (key === libraryKey) return;
    libraryKey = key;
    var host = $('libraryList'),
      rows = data.items || [];
    host.replaceChildren();
    $('clearSearch').hidden = !libraryQuery;
    if (!libraryQuery) {
      $('librarySubtitle').textContent = rows.length
        ? rows.length +
          (data.more ? '+' : '') +
          ' ' +
          plural(rows.length, _t('разговор'), _t('разговора'), _t('разговоров')) +
          _t('. Только на вашем телефоне.')
        : _t('Место для мыслей и разговоров.');
    } else $('librarySubtitle').textContent = _t('Ищем в названиях и расшифровках.');
    if (!rows.length) {
      if (libraryQuery) {
        var empty = el('div', 'search-empty');
        empty.append(
          icon('search'),
          el('h2', '', _t('Пока ничего не нашлось')),
          el('p', '', _t('Попробуйте другое слово или название.'))
        );
        host.appendChild(empty);
      } else {
        var blank = el('div', 'empty-library'),
          art = el('div', 'empty-art');
        ['audio', 'spark'].forEach(function (ic) {
          var paper = el('div', 'paper');
          paper.append(icon(ic), el('i', 'paper-line'), el('i', 'paper-line short'));
          art.appendChild(paper);
        });
        blank.append(
          art,
          el('h2', '', _t('Начните с разговора')),
          el('p', '', _t('Идея, встреча или лекция — запишите сейчас, вернитесь к главному позже.')),
          button(
            _t('Или добавьте готовую запись'),
            'text-button',
            function () {
              call('importAudio').catch(fail);
            },
            'import'
          )
        );
        host.appendChild(blank);
      }
      return;
    }
    var lastGroup = '';
    rows.forEach(function (m) {
      var group = dateGroup(m.created);
      if (group !== lastGroup) {
        host.appendChild(el('div', 'date-group', group));
        lastGroup = group;
      }
      var row = button('', 'meeting-row', function () {
        if ((m.state === 'recording' || m.state === 'paused') && recording) showRecording();
        else openMeeting(m.id);
      });
      row.dataset.id = m.id;
      var working = busyState(m.state),
        glyph = el('span', 'meeting-glyph ' + (working ? 'working' : m.has_summary ? 'finished' : ''));
      glyph.appendChild(icon(working ? 'audio' : m.video ? 'play' : m.has_summary ? 'file' : 'audio'));
      var copy = el('div', 'meeting-copy'),
        sub = el('div', 'meeting-subtitle');
      copy.append(el('div', 'meeting-name', m.title));
      sub.append(
        el(
          'span',
          '',
          new Date(m.created).toLocaleTimeString(window.PocketI18n.locale(), {
            hour: '2-digit',
            minute: '2-digit'
          })
        ),
        el('span', '', '·'),
        el('span', '', durationText(m.samples))
      );
      if (m.speakers > 1)
        sub.append(
          el('span', '', '·'),
          el('span', '', m.speakers + ' ' + plural(m.speakers, _t('голос'), _t('голоса'), _t('голосов')))
        );
      sub.append(
        el('span', '', '·'),
        el('span', 'meeting-status ' + (working ? 'working' : ''), statusLabel(m))
      );
      copy.append(sub);
      var arrow = icon('chevron');
      arrow.classList.add('row-chevron');
      row.append(glyph, copy, arrow);
      host.appendChild(row);
    });
    if (data.more)
      host.appendChild(
        button(_t('Показать ещё'), 'secondary full', function () {
          libraryLimit = Math.min(2000, libraryLimit + 100);
          poll(true);
        })
      );
  }
  async function openMeeting(id) {
    refresh.suspend();
    speech.showSummary(null);
    turnEpoch++;
    turnOffset = 0;
    selected = id;
    meeting = null;
    updateTranscriptTools();
    detailKey = summaryKey = turnKey = '';
    turns = [];
    transcriptQuery = '';
    $('transcriptSearch').value = '';
    $('meetingTitle').textContent = _t('Открываем запись…');
    $('meetingDate').textContent = '';
    $('meetingMeta').replaceChildren();
    $('summaryContent').replaceChildren();
    $('transcriptContent').replaceChildren();
    $('jobStatus').hidden = true;
    $('detailScreen').scrollTop = 0;
    position = 0;
    playing = false;
    duration = 0;
    renderPlayer();
    setTab('summary');
    navigate('detail');
    await loadDetail();
  }
  async function openKnowledgeSource(id, start, summary) {
    try {
      await openMeeting(id);
      if (summary) return;
      for (var n = 0; turnsLoading && n < 100; n++)
        await new Promise(function (r) {
          setTimeout(r, 30);
        });
      if (id !== selected) return;
      var data = await call('sourceTurns', { id: id, start: start });
      if (id !== selected) return;
      turnEpoch++;
      turnOffset = data.offset || 0;
      turns = data.turns;
      turnTotal = data.total;
      renderTurns(turnOffset);
      setTab('transcript');
      var turn =
          turns.find(function (t) {
            return t.end >= start;
          }) || turns[0],
        row = turn && turnNodes.get(turn.index);
      if (row) {
        row.classList.add('is-playing');
        row.scrollIntoView({ block: 'center' });
      }
    } catch (e) {
      fail(e);
    }
  }
  var detailVersion = 0;
  async function loadDetail() {
    if (!selected) return;
    const id = selected,
      version = ++detailVersion;
    detailsLoading = true;
    try {
      const detail = await call('detail', { id });
      if (id !== selected || screen !== 'detail' || version !== detailVersion) return;
      meeting = detail;
      applyMeeting(detail, true, true);
      if (busyState(detail.state)) refresh.follow(1800, 3000);
    } catch (e) {
      if (id === selected && version === detailVersion) fail(e);
    } finally {
      if (version === detailVersion) detailsLoading = false;
    }
  }
  function applyMeeting(m, force, full) {
    if (m.id !== selected) return;
    if (!meeting) meeting = m;
    else meeting = Object.assign({}, meeting, m);
    $('meetingTitle').textContent = meeting.title;
    $('renameTitle').setAttribute('aria-label', _t('Изменить название: ') + meeting.title);
    $('meetingDate').textContent =
      new Date(meeting.created).toLocaleDateString(window.PocketI18n.locale(), {
        day: 'numeric',
        month: 'long',
        year: 'numeric'
      }) +
      ' · ' +
      new Date(meeting.created).toLocaleTimeString(window.PocketI18n.locale(), {
        hour: '2-digit',
        minute: '2-digit'
      });
    var meta = $('meetingMeta');
    meta.replaceChildren();
    var a = el('span');
    a.append(icon('clock'), el('span', '', durationText(meeting.samples)));
    var b = el('span');
    b.append(icon('lock'), el('span', '', _t('На телефоне')));
    meta.append(a, b);
    if (meeting.asr_language) {
      var lang = el('span');
      lang.append(
        icon('audio'),
        el(
          'span',
          '',
          meeting.asr_engine === 'gigaam-v4-ctc'
            ? 'GigaAM v4 · RU + EN'
            : meeting.asr_language === 'en'
              ? 'EN · Moonshine'
              : 'RU · GigaAM v3'
        )
      );
      meta.append(lang);
    }
    duration = (meeting.samples || 0) / 16;
    renderPlayer();
    renderJob();
    var k = [
      meeting.asr_done,
      meeting.turnCount,
      meeting.summaryTag,
      meeting.state,
      full ? JSON.stringify(meeting.names || []) : ''
    ].join('|');
    if (!full && (!meeting.names || meeting.summary === undefined || detailKey !== k) && !detailsLoading) {
      detailKey = k;
      loadDetail();
      return;
    }
    if (full)
      detailKey = [meeting.asr_done, meeting.turnCount, meeting.summaryTag, meeting.state, ''].join('|');
    var sk = [
      meeting.summary || '',
      meeting.summaryNeedsUpdate,
      meeting.summaryPending,
      meeting.asr_done,
      meeting.state,
      meeting.turnCount
    ].join('|');
    if (sk !== summaryKey || force) {
      summaryKey = sk;
      renderSummary();
    }
    $('turnCount').textContent = meeting.turnCount || '';
    updateTranscriptTools();
    var tk = [meeting.turnCount, meeting.asr_done, JSON.stringify(meeting.names || [])].join('|');
    if (tk !== turnKey || force) {
      turnKey = tk;
      loadTurns(false);
    }
    if (meeting.state === 'recording' || meeting.state === 'paused') {
      $('player').hidden = true;
    } else $('player').hidden = !(meeting.samples > 0);
  }
  function renderVideoSource() {
    var host = $('videoSource'),
      m = meeting;
    host.hidden = !(m && m.video_url);
    host.replaceChildren();
    if (host.hidden) return;
    var line = el('div', 'source-platform');
    line.append(icon('link'), el('span', '', m.video_platform || _t('Видео по ссылке')));
    host.append(
      line,
      el('p', '', _t('Конспект по аудиодорожке. Кадры и слайды не анализируются.')),
      button(
        _t('Открыть видео'),
        'text-button',
        function () {
          call('openVideo', { id: selected, position: 0 }).catch(fail);
        },
        'play'
      )
    );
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
  function renderPlayer() {
    if (!seekDragging) {
      $('seek').max = Math.max(1, duration);
      $('seek').value = Math.min(position, duration);
      $('seek').style.setProperty('--played', Math.min(100, (position / Math.max(1, duration)) * 100) + '%');
      text($('position'), time(position));
      text($('duration'), time(duration));
    }
    setIcon($('play'), playing ? 'pause' : 'play');
    $('play').setAttribute('aria-label', playing ? _t('Пауза') : _t('Воспроизвести'));
    var speedText = String(speed).replace('.', ',') + '×';
    text($('playSpeed'), speedText);
    $('playSpeed').setAttribute('aria-label', _t('Скорость воспроизведения: ') + speedText);
  }
  function renderJob() {
    renderVideoSource();
    var host = $('jobStatus'),
      m = meeting;
    if (!m) return;
    var running = busyState(m.state) && m.state !== 'recording' && m.state !== 'paused',
      warning = m.state === 'ready' && /^Запись завершена:|^Проверьте свободное место:/.test(m.detail || ''),
      problem = m.state === 'interrupted' || m.state === 'error' || warning;
    host.hidden = !(running || problem);
    if (host.hidden) return;
    host.classList.toggle('error', problem);
    host.replaceChildren();
    var heading = el('div', 'job-heading');
    heading.append(
      el(
        'strong',
        '',
        warning
          ? m.samples > 0
            ? _t('Запись завершена раньше')
            : _t('Не удалось записать')
          : problem
            ? _t('Можно продолжить')
            : m.state === 'summarizing'
              ? _t('Собираем главное')
              : m.state === 'downloading'
                ? _t('Сохраняем звук из видео')
                : _t('Превращаем речь в текст')
      )
    );
    if (running) {
      heading.append(
        el(
          'span',
          'job-percentage',
          m.state === 'summarizing' ? _t('В работе') : Math.round((m.progress || 0) * 100) + '%'
        )
      );
      var cancel = button('', 'icon-button', confirmCancel, 'close');
      cancel.setAttribute('aria-label', _t('Остановить обработку'));
      heading.append(cancel);
    }
    host.append(heading);
    if (running) {
      var track = el('div', 'job-track'),
        fill = el('div');
      fill.style.width = Math.max(2, Math.min(100, (m.progress || 0) * 100)) + '%';
      track.setAttribute('role', 'progressbar');
      track.setAttribute('aria-valuemin', '0');
      track.setAttribute('aria-valuemax', '100');
      if (m.state !== 'summarizing')
        track.setAttribute('aria-valuenow', String(Math.round((m.progress || 0) * 100)));
      else {
        track.setAttribute('aria-valuetext', _t('Создаём конспект'));
        fill.style.width = '35%';
      }
      track.append(fill);
      host.append(track);
      var steps = el('div', 'job-steps');
      [_t('Речь'), _t('Спикеры'), _t('Текст')].forEach(function (s, i) {
        steps.appendChild(
          el(
            'span',
            m[['vad_done', 'speakers_done', 'asr_done'][i]] ? 'done' : '',
            (m[['vad_done', 'speakers_done', 'asr_done'][i]] ? '✓ ' : '') + s
          )
        );
      });
      if (m.state !== 'summarizing' && m.state !== 'downloading') host.append(steps);
    }
    if (m.detail) host.appendChild(el('p', 'job-detail', window.PocketI18n.status(m.detail)));
    if (problem && !warning) {
      host.appendChild(
        button(
          m.asr_done
            ? _t('Продолжить конспект')
            : m.video_url && !m.samples
              ? _t('Повторить импорт')
              : _t('Продолжить распознавание'),
          'text-button',
          function () {
            m.asr_done ? startSummary() : m.video_url && !m.samples ? startProcess() : processSheet();
          },
          'reload'
        )
      );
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
  function renderSummary() {
    var host = $('summaryContent'),
      m = meeting;
    speech.showSummary(m.summary && !busyState(m.state) ? m : null);
    host.replaceChildren();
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
          previous ? _t('Предыдущий конспект') : m.video_url ? _t('Главное из видео') : _t('Главное из разговора')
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
          _t('Конспект составлен моделью. Проверьте важные детали по ссылкам на реплики.')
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
            _t('Создать заново'),
            'text-button',
            function () {
              startSummary(true);
            },
            'spark'
          )
        );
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
    if (m.video_url && !m.samples) {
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
    panelEmpty(
      host,
      'spark',
      _t('Суть разговора.'),
      _t('Главные мысли, решения и следующие шаги — в коротком конспекте со ссылками на источник.'),
      _t('Создать конспект'),
      startSummary
    );
    var hint = el('div', 'inline-hint');
    hint.append(
      icon('cpu'),
      el(
        'span',
        '',
        _t('Для конспекта используется ваша локальная модель. Впервые её нужно добавить в Настройках.')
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
              showSource(n);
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
  function renderMarkdown(host, text) {
    var list = null;
    text.split('\n').forEach(function (line) {
      line = line.trim();
      if (!line) {
        list = null;
        return;
      }
      if (/^#{1,4}\s/.test(line)) {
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
        appendRefs(li, line.replace(/^[-*]\s+/, ''));
        list.appendChild(li);
      } else {
        var p = el('p');
        appendRefs(p, line);
        host.appendChild(p);
        list = null;
      }
    });
  }
  async function loadTurns(append, offsetOverride) {
    if (!meeting) return;
    if (turnsLoading) {
      turnsAgain = true;
      return;
    }
    turnsLoading = true;
    var id = selected,
      query = transcriptQuery,
      epoch = turnEpoch,
      offset =
        offsetOverride !== undefined ? offsetOverride : append ? turnOffset + turns.length : turnOffset;
    try {
      var data = await call('turns', { id: id, query: query, offset: offset });
      if (epoch !== turnEpoch || id !== selected || query !== transcriptQuery) return;
      if (!append) turnOffset = data.offset === undefined ? offset : data.offset;
      turns = append ? turns.concat(data.turns) : data.turns;
      turnTotal = data.total;
      renderTurns(turnOffset);
    } catch (e) {
      if (epoch === turnEpoch) fail(e);
    } finally {
      turnsLoading = false;
      if (turnsAgain) {
        turnsAgain = false;
        setTimeout(function () {
          loadTurns(false);
        }, 0);
      }
    }
  }
  function highlighted(node, text, query) {
    if (!query) {
      node.textContent = text;
      return;
    }
    var at = 0,
      lower = text.toLocaleLowerCase(window.PocketI18n.locale()),
      q = query.toLocaleLowerCase(window.PocketI18n.locale()),
      i;
    while ((i = lower.indexOf(q, at)) >= 0) {
      node.appendChild(document.createTextNode(text.slice(at, i)));
      node.appendChild(el('mark', '', text.slice(i, i + query.length)));
      at = i + query.length;
    }
    node.appendChild(document.createTextNode(text.slice(at)));
  }
  function renderTurns(baseOffset) {
    var host = $('transcriptContent');
    host.replaceChildren();
    turnNodes.clear();
    highlightedTurn = null;
    if (transcriptQuery)
      host.appendChild(
        el(
          'div',
          'search-count',
          turnTotal + ' ' + plural(turnTotal, _t('совпадение'), _t('совпадения'), _t('совпадений'))
        )
      );
    if (!turns.length) {
      if (transcriptQuery)
        panelEmpty(host, 'search', _t('Нет совпадений.'), _t('Попробуйте другое слово или короткую фразу.'));
      else if (meeting.asr_done)
        panelEmpty(
          host,
          'audio',
          _t('Речь не найдена.'),
          _t('Прослушайте оригинал и проверьте, слышны ли голоса.')
        );
      else if (busyState(meeting.state))
        panelEmpty(
          host,
          'audio',
          _t('Слова появляются постепенно.'),
          _t('Распознаём запись небольшими фрагментами, чтобы беречь память телефона.')
        );
      else
        panelEmpty(
          host,
          'file',
          _t('У каждого слова — своё место.'),
          _t('В расшифровке будут время, реплики и спикеры. Нажмите на текст, чтобы услышать оригинал.'),
          _t('Распознать запись'),
          startProcess,
          _t('Настроить спикеров'),
          processSheet
        );
      $('moreTurns').hidden = true;
      return;
    }
    var colors = [
      'var(--muted)',
      'var(--green)',
      'var(--speaker-2)',
      'var(--speaker-3)',
      'var(--speaker-4)',
      'var(--speaker-5)'
    ];
    var frag = document.createDocumentFragment();
    turns.forEach(function (t) {
      var row = el('article', 'turn');
      row.dataset.index = t.index;
      turnNodes.set(t.index, row);
      row.dataset.start = t.start;
      row.dataset.end = t.end;
      row.style.setProperty('--speaker', colors[t.speaker % colors.length]);
      var heading = el('div', 'turn-heading'),
        speaker = button('', 'speaker-button', function () {
          nameSheet(t.speaker, t.name);
        });
      speaker.append(el('span', 'speaker-number', t.speaker || '?'), el('span', '', t.name));
      speaker.disabled = !meeting.asr_done || busyState(meeting.state);
      var stamp = button(time(t.start), 'turn-time', function () {
        playAt(t.start);
      });
      stamp.setAttribute('aria-label', _t('Слушать с ') + time(t.start));
      var edit = button(
        '',
        'edit-turn',
        function () {
          editSheet(t);
        },
        'edit'
      );
      edit.setAttribute('aria-label', _t('Исправить реплику ') + t.index);
      edit.hidden = !meeting.asr_done || busyState(meeting.state);
      heading.append(speaker, stamp, edit);
      var text = button('', 'turn-text', function () {
        playAt(t.start);
      });
      highlighted(text, t.text, transcriptQuery);
      row.append(heading, text);
      frag.appendChild(row);
    });
    host.append(frag);
    $('moreTurns').hidden = (baseOffset || 0) + turns.length >= turnTotal;
    if (!meeting.asr_done)
      host.appendChild(
        el('p', 'draft-note', _t('Распознавание продолжается. Метки спикеров могут уточняться.'))
      );
    else {
      var note = el('p', 'draft-note');
      note.append(
        icon('info'),
        document.createTextNode(
          _t('Метки спикеров приблизительные. Нажмите имя или карандаш, чтобы исправить.')
        )
      );
      host.append(note);
    }
  }
  async function showSource(index) {
    var id = selected,
      epoch = ++turnEpoch;
    clearTimeout(transcriptTimer);
    transcriptQuery = '';
    $('transcriptSearch').value = '';
    try {
      var source = await call('source', { id: id, index: index });
      if (selected !== id || epoch !== turnEpoch) return;
      var data = await call('sourceTurns', { id: id, start: source.start });
      if (selected !== id || epoch !== turnEpoch) return;
      epoch = ++turnEpoch;
      turnOffset = data.offset || 0;
      turns = data.turns;
      turnTotal = data.total;
      renderTurns(turnOffset);
      setTab('transcript');
      var row = turnNodes.get(index);
      if (row) {
        row.classList.add('is-playing');
        row.tabIndex = -1;
        row.scrollIntoView({ block: 'center' });
        row.focus({ preventScroll: true });
      } else toast(_t('Реплика не найдена'), true);
    } catch (e) {
      if (selected === id && epoch === turnEpoch) fail(e);
    }
  }
  async function startProcess() {
    if (!meeting) return;
    if (meeting.asr_done || meeting.asr_engine === 'legacy') {
      processSheet();
      return;
    }
    await perform('process', { id: selected, diarize: !!meeting.diarize, expected: meeting.expected || 0 });
  }
  async function startSummary(restart) {
    if (!meeting) return;
    try {
      var c = await call('config');
      if (!c.config.modelName) {
        modelNeededSheet();
        return;
      }
      await perform('summarize', { id: selected, restart: restart === true });
    } catch (e) {
      fail(e);
    }
  }
  async function perform(action, args) {
    if (localBusy && !busyState((meeting && meeting.state) || '')) {
      toast(_t('Сначала завершите текущую задачу'), true);
      return;
    }
    try {
      await call(action, args);
      closeSheet();
      toast(action === 'summarize' ? _t('Собираем конспект на телефоне') : _t('Начинаем распознавание'));
      refresh.follow(250);
    } catch (e) {
      fail(e);
    }
  }
  function openSheet(title, content) {
    clearTimeout(toastTimer);
    $('toast').hidden = true;
    dialogReturn = document.activeElement;
    $('sheetTitle').textContent = title;
    $('sheetContent').replaceChildren(content);
    $('sheetOverlay').hidden = false;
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
          libraryKey = '';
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
    input.placeholder = 'https://youtu.be/…';
    input.value = shared || '';
    box.append(
      el(
        'p',
        'sheet-copy',
        _t('Сохраним звук и превратим его в текст и конспект. Всё распознавание — на телефоне.')
      ),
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
    automatic.disabled = true;
    var hint = el('p', 'video-model-hint', _t('Проверяем модель…')),
      issue = el('p', 'video-inline-error');
    issue.setAttribute('role', 'alert');
    issue.hidden = true;
    var working = false;
    var submit = button(
      _t('Добавить видео'),
      'primary full',
      async function () {
        if (working) return;
        if (!input.value.trim()) {
          input.focus();
          return;
        }
        working = true;
        submit.disabled = true;
        issue.hidden = true;
        try {
          var result = await call('importVideo', {
            url: input.value.trim(),
            summarize: automatic.checked,
            diarize: diarize.checked
          });
          closeSheet();
          await openMeeting(result.id);
          refresh.follow(500);
          toast(_t('Загружаем аудиодорожку'));
        } catch (e) {
          issue.textContent = e.message || String(e);
          issue.hidden = false;
        } finally {
          working = false;
          submit.disabled = false;
        }
      },
      'link'
    );
    box.append(
      hint,
      el(
        'p',
        'video-limit',
        _t(
          'Публичный ролик до 6 часов · аудиодорожка до 512 МБ. Для загрузки нужен интернет. Кадры и слайды не анализируются.'
        )
      ),
      issue,
      submit
    );
    openSheet(_t('Видео по ссылке'), box);
    try {
      var config = await call('config');
      var hasModel = !!config.config.modelName;
      automatic.disabled = !hasModel;
      automatic.checked = hasModel;
      hint.textContent = hasModel
        ? _t('После расшифровки Pocket автоматически соберёт главное.')
        : _t('Сейчас доступна расшифровка. Для конспекта добавьте GGUF в Настройках.');
      if (!hasModel)
        hint.append(
          button(
            _t('Добавить модель'),
            'text-button',
            function () {
              closeSheet();
              navigate('settings');
            },
            'cpu'
          )
        );
      submit.disabled = !!config.busy || !!config.importing;
      if (config.busy) hint.textContent = _t('Сначала завершите текущую задачу.');
    } catch (e) {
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
          detailKey = summaryKey = turnKey = '';
          loadDetail();
          libraryKey = '';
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
          summaryKey = turnKey = '';
          await loadDetail();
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
    engine.value = meeting.diarization_engine || 'cam++';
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
        id: selected,
        diarize: check.checked,
        expected: engine.value === nemotron ? 0 : Number(select.value),
        diarization_engine: engine.value,
        restart: restart
      };
    }
    var restart = cleanStart === true || !!meeting.asr_done || legacy;
    box.append(
      label,
      engineLabel,
      engine,
      hint,
      sl,
      select,
      button(restart ? _t('Распознать заново') : _t('Распознать запись'), 'primary full', function () {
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
      })
    );
    if (frozen) box.append(button(_t('Распознать заново'), 'text-button full', () => processSheet(true)));
    openSheet(_t('Распознавание'), box);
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
    openSheet(_t('Добавим немного смысла.'), box);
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
      recordId = data.id;
      startingUntil = Date.now() + 1800;
      recording = true;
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
    drawWave();
    $('finishRecording').disabled = false;
    $('pauseRecording').disabled = false;
  }
  function minimizeRecord() {
    $('recordingScreen').hidden = true;
    if ($('sheetOverlay').hidden) $('app').inert = false;
    cancelAnimationFrame(waveFrame);
    updateRecordUI();
  }
  function updateRecordUI() {
    var active = recording || recordPending;
    var banner = $('recordingBanner');
    banner.hidden = !active || !$('recordingScreen').hidden;
    $('newRecording').disabled = recordPending || (!active && localBusy);
    if (!active && !$('recordingScreen').hidden) {
      minimizeRecord();
      if (selected !== recordId) openMeeting(recordId);
      else {
        navigate('detail');
        loadDetail();
      }
      setTab('transcript');
    }
    $('recordingState').classList.toggle('paused', paused);
    text($('recordingState').querySelector('span'), paused ? _t('На паузе') : _t('Слушаю вас'));
    text(
      $('recordingHint'),
      paused
        ? _t('Можно перевести дух.\nПродолжите, когда будете готовы.')
        : _t('Можно говорить свободно.\nЭкран разрешается выключить.')
    );
    $('recordingHint').style.whiteSpace = 'pre-line';
    var p = $('pauseRecording');
    if (p._paused !== paused) {
      p._paused = paused;
      p.replaceChildren(
        icon(paused ? 'play' : 'pause'),
        el('span', '', paused ? _t('Продолжить') : _t('Пауза'))
      );
    }
    text($('bannerTimer'), time(recordSamples / 16, true));
    text($('recordingBanner').querySelector('span'), paused ? _t('Запись на паузе') : _t('Идёт запись'));
    var value = time(recordSamples / 16, true);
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
  async function playAt(ms) {
    if (!meeting) return;
    try {
      await call('play', { id: selected, position: ms });
      position = ms;
      playing = true;
      renderPlayer();
    } catch (e) {
      fail(e);
    }
  }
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
        if (d.state === 'loading' && playing) {
          playing = false;
          renderPlayer();
        }
        speech.event(d);
        break;
      case 'voiceProfile':
        speech.profile.event(d);
        break;
      case 'boot':
        booted = true;
        if (d.knowledgeSource && d.selection)
          openKnowledgeSource(d.selection, Number(d.sourceStart) || 0, !!d.sourceSummary);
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
          speech.reset();
          speech.profile.background();
        }
        schedule();
        break;
      case 'pulse': {
        var wasRecording = recording;
        recording = !!d.recording || (recording && Date.now() < startingUntil);
        paused = !!d.paused;
        if (d.id) recordId = d.id;
        if (recording) recordSamples = d.samples || 0;
        waveHistory.shift();
        waveHistory.push(paused ? 0 : Math.max(0, Math.min(1, d.level || 0)));
        if (!$('recordingScreen').hidden) {
          cancelAnimationFrame(waveFrame);
          waveFrame = requestAnimationFrame(drawWave);
        }
        if (d.playerId === selected) {
          position = d.position || 0;
          duration = d.duration || duration;
          playing = !!d.playing;
          renderPlayer();
          var next = null;
          if (playing) {
            var lo = 0,
              hi = turns.length - 1,
              best = -1;
            while (lo <= hi) {
              var mid = (lo + hi) >> 1;
              if (turns[mid].start <= position) {
                best = mid;
                lo = mid + 1;
              } else hi = mid - 1;
            }
            if (best >= 0 && position < turns[best].end) next = turnNodes.get(turns[best].index);
          }
          if (next !== highlightedTurn) {
            if (highlightedTurn) highlightedTurn.classList.remove('is-playing');
            if (next) next.classList.add('is-playing');
            highlightedTurn = next;
          }
        } else if (!d.playing && playing) {
          playing = false;
          renderPlayer();
        }
        updateRecordUI();
        if (wasRecording && !recording) {
          libraryKey = '';
          setTimeout(function () {
            poll(true);
          }, 150);
        }
        break;
      }
      case 'playbackEnd':
        playing = false;
        position = duration;
        renderPlayer();
        break;
      case 'error':
        toast(d.message, true);
        break;
      case 'toast':
        toast(d.message);
        break;
      case 'configChanged':
        settings.refresh(true);
        break;
      case 'importProgress':
        var status = $('runtimeStatus');
        if (status)
          status.textContent =
            _t('Добавляем модель · ') +
            settings.bytes(d.done) +
            (d.total > 0 ? _t(' из ') + settings.bytes(d.total) : '');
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
    settings.leave(() => navigate('library'));
    return true;
  };
  $('navLibrary').onclick = function () {
    if (settings.dirty()) {
      window.StudioBack();
      return;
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
  $('importAudio').onclick = function () {
    call('importAudio').catch(fail);
  };
  $('importVideo').onclick = function () {
    videoSheet('');
  };
  $('newRecording').onclick = newRecording;
  $('librarySearch').oninput = function () {
    clearTimeout(searchTimer);
    libraryQuery = this.value.trim();
    $('clearSearch').hidden = !libraryQuery;
    searchTimer = setTimeout(function () {
      libraryKey = '';
      poll(true);
    }, 260);
  };
  $('clearSearch').onclick = function () {
    $('librarySearch').value = '';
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
  $('transcriptSearch').oninput = function () {
    clearTimeout(transcriptTimer);
    transcriptQuery = this.value.trim();
    turnOffset = 0;
    turnEpoch++;
    transcriptTimer = setTimeout(function () {
      loadTurns(false);
    }, 240);
  };
  $('moreTurns').onclick = function () {
    loadTurns(true);
  };
  $('copyTranscript').onclick = copyTranscript;
  $('play').onclick = async function () {
    try {
      await call('play', { id: selected });
      playing = !playing;
      renderPlayer();
    } catch (e) {
      fail(e);
    }
  };
  $('rewind').onclick = function () {
    playAt(Math.max(0, position - 15000));
  };
  $('forward').onclick = function () {
    playAt(Math.min(duration, position + 15000));
  };
  $('playSpeed').onclick = async function () {
    var values = [1, 1.25, 1.5, 2],
      next = values[(values.indexOf(speed) + 1) % values.length];
    try {
      await call('speed', { value: next });
      speed = next;
      renderPlayer();
    } catch (e) {
      fail(e);
    }
  };
  $('seek').onpointerdown = function () {
    seekDragging = true;
  };
  $('seek').oninput = function () {
    seekDragging = true;
    $('position').textContent = time(Number(this.value));
    this.style.setProperty('--played', (Number(this.value) / Math.max(1, duration)) * 100 + '%');
  };
  $('seek').onchange = function () {
    position = Number(this.value);
    seekDragging = false;
    call('seek', { id: selected, position: position }).catch(fail);
    renderPlayer();
  };
  $('seek').onpointercancel = function () {
    seekDragging = false;
  };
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
    call('stopRecord', { id: recordId }).catch(function (e) {
      $('finishRecording').disabled = false;
      fail(e);
    });
  };
  function schedule() {
    if (!visible()) {
      refresh.suspend();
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
      screen !== 'detail' ||
      !meeting ||
      meeting.video_url ||
      busyState(meeting.state) ||
      !(meeting.samples >= 48000)
    )
      return null;
    return { id: meeting.id, title: meeting.title, position: position, duration: meeting.samples / 16 };
  }
  var speech = window.PocketSpeech.create({
    $,
    el,
    button,
    icon,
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
    $('libraryList').replaceChildren(el('p', 'loading-line', _t('Откройте Pocket Llama на телефоне.')));
  }
})();
