'use strict';
const assert = require('node:assert/strict');
const { run } = require('./ui-test.cjs');

function studio({ language, translations }) {
  const duration = 5 * 3600000 + 125000;
  const items = ['one', 'two'].map((id, i) => ({
    id,
    title: i ? 'Second' : 'Встреча',
    created: 1000,
    samples: duration * 16,
    state: 'done',
    asr_done: 1,
    turnCount: 53216,
    has_summary: true,
    summaryTag: 'one',
    summary: '## Meeting\n- A decision [#1]',
    names: []
  }));
  const emit = (type, data = {}) => window.StudioEvents({ type, data });
  const state = (window.probe = {
    calls: [],
    duration,
    emit,
    pulse: (data) => emit('pulse', { playerId: 'one', playing: true, position: 4523000, duration, ...data })
  });
  window.Studio = {
    language: () => language,
    appearance: () => (language === 'ru' ? 'light' : 'dark'),
    translations: () => translations,
    ready() {
      emit('boot');
    },
    call(request, action, source) {
      const args = JSON.parse(source),
        item = items.find((i) => i.id === args.id);
      state.calls.push({ action, ...args });
      let value = { ok: true };
      if (action === 'snapshot') value = args.library ? { library: { items } } : { meeting: item };
      if (action === 'detail') value = item;
      if (action === 'record') value = { id: 'one' };
      if (action === 'stopRecord' && state.rejectStop) {
        queueMicrotask(() => emit('reply', { request, error: 'test' }));
        return;
      }
      if (action === 'turns')
        value = {
          id: args.id,
          offset: 0,
          query: '',
          total: 1,
          turns: [{ index: 1, start: 1000, end: 3500, speaker: 1, name: 'A', text: 'Turn' }]
        };
      const reply = () => emit('reply', { request, value });
      if (action === 'snapshot' && state.holdSnapshot) {
        state.resolveSnapshot = reply;
        state.holdSnapshot = false;
      } else if (action === 'play') state.resolvePlay = reply;
      else queueMicrotask(reply);
    }
  };
}

