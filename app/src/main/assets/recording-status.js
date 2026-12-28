(function (root) {
  'use strict';

  // The progress snapshots do not own the controls. Keep buttons and their
  // accessibility nodes mounted through changes of percentage or processing stage.
  function create({ $, text, durationText, busyState, player }) {
    const i18n = root.PocketI18n;
    const t = i18n.t;
    const stages = [
      ['vad_done', t('Речь')],
      ['speakers_done', t('Спикеры')],
      ['asr_done', t('Текст')]
    ];
    let created, samples, detail;
    function show(id, visible) {
      const node = $(id);
      if (node.hidden === !!visible) node.hidden = !visible;
    }
    function reset() {
      created = samples = detail = null;
      $('renameTitle').disabled = $('meetingMenu').disabled = true;
      $('renameTitle').setAttribute('aria-label', t('Изменить название'));
      text($('meetingTitle'), t('Открываем запись…'));
      for (const id of ['meetingDate', 'meetingDuration', 'meetingEngine', 'videoPlatform', 'jobDetail'])
        text($(id), '');
      for (const id of ['meetingMeta', 'player', 'videoSource', 'jobStatus', 'jobDetail']) show(id, false);
    }
    function render(m) {
      const title = m.title || '';
      if ($('renameTitle').disabled || $('meetingTitle').textContent !== title) {
        text($('meetingTitle'), title);
        $('renameTitle').setAttribute('aria-label', t('Изменить название: ') + title);
        $('renameTitle').disabled = $('meetingMenu').disabled = false;
      }
      if (m.created !== created) {
        created = m.created;
        const date = new Date(created);
        text(
          $('meetingDate'),
          date.toLocaleDateString(i18n.locale(), { day: 'numeric', month: 'long', year: 'numeric' }) +
            ' · ' +
            date.toLocaleTimeString(i18n.locale(), { hour: '2-digit', minute: '2-digit' })
        );
      }
      if (m.samples !== samples) {
        samples = m.samples;
        text($('meetingDuration'), durationText(samples));
        player.metadata((samples || 0) / 16);
      }
      show('player', samples > 0 && m.state !== 'recording' && m.state !== 'paused');
      show('meetingLanguage', m.asr_language);
      if (m.asr_language)
        text(
          $('meetingEngine'),
          m.asr_engine === 'gigaam-v4-rnnt-stream'
            ? m.speakers_done
              ? 'GigaAM v4 · FASTDIAR Medium'
              : 'GigaAM v4'
            : m.asr_engine === 'tinyasr'
              ? 'TinyASR · ' + m.asr_language.toUpperCase()
            : m.asr_engine === 'gigaam-v4-ctc'
              ? 'GigaAM v4 · RU + EN'
              : m.asr_language === 'en'
                ? 'EN · Moonshine'
                : 'RU · GigaAM v3'
        );
      show('meetingMeta', true);
      show('videoSource', m.video);
      if (m.video) {
        text($('videoPlatform'), m.video_stage === 'ready_saved'
          ? t('MP4 в папке «Загрузки/Pocket Llama»')
          : m.video_stage === 'ready_failed' ? t('MP4 не сохранён, звук загружен')
          : t('Видео по ссылке'));
      }
      updateJob(m);
    }
    function heading(m, warning, problem) {
      if (warning) return m.samples > 0 ? t('Запись завершена раньше') : t('Не удалось записать');
      if (problem) return t('Можно продолжить');
      if (m.state === 'summarizing') return t('Собираем главное');
      if (m.state === 'downloading') return t('Сохраняем звук из видео');
      return t('Превращаем речь в текст');
    }
    function updateJob(m) {
      const running = busyState(m.state) && m.state !== 'recording' && m.state !== 'paused';
      const warning =
        m.state === 'ready' && /^(Запись завершена:|Проверьте свободное место:)/.test(m.detail || '');
      const problem = m.state === 'interrupted' || m.state === 'error' || warning;
      const retry = problem && !warning;
      const active = document.activeElement;
      const moveFocus = (active === $('jobCancel') && !running) || (active === $('jobRetry') && !retry);
      show('jobStatus', running || problem);
      if (running || problem) {
        $('jobStatus').classList.toggle('error', problem);
        text($('jobHeading'), heading(m, warning, problem));
        show('jobCancel', running);
        show('jobPercentage', running);
        show('jobProgress', running);
        show('jobSteps', running && m.state !== 'summarizing' && m.state !== 'downloading');
        if (running) progress(m);
        if (detail !== m.detail) {
          detail = m.detail;
          // Keep the diagnostic code, but don't render raw site or extractor output in the UI.
          const message = m.video && detail
            ? detail.replace(/(\[VIDEO_(?:METADATA|AUDIO), yt-dlp -?\d+\]) · .*$/, '$1')
            : detail;
          text($('jobDetail'), message ? i18n.status(message) : '');
          show('jobDetail', detail);
        }
        show('jobRetry', retry);
        if (retry)
          text(
            $('jobRetryLabel'),
            m.asr_done
              ? t('Продолжить конспект')
              : m.video && !m.samples
                ? t('Повторить импорт')
                : t('Продолжить распознавание')
          );
      }
      if (moveFocus) {
        const tab = $('summaryPanel').hidden ? 'transcriptTab' : 'summaryTab';
        $(retry ? 'jobRetry' : running ? 'jobCancel' : tab).focus({ preventScroll: true });
      }
    }
    function progress(m) {
      const track = $('jobProgress');
      const summary = m.state === 'summarizing';
      const percent = Math.round(Math.max(0, Math.min(1, Number(m.progress) || 0)) * 100);
      text($('jobPercentage'), summary ? t('В работе') : percent + '%');
      $('jobFill').style.width = (summary ? 35 : Math.max(2, percent)) + '%';
      if (summary) {
        track.removeAttribute('aria-valuenow');
        track.setAttribute('aria-valuetext', t('Создаём конспект'));
      } else {
        track.removeAttribute('aria-valuetext');
        track.setAttribute('aria-valuenow', String(percent));
      }
      if (!$('jobSteps').hidden)
        stages.forEach(([property, label], index) => {
          const stage = $('jobSteps').children[index];
          stage.classList.toggle('done', !!m[property]);
          text(stage, (m[property] ? '✓ ' : '') + label);
        });
    }
    return { render, reset };
  }
  root.PocketRecordingStatus = Object.freeze({ create });
})(window);
