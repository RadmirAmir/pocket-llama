(function (root) {
  'use strict';
  const _t = root.PocketI18n.t;
  const PAGE = 100;

  function create({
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
    playAt,
    nameSheet,
    editSheet,
    startProcess,
    processSheet,
    openTab
  }) {
    const host = $('transcriptContent'),
      screen = $('detailScreen'),
      search = $('transcriptSearch');
    const earlier = $('previousTurns'),
      later = $('moreTurns');
    const count = el('div', 'search-count'),
      body = el('div'),
      note = el('p', 'draft-note');
    const turnNodes = new Map();
    let turns = [],
      pages = [],
      total = 0,
      query = '',
      meeting = null;
    let selected = false,
      dirty = true,
      ticket = 0,
      running = false,
      timer = 0;
    let highlightedTurn = null,
      playback = null,
      citation = null;

    function invalidate() {
      clearTimeout(timer);
      timer = 0;
      ++ticket;
      dirty = true;
    }
    function clear() {
      pages = [];
      turns = [];
      total = 0;
      highlightedTurn = null;
      citation = null;
      turnNodes.clear();
      host.textContent = body.textContent = '';
      earlier.hidden = later.hidden = true;
    }
    function reset() {
      invalidate();
      selected = false;
      running = false;
      meeting = null;
      search.value = query = '';
      playback = null;
      clear();
    }
    function visible(value) {
      // Explicitly opening the tab takes precedence over a pending jump.
      if (value && !selected) ++ticket;
      selected = value;
      if (!value) {
        if (timer || running) invalidate();
        else ++ticket;
        running = false;
      } else if (dirty) read();
    }
    function update(next, force) {
      if (
        force ||
        !meeting ||
        meeting.turnCount !== next.turnCount ||
        meeting.asr_done !== next.asr_done ||
        busyState(meeting.state) !== busyState(next.state)
      ) {
        if (meeting && (meeting.id !== next.id || (meeting.asr_done && !next.asr_done))) {
          invalidate();
          clear();
          search.value = query = '';
        }
        dirty = true;
      }
      meeting = next;
      if (selected && dirty && !timer) read();
    }
    // There is only one ordinary read in flight. Input can change while it
    // runs. Once it settles, fetch the last query, not every intermediate one.
    async function read(direction = 0) {
      if (!meeting || !selected || running || timer) return;
      const id = meeting.id,
        generation = ticket;
      const current = () => generation === ticket && selected;
      const previous = pages[0],
        last = pages[pages.length - 1];
      if (direction && !previous) return;
      const offset =
        direction > 0
          ? last.offset + last.rows.length
          : direction < 0
            ? Math.max(0, previous.offset - PAGE)
            : previous
              ? previous.offset
              : 0;
      const token = {};
      running = token;
      dirty = false;
      try {
        const fetchPage = async (start) => {
          const data = await call('turns', { id, query, offset: start });
          return {
            offset: data.offset === undefined ? start : data.offset,
            rows: data.turns,
            total: data.total
          };
        };
        const page = meeting.turnCount === 0 ? { offset: 0, rows: [], total: 0 } : await fetchPage(offset);
        if (!current()) return;
        if (!page.rows.length && page.offset > 0) {
          if (direction > 0) {
            later.hidden = true;
            return;
          }
          clear();
          dirty = true;
          return;
        }
        let next = [page];
        if (direction > 0) next = [last, page];
        else if (direction < 0) next = [page, previous];
        else if (pages.length > 1 && page.offset + page.rows.length < page.total) {
          const second = await fetchPage(page.offset + page.rows.length);
          if (!current()) return;
          if (second.rows.length) next.push(second);
        }
        render(next, page.total, direction);
      } catch (error) {
        if (current()) {
          fail(error);
          if (!dirty) {
            running = false;
            dirty = true;
          }
        }
      } finally {
        if (running === token) {
          running = false;
          if (dirty && !timer) read();
        }
      }
    }
    // A source jump already returns the destination page. It supersedes any
    // in-flight read, without fetching page one or waiting for a polling timer.
    async function jump(target) {
      if (!meeting) return;
      invalidate();
      running = false;
      const generation = ticket,
        id = meeting.id;
      try {
        const data = await call('sourceTurns', { id, ...target });
        if (ticket !== generation || !meeting || id !== meeting.id) return;
        const turn =
          target.index !== undefined
            ? data.turns.find((t) => t.index === target.index)
            : data.turns.find((t) => t.end > target.start);
        if (!turn) return toast(_t('Реплика не найдена'), true);
        search.value = query = '';
        dirty = false;
        clear();
        render([{ offset: data.offset || 0, rows: data.turns }], data.total, 0);
        openTab();
        const row = turnNodes.get(turn.index);
        citation = row;
        row.classList.add('is-playing');
        focusRow(row, true);
      } catch (error) {
        if (ticket === generation) fail(error);
      }
    }
    function focusRow(row, center) {
      row.tabIndex = -1;
      if (center) row.scrollIntoView({ block: 'center' });
      row.focus({ preventScroll: true });
    }
    search.oninput = function () {
      invalidate();
      query = search.value.trim();
      clear();
      timer = setTimeout(() => {
        timer = 0;
        read();
      }, 240);
    };
    earlier.onclick = () => read(-1);
    later.onclick = () => read(1);

    function highlighted(node, text, query) {
      if (!query) {
        node.textContent = text;
        return;
      }
      // A one-letter query in a long manual edit must not create
      // thousands of nodes per row. Keep the rest as untouched text.
      let matches = 0;
      var at = 0,
        lower = text.toLocaleLowerCase(window.PocketI18n.locale()),
        q = query.toLocaleLowerCase(window.PocketI18n.locale()),
        i;
      while (matches < 64 && (i = lower.indexOf(q, at)) >= 0) {
        matches++;
        node.appendChild(document.createTextNode(text.slice(at, i)));
        node.appendChild(el('mark', '', text.slice(i, i + query.length)));
        at = i + query.length;
      }
      node.appendChild(document.createTextNode(text.slice(at)));
    }
    function empty() {
      if (query)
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
    }
    const colors = [
      'var(--muted)',
      'var(--green)',
      'var(--speaker-2)',
      'var(--speaker-3)',
      'var(--speaker-4)',
      'var(--speaker-5)'
    ];
    function createRow(t, locked) {
      var row = el('article', 'turn');
      row.dataset.index = t.index;

      row.dataset.start = t.start;
      row.dataset.end = t.end;
      row.style.setProperty('--speaker', colors[t.speaker % colors.length]);
      var heading = el('div', 'turn-heading'),
        speaker = button('', 'speaker-button', function () {
          nameSheet(t.speaker, t.name);
        });
      speaker.append(el('span', 'speaker-number', t.speaker || '?'), el('span', '', t.name));
      speaker.disabled = locked;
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
      edit.hidden = locked;
      heading.append(speaker, stamp, edit);
      var text = button('', 'turn-text', function () {
        playAt(t.start);
      });
      highlighted(text, t.text, query);
      row.append(heading, text);
      return row;
    }
    function same(a, b) {
      return (
        a.index === b.index &&
        a.start === b.start &&
        a.end === b.end &&
        a.text === b.text &&
        a.speaker === b.speaker &&
        a.name === b.name
      );
    }
    function refreshNote() {
      note.textContent = '';
      if (!meeting.asr_done)
        note.textContent = _t('Распознавание продолжается. Метки спикеров могут уточняться.');
      else
        note.append(
          icon('info'),
          document.createTextNode(
            _t('Метки спикеров приблизительные. Нажмите имя или карандаш, чтобы исправить.')
          )
        );
    }
    let previousLock, completed;
    // Keep at most two pages. Reuse equal rows, including their focus and
    // playback state. Anchor the shared entry when removing an older page.
    function render(next, available, direction) {
      const old = turns,
        locked = !meeting.asr_done || busyState(meeting.state);
      const pivot = old[direction > 0 ? old.length - 1 : 0];
      const anchor = direction && pivot && turnNodes.get(pivot.index);
      const top = anchor && anchor.getBoundingClientRect().top;
      const moving = document.activeElement === (direction > 0 ? later : earlier);
      pages = next;
      turns = next.length === 2 ? next[0].rows.concat(next[1].rows) : next[0].rows;
      total = available;
      if (!turns.length) {
        clear();
        if (query) {
          count.hidden = false;
          text(count, '0 ' + plural(0, _t('совпадение'), _t('совпадения'), _t('совпадений')));
          host.append(count);
        }
        empty();
        return;
      }
      if (body.parentElement !== host) {
        host.textContent = '';
        host.append(count, body, note);
      }
      count.hidden = !query;
      if (query)
        text(count, total + ' ' + plural(total, _t('совпадение'), _t('совпадения'), _t('совпадений')));
      if (completed !== meeting.asr_done || !note.textContent) {
        completed = meeting.asr_done;
        refreshNote();
      }
      const reusable = new Map(old.map((t) => [t.index, t]));
      const present = new Set(turns.map((t) => t.index));
      for (const [index, node] of turnNodes) {
        if (present.has(index)) continue;
        node.remove();
        turnNodes.delete(index);
      }
      let cursor = body.firstElementChild;
      for (const t of turns) {
        let row = turnNodes.get(t.index);
        if (!row || previousLock !== locked || !same(reusable.get(t.index), t)) {
          const replacement = createRow(t, locked);
          if (row) {
            if (row === cursor) cursor = row.nextElementSibling;
            row.remove();
          }
          row = replacement;
          turnNodes.set(t.index, row);
          body.insertBefore(row, cursor);
        } else if (cursor === row) cursor = cursor.nextElementSibling;
        else body.insertBefore(row, cursor);
      }
      previousLock = locked;
      if (citation && !body.contains(citation)) citation = null;
      highlight(playback);
      earlier.hidden = !pages[0].offset;
      later.hidden = pages[0].offset + turns.length >= total;
      if (anchor && anchor.parentNode === body) {
        screen.scrollTop += anchor.getBoundingClientRect().top - top;
        const reveal = direction > 0 ? anchor.nextElementSibling : anchor.previousElementSibling;
        if (reveal && moving) focusRow(reveal, false);
      }
    }
    function highlight(position) {
      playback = position;
      if (citation && position !== null) {
        citation.classList.remove('is-playing');
        citation = null;
      }
      let next = null;
      if (position !== null) {
        let lo = 0,
          hi = turns.length - 1,
          best = -1;
        while (lo <= hi) {
          const mid = (lo + hi) >> 1;
          if (turns[mid].start <= position) {
            best = mid;
            lo = mid + 1;
          } else hi = mid - 1;
        }
        if (best >= 0 && position < turns[best].end) next = turnNodes.get(turns[best].index);
      }
      if (next === highlightedTurn) return;
      if (highlightedTurn) highlightedTurn.classList.remove('is-playing');
      if (next) next.classList.add('is-playing');
      highlightedTurn = next;
    }
    return { update, visible, reset, highlight, jump };
  }
  root.PocketTranscript = Object.freeze({ create });
})(window);