run(async (open) => {
  // A confirmed stop during the first second must not be suppressed by
  // the launch grace period. Keep the clock still to reproduce this race.
  const recorder = await open('studio', studio, { language: 'ru', clock: true });
  const finish = await recorder.evaluate(async () => {
    const byId = (id) => document.getElementById(id);
    const flush = () => new Promise((resolve) => queueMicrotask(resolve));
    byId('newRecording').click();
    await flush();
    await flush();
    probe.holdSnapshot = true;
    probe.emit('resume');
    await flush();
    probe.emit('pulse', { recording: true, id: 'one', samples: 10000 });
    probe.resolveSnapshot();
    await flush();
    await flush();
    const retained = !byId('recordingScreen').hidden;
    probe.rejectStop = true;
    byId('finishRecording').click();
    await flush();
    await flush();
    const retryable = !byId('pauseRecording').disabled && !byId('finishRecording').disabled;
    probe.rejectStop = false;
    byId('finishRecording').click();
    await flush();
    probe.emit('pulse', { recording: false });
    await flush();
    return {
      retained,
      retryable,
      closed: byId('recordingScreen').hidden,
      detail: !byId('detailScreen').hidden,
      stop: probe.calls.filter((c) => c.action === 'stopRecord').length
    };
  });
  assert.deepEqual(finish, { retained: true, retryable: true, closed: true, detail: true, stop: 2 });
  await recorder.close();
  for (const language of ['ru', 'en']) {
    const page = await open('studio', studio, { language });
    const pick = (s) => page.locator(s);
    const pulse = (data) => page.evaluate((d) => probe.pulse(d), data);
    const seek = pick('#seek');
    const time = () => pick('#position').textContent();
    await pick('.meeting-row').first().click();
    await pick('#player').waitFor();
    await pulse({ position: 3200 });
    assert.equal(await time(), '0:03');
    await seek.dispatchEvent('pointerdown');
    await seek.dispatchEvent('pointerup');
    await pulse({});
    assert.equal(await time(), '1:15:23', 'releasing the thumb without a change must restore time updates');
    assert.match(await seek.getAttribute('aria-valuetext'), /1:15:23.*5:02:05/);
    await seek.dispatchEvent('pointerdown');
    await seek.evaluate((e) => {
      e.value = 20000;
      e.dispatchEvent(new Event('input'));
    });
    await pulse({ position: 6000 });
    assert.equal(await time(), '0:20', 'do not move the thumb while dragging');
    await seek.dispatchEvent('pointercancel');
    assert.equal(await time(), '0:06', 'cancel restores the true position');
    await pulse({ position: 43000, playing: false });
    await pick('#forward').click();
    assert.deepEqual(await page.evaluate(() => probe.calls.at(-1)), {
      action: 'seek',
      id: 'one',
      position: 58000
    });
    await pick('#rewind').click();
    assert.deepEqual(await page.evaluate(() => probe.calls.at(-1)), {
      action: 'seek',
      id: 'one',
      position: 43000
    });
    await seek.press('ArrowRight');
    assert.deepEqual(await page.evaluate(() => probe.calls.at(-1)), {
      action: 'seek',
      id: 'one',
      position: 48000
    });
    await pick('#play').click();
    await pulse({ position: 48000 });
    await page.evaluate(() => probe.resolvePlay());
    assert.equal(
      await pick('#play').getAttribute('aria-label'),
      language === 'ru' ? 'Пауза' : 'Pause',
      'late ack cannot invert playback'
    );
    await page.evaluate(() => probe.emit('playbackEnd', { id: 'two' }));
    assert.equal(await time(), '0:48', 'stale completion from a different file');
    await page.evaluate(() => probe.emit('toast', { message: 'saved' }));
    await pick('#detailBack').click();
    assert.equal(await pick('#toast').isVisible(), false, 'the previous screen cannot cover the next one');
    assert.equal(
      await page.evaluate(() => probe.calls.some((c) => c.action === 'leavePlayback' && c.id === 'one')),
      true
    );
    await pick('.meeting-row').last().click();
    await pick('#meetingTitle').getByText('Second').waitFor();
    await pulse({ position: 1000, playerId: 'two', playing: false });
    await pick('#play').click();
    await pulse({ playerId: 'two', position: 1000, preparing: true, playing: false });
    assert.equal(await pick('#play').getAttribute('aria-busy'), 'true');
    await page.evaluate(() => window.StudioBack());
    await page.evaluate(() => probe.resolvePlay());
    assert.equal(
      await page.evaluate(() => probe.calls.some((c) => c.action === 'leavePlayback' && c.id === 'two')),
      true
    );
    await pick('.meeting-row').first().click();
    await pulse({});
    await page.evaluate(() => probe.emit('lock'));
    assert.equal(await time(), '0:00', 'do not retain the cursor after the vault closes');
    await page.evaluate(() => probe.emit('resume'));
    await pulse({});
    for (const width of [320, 360, 393, 412, 600]) {
      await page.setViewportSize({ width, height: 720 });
      for (const size of [100, 130, 160]) {
        await page.evaluate((n) => {
          document.documentElement.style.fontSize = n + '%';
          return document.fonts.ready;
        }, size);
        const layout = await page.evaluate(() => {
          const box = (s) => document.querySelector(s).getBoundingClientRect();
          const player = box('#player'),
            duration = box('#duration'),
            position = box('#position');
          const overflow = ['#player', '.player-times', '.detail-tabs', '#detailScreen'].filter((s) => {
            const e = document.querySelector(s);
            return e.scrollWidth > e.clientWidth + 1;
          });
          return {
            overflow,
            inside: duration.right <= player.right - 4 && position.right + 4 <= duration.left,
            touch: ['#rewind', '#play', '#forward', '#seek', '#playSpeed', '#summaryTab'].every(
              (s) => box(s).width >= 48 && box(s).height >= 48
            )
          };
        });
        assert.deepEqual(
          layout,
          { overflow: [], inside: true, touch: true },
          language + ' player ' + width + 'px at ' + size + '% ' + JSON.stringify(layout)
        );
      }
    }
    await page.close();
  }
  console.log('PASS playback gestures, stale replies, privacy and 30 RU/EN long-recording layouts');
}).catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
