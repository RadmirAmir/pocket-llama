(function () {
  'use strict';
  const _t = window.PocketI18n.t;

  function statusLabel(m) {
    switch (m.state) {
      case 'downloading':
        return _t('Загружаем аудио');
      case 'recording':
        return _t('Идёт запись');
      case 'paused':
        return _t('На паузе');
      case 'summarizing':
        return _t('Создаём конспект');
      case 'preparing':
      case 'processing':
        return _t('Распознаём · ') + Math.round((m.progress || 0) * 100) + '%';
      case 'interrupted':
        return _t('Можно продолжить');
      case 'error':
        return _t('Нужна проверка');
      default:
        return m.has_summary ? _t('Есть конспект') : m.asr_done ? _t('Распознано') : _t('Аудиозапись');
    }
  }

  function create({
    $,
    el,
    button,
    icon,
    text,
    setIcon,
    busyState,
    plural,
    durationText,
    open,
    importAudio,
    more
  }) {
    const host = $('libraryList');
    const subtitle = $('librarySubtitle');
    const next = button(_t('Показать ещё'), 'secondary full', more);
    let entries = [],
      day = '',
      showingMore = false,
      searching = false;

    function empty() {
      if (searching) {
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
          button(_t('Или добавьте готовую запись'), 'text-button', importAudio, 'import')
        );
        host.appendChild(blank);
      }
    }

    function card(id, created, time) {
      let state, previous;
      const node = button('', 'meeting-row', () => open(id, state));
      node.dataset.id = id;
      const glyph = el('span', 'meeting-glyph');
      const copy = el('div', 'meeting-copy');
      const title = el('div', 'meeting-name');
      const sub = el('div', 'meeting-subtitle');
      const duration = el('span');
      const separator = el('span', '', '·');
      const status = el('span', 'meeting-status');
      const speakers = el('span');
      const countDot = el('span', '', '·');
      sub.append(el('span', '', time), el('span', '', '·'), duration, separator, status);
      copy.append(title, sub);
      const arrow = icon('chevron');
      arrow.classList.add('row-chevron');
      node.append(glyph, copy, arrow);

      function update(m) {
        if (!previous || m.title !== previous.title) text(title, m.title);
        if (!previous || m.samples !== previous.samples) text(duration, durationText(m.samples));
        if (!previous || m.speakers !== previous.speakers) {
          if (m.speakers > 1) {
            text(speakers, m.speakers + ' ' + plural(m.speakers, _t('голос'), _t('голоса'), _t('голосов')));
            if (!speakers.parentNode) separator.before(countDot, speakers);
          } else {
            countDot.remove();
            speakers.remove();
          }
        }
        if (
          !previous ||
          state !== m.state ||
          previous.video !== m.video ||
          previous.has_summary !== m.has_summary
        ) {
          const working = busyState(m.state);
          glyph.className = 'meeting-glyph ' + (working ? 'working' : m.has_summary ? 'finished' : '');
          setIcon(glyph, working ? 'audio' : m.video ? 'play' : m.has_summary ? 'file' : 'audio');
          status.classList.toggle('working', working);
        }
        if (
          !previous ||
          state !== m.state ||
          previous.progress !== m.progress ||
          previous.has_summary !== m.has_summary ||
          previous.asr_done !== m.asr_done
        )
          text(status, statusLabel(m));
        state = m.state;
        previous = m;
      }
      return { id, created, node, update };
    }

    function populate(rows, today) {
      const locale = window.PocketI18n.locale();
      const time = new Intl.DateTimeFormat(locale, { hour: '2-digit', minute: '2-digit' });
      const date = new Intl.DateTimeFormat(locale, { day: 'numeric', month: 'long' });
      const full = new Intl.DateTimeFormat(locale, { day: 'numeric', month: 'long', year: 'numeric' });
      const fragment = document.createDocumentFragment();
      let last;
      entries = rows.map((m) => {
        const stamp = new Date(m.created);
        // A damaged legacy timestamp must not prevent opening other recordings.
        if (!Number.isFinite(stamp.getTime())) stamp.setTime(0);
        const clock = time.format(stamp);
        const midnight = stamp.setHours(0, 0, 0, 0);
        if (midnight !== last) {
          const days = Math.round((today - midnight) / 86400000);
          const formatter = stamp.getFullYear() === today.getFullYear() ? date : full;
          const group = days === 0 ? _t('Сегодня') : days === 1 ? _t('Вчера') : formatter.format(stamp);
          fragment.append(el('div', 'date-group', group));
          last = midnight;
        }
        const entry = card(m.id, m.created, clock);
        entry.update(m);
        fragment.append(entry.node);
        return entry;
      });
      if (showingMore) fragment.append(next);
      host.append(fragment);
    }

    // Service updates usually change a single row. Keep the buttons, focus,
    // date labels and scroll position until membership or grouping changes.
    function render(data, query) {
      const rows = data.items || [];
      const today = new Date();
      today.setHours(0, 0, 0, 0);
      const stamp = today.toDateString() + '|' + today.getTimezoneOffset();
      $('clearSearch').hidden = !query;
      if (
        day === stamp &&
        searching === !!query &&
        showingMore === !!data.more &&
        entries.length === rows.length &&
        entries.every((e, i) => e.id === rows[i].id && e.created === rows[i].created)
      ) {
        entries.forEach((entry, i) => entry.update(rows[i]));
        return;
      }
      const previousCount = entries.length;
      const focused = document.activeElement;
      const extend = focused === next;
      const active = focused && focused.parentElement === host && focused.dataset.id;
      day = stamp;
      searching = !!query;
      showingMore = !!data.more;
      entries = [];
      host.textContent = '';
      text(
        subtitle,
        searching
          ? _t('Ищем в названиях и расшифровках.')
          : rows.length
            ? rows.length +
              (showingMore ? '+' : '') +
              ' ' +
              plural(rows.length, _t('разговор'), _t('разговора'), _t('разговоров')) +
              _t('. Только на вашем телефоне.')
            : _t('Место для мыслей и разговоров.')
      );
      if (!rows.length) return empty();
      populate(rows, today);
      const restore =
        extend && entries.length > previousCount
          ? entries[previousCount]
          : active && entries.find((entry) => entry.id === active);
      if (restore) restore.node.focus({ preventScroll: true });
    }
    return { render };
  }
  window.PocketLibrary = Object.freeze({ create });
})();
