(function () {
  'use strict';

  function create({ $, el, button, call, t, time, openSheet, closeSheet, toast, preview, stop, onChange, engine }) {
    let view = null,
      serial = 0;
    const phrase = t('Ранним утром в парке поют птицы, а над рекой медленно поднимается солнце.');
    const invoke = (command, args) => call('voiceProfile', Object.assign({ command }, args));

    function open(recording, fromRecording, manage, exists) {
      stop();
      const panel = el('div', 'voice-profile');
      view = {
        panel,
        recording,
        source: fromRecording && recording ? 'recording' : 'mic',
        exists,
        token: 0,
        stage: 'start',
        play: null
      };
      openSheet(t('Мой голос'), panel);
      if (manage) review(true);
      else setup();
    }

    function setStage(name) {
      view.stage = name;
      view.play = null;
      view.panel.textContent = '';
      $('sheet').scrollTop = 0;
    }

    function setup() {
      stop();
      view.token = 0;
      setStage('start');
      const v = view,
        box = v.panel;
      const clip = v.source === 'recording',
        m = v.recording;
      if (m) {
        const choices = el('div', 'speech-segment voice-sources');
        choices.setAttribute('role', 'group');
        choices.setAttribute('aria-label', t('Источник голоса'));
        for (const [id, name] of [
          ['mic', t('Микрофон')],
          ['recording', t('Из записи')]
        ]) {
          const choice = button(name, '', () => {
            v.source = id;
            setup();
          });
          choice.setAttribute('aria-pressed', String(id === v.source));
          choice.dataset.source = id;
          choices.append(choice);
        }
        box.append(choices);
      }
      const hint = el(
        'p',
        'voice-hint',
        clip
          ? t('Выберите фрагмент, где слышен только один человек.')
          : t('Найдите тихое место. После отсчёта прочитайте фразу за пять секунд.')
      );
      box.append(hint);
      if (clip) {
        const picker = el('div', 'voice-sample'),
          range = el('input', 'voice-range');
        const from = el('strong'),
          full = el('span', '', time(m.duration)),
          line = el('div', 'voice-time');
        range.type = 'range';
        range.min = '0';
        range.max = String(Math.max(0, m.duration - 5000));
        range.step = '100';
        const position = v.position === undefined ? m.position : v.position;
        range.value = String(Math.max(0, Math.min(Number(range.max), position)));
        range.setAttribute('aria-label', t('Начало образца'));
        const update = () => {
          stop();
          v.position = Number(range.value);
          const chosen = time(v.position) + ' – ' + time(Math.min(m.duration, v.position + 5000));
          from.textContent = chosen;
          range.setAttribute('aria-valuetext', chosen);
          left.disabled = v.position <= 0;
          right.disabled = v.position >= Number(range.max);
        };
        const controls = el('div', 'clip-controls');
        const step = (delta) => {
          range.value = String(Number(range.value) + delta);
          update();
        };
        const left = button('−1 ' + t('с'), 'clip-step', () => step(-1000));
        const right = button('+1 ' + t('с'), 'clip-step', () => step(1000));
        left.setAttribute('aria-label', t('На секунду раньше'));
        right.setAttribute('aria-label', t('На секунду позже'));
        v.play = button(
          t('Слушать'),
          'clip-preview',
          () => preview(0, { id: m.id, position: v.position }),
          'play'
        );
        v.play.id = 'clipPreview';
        v.play.setAttribute('aria-label', t('Прослушать фрагмент'));
        controls.append(left, v.play, right);
        range.oninput = update;
        range.disabled = Number(range.max) === 0;
        update();
        line.append(from, full);
        picker.append(el('span', 'voice-source-name', m.title), range, line, controls);
        box.append(picker);
      } else {
        box.append(el('p', 'voice-sample', phrase));
      }
      const note = el(
        'p',
        'voice-note',
        t('Профиль создаётся на телефоне. Можно послушать результат до сохранения.')
      );
      const label = el('label', 'voice-consent'),
        consent = el('input');
      consent.id = 'voiceConsent';
      consent.type = 'checkbox';
      label.append(
        consent,
        el('span', '', t('Это мой голос или у меня есть разрешение на его использование.'))
      );
      const action = button(
        clip ? t('Создать из фрагмента') : t('Записать 5 секунд'),
        'primary full',
        () => start(v),
        clip ? 'audio' : 'mic'
      );
      action.id = 'voiceCreate';
      action.disabled = true;
      consent.onchange = () => {
        // An Android permission result can arrive after consent is withdrawn.
        if (!consent.checked && v.stage === 'permission') {
          v.token = 0;
          v.stage = 'start';
        }
        action.disabled = !consent.checked || v.stage !== 'start';
      };
      box.append(note, label, action);
    }

    function error(text) {
      if (!view) return;
      setup();
      const failure = el('p', 'voice-error', text);
      failure.setAttribute('role', 'alert');
      view.panel.prepend(failure);
    }

    async function start(v) {
      const consent = $('voiceConsent');
      if (view !== v || v.stage !== 'start' || !consent || !consent.checked) return;
      stop();
      const mic = v.source === 'mic';
      v.token = ++serial;
      const token = v.token;
      try {
        if (mic) {
          v.stage = 'permission';
          $('voiceCreate').disabled = true;
          const response = await invoke('permission');
          if (
            view !== v ||
            v.token !== token ||
            v.stage !== 'permission' ||
            v.source !== 'mic' ||
            !consent.isConnected ||
            !consent.checked
          )
            return;
          if (!response.granted) {
            error(t('Разрешите доступ к микрофону'));
            return;
          }
        }
        setStage('capture');
        v.status = el('strong', 'voice-status', mic ? t('Приготовьтесь…') : t('Создаём голос…'));
        v.status.setAttribute('role', 'status');
        v.meter = el('progress', 'voice-meter');
        v.meter.setAttribute('aria-label', t('Запись образца'));
        v.meter.max = 100;
        v.meter.value = 0;
        v.wave = el('div', 'voice-bars');
        v.wave.setAttribute('aria-hidden', 'true');
        for (let i = 0; i < 11; i++) v.wave.append(el('i'));
        v.prompt = el('p', 'voice-sample', phrase);
        v.prompt.hidden = !mic;
        v.panel.append(
          v.wave,
          v.status,
          v.meter,
          v.prompt,
          button(t('Отмена'), 'secondary full', closeSheet)
        );
        await invoke(
          'create',
          mic
            ? { token, consent: true, engine: engine() }
            : { token, consent: true, engine: engine(), recording: v.recording.id, position: v.position }
        );
      } catch (e) {
        if (view === v && v.token === token) error(e.message);
      }
    }

    function event(d) {
      if (!view || view.stage !== 'capture' || view.token !== d.id) return;
      const v = view;
      if (d.state === 'ready') {
        v.needsPreview = d.needsPreview === true;
        review(false);
        return;
      }
      if (d.state === 'failed') {
        error(d.error);
        return;
      }
      if (d.state === 'countdown') {
        v.status.textContent = t('Начало через ') + d.progress;
      } else if (d.state === 'listening') {
        const remain = Math.max(0, 5 - Math.floor(d.progress / 20));
        v.status.textContent = t('Говорите · ') + remain + t(' сек');
        v.meter.value = d.progress;
        v.wave.style.setProperty('--level', String(0.15 + Math.min(100, d.level) / 120));
      } else if (d.state === 'encoding') {
        v.prompt.hidden = true;
        v.status.textContent = t('Создаём голос…');
        v.meter.removeAttribute('value');
        v.wave.classList.add('encoding');
      }
    }

    function review(saved) {
      setStage(saved ? 'manage' : 'review');
      const v = view;
      v.play = button(t('Послушать голос'), 'voice-audition', () => preview(saved ? 0 : v.token), 'play');
      v.play.id = 'voiceListen';
      v.panel.append(
        el(
          'p',
          'voice-hint',
          saved
            ? t('Профиль хранится на этом телефоне в зашифрованном виде.')
            : t('Послушайте, как звучит новая фраза. Если голос не похож, запишите образец ещё раз.')
        ),
        v.play
      );
      if (saved) {
        const remove = button(t('Удалить голос'), 'text-button full', confirmRemoval, 'trash');
        remove.id = 'voiceRemove';
        v.panel.append(button(t('Создать заново'), 'secondary full', setup, 'reload'), remove);
      } else {
        const save = button(
          v.exists ? t('Заменить мой голос') : t('Сохранить голос'),
          'primary full',
          () => persist(true),
          'check'
        );
        save.id = 'voiceSave';
        if (v.needsPreview) {
          v.save = save;
          save.disabled = true;
        }
        v.panel.append(
          save,
          button(
            t('Попробовать ещё раз'),
            'text-button full',
            () => {
              stop();
              invoke('cancel').catch(() => {});
              setup();
            },
            'reload'
          )
        );
      }
    }

    function playback(state) {
      if (!view || !view.play) return;
      const running = state === 'loading' || state === 'playing' || state === 'paused';
      const b = view.play;
      b.classList.toggle('active', running);
      const clip = b.id === 'clipPreview';
      if (!clip && view.stage === 'review' && view.needsPreview && view.save) {
        if (state === 'loading') view.save.disabled = true;
        if (state === 'ended') view.save.disabled = false;
      }
      const label = clip
        ? running
          ? t('Стоп')
          : t('Слушать')
        : state === 'loading'
          ? t('Готовим голос…')
          : running
            ? t('Остановить озвучку')
            : t('Послушать голос');
      if (clip) b.setAttribute('aria-label', running ? t('Остановить') : t('Прослушать фрагмент'));
      b.querySelector('span').textContent = label;
      b.querySelector('path').setAttribute('d', running ? 'M6 6h12v12H6z' : 'm9 5 11 7-11 7V5Z');
    }

    function confirmRemoval() {
      stop();
      setStage('delete');
      const remove = button(t('Удалить голос'), 'danger full', () => persist(false));
      remove.id = 'confirmVoiceRemove';
      view.panel.append(
        el('p', 'voice-hint', t('Голосовой профиль будет удалён. Исходные записи и конспекты останутся.')),
        remove,
        button(t('Отмена'), 'text-button full', () => review(true))
      );
    }

    async function persist(save) {
      if (!view || view.saving) return;
      stop();
      const v = view;
      v.saving = true;
      v.panel.querySelectorAll('button').forEach((b) => (b.disabled = true));
      try {
        await invoke(save ? 'save' : 'delete', { token: v.token });
        onChange(save);
        if (view === v) {
          v.token = 0;
          closeSheet();
          toast(save ? t('Голос сохранён') : t('Голос удалён'));
        }
      } catch (e) {
        if (view !== v) return;
        v.saving = false;
        v.panel.querySelectorAll('button').forEach((b) => (b.disabled = false));
        toast(e.message, true);
      }
    }

    function close() {
      if (!view) return;
      const token = view.token;
      view = null;
      stop();
      if (token) invoke('cancel').catch(() => {});
    }
    function background(locked = false) {
      if (view && (locked || view.stage !== 'permission')) closeSheet();
    }
    return { open, event, close, background, playback };
  }
  window.PocketVoice = Object.freeze({ create });
})();
