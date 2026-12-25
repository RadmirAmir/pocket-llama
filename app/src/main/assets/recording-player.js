// The native player owns playback and focus. An RPC acknowledgement only
// confirms delivery. It can arrive before or after the corresponding status.
(function () {
  'use strict';
  function create({ $, call, fail, setIcon, text, time, t, highlight }) {
    const seek = $('seek'),
      play = $('play'),
      rate = $('playSpeed');
    let id = '',
      position = 0,
      duration = 0,
      speed = 1,
      dragging = false,
      active = false,
      preparing = false,
      touched = false;
    let lastPosition = -1,
      lastDuration = -1;

    function attribute(node, key, value) {
      if (node.getAttribute(key) !== value) node.setAttribute(key, value);
    }
    function timeline(ms) {
      const current = Math.max(0, Math.min(Math.round(ms), duration));
      if (lastPosition === current && lastDuration === duration) return;
      if (lastDuration !== duration) {
        seek.max = Math.max(1, duration);
        text($('duration'), time(duration));
      }
      if (Number(seek.value) !== current) seek.value = current;
      seek.style.setProperty('--played', (100 * current) / Math.max(1, duration) + '%');
      const label = time(current);
      attribute(seek, 'aria-valuetext', label + ' / ' + time(duration));
      text($('position'), label);
      lastPosition = current;
      lastDuration = duration;
    }
    function buttons() {
      setIcon(play, preparing ? 'stop' : active ? 'pause' : 'play');
      attribute(play, 'aria-label', preparing ? t('Отмена') : active ? t('Пауза') : t('Воспроизвести'));
      attribute(play, 'aria-busy', String(preparing));
      const value = String(speed).replace('.', window.PocketI18n.locale().startsWith('ru') ? ',' : '.') + '×';
      text(rate, value);
      attribute(rate, 'aria-label', t('Скорость воспроизведения: ') + value);
    }
    function draw() {
      if (!dragging) timeline(position);
      buttons();
      highlight(active ? position : null);
    }
    function clear() {
      position = 0;
      active = preparing = dragging = touched = false;
      draw();
    }
    function leave() {
      const previous = id;
      id = '';
      if (previous && touched) call('leavePlayback', { id: previous }).catch(fail);
      duration = 0;
      clear();
    }
    function select(next) {
      leave();
      id = next;
    }
    function metadata(ms) {
      duration = Math.max(0, Math.floor(ms) || 0);
      if (!dragging) timeline(position);
    }
    function status(data) {
      if (!id) return;
      if (data.playerId !== id) {
        if (!data.playerId && (active || preparing)) pause();
        return;
      }
      touched = true;
      position = data.position || 0;
      duration = data.duration || duration;
      active = !!data.playing;
      preparing = !!data.preparing;
      speed = data.playbackRate || speed;
      draw();
    }
    function pause() {
      active = preparing = dragging = false;
      draw();
    }
    function ended(data) {
      if (!id || id !== data.id) return;
      position = duration;
      pause();
    }
    function send(action, options) {
      if (!id || !duration) return;
      const current = id;
      touched = true;
      call(action, { id, ...options }).catch((error) => {
        if (id === current) fail(error);
      });
    }
    function playAt(ms) {
      send('play', { position: ms });
    }
    function move(ms) {
      dragging = false;
      position = Math.max(0, Math.min(duration, ms));
      timeline(position);
      send('seek', { position });
    }
    play.onclick = () => send('play');
    $('rewind').onclick = () => move(position - 15000);
    $('forward').onclick = () => move(position + 15000);
    rate.onclick = async () => {
      const values = [1, 1.25, 1.5, 2],
        next = values[(values.indexOf(speed) + 1) % values.length];
      try {
        await call('speed', { value: next });
        speed = next;
        buttons();
      } catch (error) {
        fail(error);
      }
    };
    seek.onpointerdown = () => {
      dragging = true;
    };
    // A tap on the thumb need not fire change. Never overwrite the pending
    // value on pointerup, as change can follow in the same event loop turn.
    seek.onpointerup = () => {
      dragging = false;
    };
    seek.oninput = () => timeline(Number(seek.value));
    seek.onchange = () => move(Number(seek.value));
    seek.onpointercancel = seek.onblur = () => {
      dragging = false;
      timeline(position);
    };
    seek.onkeydown = (event) => {
      const delta = {
        ArrowLeft: -5000,
        ArrowDown: -5000,
        ArrowRight: 5000,
        ArrowUp: 5000,
        PageDown: -15000,
        PageUp: 15000
      };
      if (!Object.prototype.hasOwnProperty.call(delta, event.key)) return;
      event.preventDefault();
      move(position + delta[event.key]);
    };
    return { select, leave, clear, pause, status, ended, playAt, metadata, position: () => position };
  }
  window.PocketPlayer = Object.freeze({ create });
})();
