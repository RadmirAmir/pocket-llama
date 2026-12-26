(function () {
  'use strict';

  // Only one request can own the foreground audio session. A delayed callback
  // from an earlier screen must never change the next reader's controls.
  function create({
    $,
    el,
    button,
    setIcon,
    call,
    fail,
    navigate,
    t,
    openSheet,
    closeSheet,
    toast,
    time,
    source
  }) {
    const input = $('speechInput'),
      counter = $('speechCounter'),
      clear = $('speechClear');
    const speeds = [0.8, 1, 1.25, 1.5];
    const voices = { f: t('Женский'), m: t('Мужской'), mine: t('Мой') };
    const languages = { auto: t('Авто'), ru: t('Русский'), en: t('Английский') };
    const engines = { auto: 'ZONOS3 · ' + t('Авто'), pokka: 'Pokka' };
    let settings = { voice: 'f', language: 'auto', speed: 1, engine: 'auto' },
      hasVoice = false;
    try {
      const stored = JSON.parse(window.Studio.speechPreferences());
      hasVoice = stored.hasVoice === true;
      if (stored.engine === 'pokka') settings.engine = 'pokka';
      if (['f', 'm'].includes(stored.voice) || (hasVoice && stored.voice === 'mine'))
        settings.voice = stored.voice;
      if (['auto', 'ru', 'en'].includes(stored.language)) settings.language = stored.language;
      if (speeds.includes(stored.speed)) settings.speed = stored.speed;
    } catch (ignored) {}
    let active = null,
      nextTicket = 0,
      summaryId = '',
      summaryTag = '',
      expanded = false;
    const reader = build($('readerSpeech'), false),
      summary = build($('summarySpeech'), true);
    const profile = window.PocketVoice.create({
      $,
      el,
      button,
      call,
      t,
      time,
      openSheet,
      closeSheet,
      toast,
      preview,
      engine: () => settings.engine,
      stop,
      onChange(saved) {
        hasVoice = saved;
        settings.voice = saved ? 'mine' : 'f';
        draw();
      }
    });

    function group(title, options, name) {
      const row = el('div', 'speech-choice'),
        label = el('span', 'speech-label', title),
        choices = el('div', 'speech-segment');
      choices.setAttribute('role', 'group');
      choices.setAttribute('aria-label', title);
      for (const key of Object.keys(options)) {
        const caption = key === 'ru' ? 'RU' : key === 'en' ? 'EN' : options[key];
        const b = button(caption, '', function () {
          if (active) return;
          if (key === 'mine' && !hasVoice) {
            profile.open(source(), false, false, false);
            return;
          }
          settings[name] = key;
          draw();
        });
        b.dataset.value = key;
        b.dataset.setting = name;
        b.setAttribute('aria-label', options[key]);
        choices.append(b);
      }
      row.append(label, choices);
      return row;
    }

    function build(host, compact) {
      host.className = compact ? 'speech-card speech-summary' : 'speech-card speech-reader';
      const bar = el('div', 'speech-bar'),
        options = el('div', 'speech-options');
      const play = button('', 'speech-toggle', () => toggle(compact));
      const disc = el('span', 'speech-disc'),
        copy = el('span', 'speech-copy');
      const title = el('strong'),
        note = el('span', 'speech-status');
      const speed = button('', 'speech-rate', cycleSpeed);
      const stopButton = button('', 'speech-stop', stop, 'stop');
      stopButton.setAttribute('aria-label', t('Остановить озвучку'));
      const adjust = button(
        '',
        'speech-adjust',
        function () {
          expanded = !expanded;
          draw();
          if (expanded) options.scrollIntoView({ block: 'nearest' });
        },
        'settings'
      );
      adjust.setAttribute('aria-label', t('Настройки озвучки'));
      options.id = host.id + 'Options';
      adjust.setAttribute('aria-controls', options.id);
      const engine = group(t('Модель'), engines, 'engine');
      options.append(group(t('Голос'), voices, 'voice'), group(t('Язык'), languages, 'language'), engine);
      const manage = button(
        t('Управление голосом'),
        'voice-manage',
        () => profile.open(source(), false, true, hasVoice),
        'settings'
      );
      options.append(manage);
      copy.append(title, note);
      play.append(disc, copy);
      bar.append(play, speed, stopButton);
      if (compact) {
        bar.append(adjust);
        host.append(bar, options);
      } else host.append(options, bar);
      return { host, compact, play, disc, title, note, speed, stopButton, adjust, options, manage, engine };
    }

    function render(ui) {
      const job = active && !active.preview && active.compact === ui.compact ? active : null;
      const state = job ? job.state : 'idle';
      const paused = state === 'paused',
        loading = state === 'loading',
        playing = state === 'playing';
      const speed = String(settings.speed) + '×';
      const caption = loading
        ? t('Готовим голос…')
        : playing
          ? t('Пауза')
          : paused
            ? t('Продолжить')
            : ui.compact
              ? t('Слушать итоги')
              : t('Слушать');
      ui.host.dataset.state = state;
      ui.play.disabled = !job && (ui.compact ? !summaryId : !input.value.trim());
      ui.play.setAttribute('aria-label', loading ? t('Отменить озвучку') : caption);
      setIcon(ui.disc, loading ? 'stop' : playing ? 'pause' : 'play');
      ui.title.textContent = caption;
      ui.note.textContent = job
        ? job.part
          ? t('Фрагмент ') + job.part + t(' из ') + job.total
          : ''
        : voices[settings.voice] + ' · ' + languages[settings.language];
      ui.note.hidden = job ? !job.part : !ui.compact;
      if (document.body.classList.contains('google-play') && job) {
        ui.note.textContent = t('Синтез речи') + (ui.note.textContent ? ' · ' + ui.note.textContent : '');
        ui.note.hidden = false;
      }
      ui.speed.textContent = speed;
      ui.speed.setAttribute('aria-label', t('Скорость воспроизведения: ') + speed);
      ui.speed.disabled = loading;
      ui.stopButton.hidden = !job || loading;
      ui.adjust.hidden = !!job;
      ui.adjust.setAttribute('aria-expanded', String(expanded));
      ui.options.hidden = ui.compact && (!expanded || !!job);
      ui.manage.hidden = !hasVoice || settings.voice !== 'mine' || !!job;
      ui.engine.hidden = settings.voice === 'mine';
      ui.options.querySelectorAll('button').forEach(function (b) {
        b.disabled = !!job;
        if (b === ui.manage) return;
        if (b.dataset.value === 'mine') {
          b.querySelector('span').textContent = hasVoice ? t('Мой') : '+ ' + t('Мой');
          b.setAttribute('aria-label', hasVoice ? t('Мой голос') : t('Создать мой голос'));
        }
        b.setAttribute('aria-pressed', String(settings[b.dataset.setting] === b.dataset.value));
      });
    }

    function draw() {
      input.readOnly = !!active && !active.compact;
      clear.hidden = input.readOnly || !input.value;
      $('speechScreen').classList.toggle(
        'speaking',
        !!active && !active.compact && active.state === 'playing'
      );
      render(reader);
      render(summary);
    }

    function updateInput() {
      counter.textContent = input.value.length.toLocaleString(window.PocketI18n.locale()) + ' / 12 000';
      clear.hidden = !input.value || input.readOnly;
      reader.play.disabled = !input.value.trim() && !active;
    }

    function reset() {
      if (active && active.preview) profile.playback('idle');
      active = null;
      draw();
    }
    function stop() {
      if (!active) return;
      const ticket = active.ticket;
      reset();
      call('speech', { command: 'stop', ticket }).catch(fail);
    }

    function cycleSpeed() {
      settings.speed = speeds[(speeds.indexOf(settings.speed) + 1) % speeds.length];
      draw();
      if (active)
        call('speech', { ticket: active.ticket, command: 'speed', speed: settings.speed }).catch(fail);
    }

    async function preview(audition, clip) {
      if (active) {
        stop();
        return;
      }
      const job = { ticket: ++nextTicket, preview: true, state: 'loading' };
      active = job;
      profile.playback('loading');
      const language = settings.language === 'auto' ? window.PocketI18n.language() : settings.language;
      const text =
        language === 'en'
          ? 'It is a lovely day to take a walk by the river.'
          : 'Сегодня прекрасный день, чтобы прогуляться вдоль реки.';
      try {
        if (clip)
          await call('speech', { command: 'clip', ticket: job.ticket, id: clip.id, position: clip.position });
        else
          await call('speech', {
            command: 'start',
            ticket: job.ticket,
            summary: false,
            voice: 'mine',
            language,
            speed: 1,
            text,
            audition
          });
      } catch (error) {
        if (active === job) {
          reset();
          fail(error);
        }
      }
    }

    async function toggle(compact) {
      if (active && active.compact !== compact) stop();
      if (active && active.state === 'loading') {
        stop();
        return;
      }
      if (active) {
        const job = active;
        try {
          await call('speech', { command: job.state === 'paused' ? 'resume' : 'pause', ticket: job.ticket });
        } catch (error) {
          if (active === job) fail(error);
        }
        return;
      }
      if (compact ? !summaryId : !input.value.trim()) return;
      input.blur();
      const job = { ticket: ++nextTicket, state: 'loading', compact, part: 0, total: 0 };
      active = job;
      expanded = false;
      draw();
      const request = { command: 'start', ticket: job.ticket, summary: compact, ...settings };
      // Native code fetches a saved summary by id. Only the standalone editor
      // submits free text. Neither text nor PCM is written to Web Storage.
      if (compact) request.id = summaryId;
      else request.text = input.value;
      try {
        await call('speech', request);
      } catch (error) {
        if (active === job) {
          reset();
          fail(error);
        }
      }
    }

    function event(data) {
      if (!active || data.ticket !== active.ticket) return;
      if (['loading', 'playing', 'paused'].includes(data.state)) {
        active.state = data.state;
        active.part = data.part || 0;
        active.total = data.total || 0;
        if (active.preview) {
          profile.playback(data.state);
          return;
        }
        draw();
      } else {
        if (active.preview && data.state === 'ended') profile.playback('ended');
        reset();
        if (data.state === 'failed')
          fail(new Error(data.error || t('Не удалось озвучить текст. Попробуйте ещё раз.')));
      }
    }

    function showSummary(meeting) {
      const id = meeting ? meeting.id : '',
        tag = meeting ? meeting.summaryTag || meeting.summary : '';
      if (id !== summaryId || tag !== summaryTag) {
        if (active && active.compact) stop();
        expanded = false;
        summaryId = id;
        summaryTag = tag;
      }
      summary.host.hidden = !id;
      render(summary);
    }

    $('openSpeech').onclick = function () {
      navigate('speech');
      $('speechScreen').scrollTop = 0;
    };
    $('speechBack').onclick = function () {
      navigate('library');
    };
    input.addEventListener('input', updateInput);
    clear.onclick = function () {
      input.value = '';
      updateInput();
      input.focus();
    };
    updateInput();
    draw();
    return {
      showSummary,
      event,
      stop,
      reset,
      profile,
      fromRecording: () => profile.open(source(), true, false, hasVoice)
    };
  }
  window.PocketSpeech = Object.freeze({ create });
})();
