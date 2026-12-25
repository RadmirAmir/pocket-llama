// Exercise the production listener and DOM with a deterministic 10 Hz transcript.
// To compare builds, pass the repository root containing the other chat.html.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
async function fragments(page) {
  const outcome = await page.evaluate(() => {
    const cases = [];
    const updates = [];
    window.setTimeout = (f, delay) => {
      if (delay === 100) updates.push(f);
      return 0;
    };
    const tick = '\x60',
      fence = tick.repeat(3);
    const sample = [
      'Русский\n**Bold** [S1][W2] [S2]💡\n',
      fence + 'js\nconst x = "<test>";\n' + tick + '\n' + fence + ' text',
      'abc' + fence + 'long-language-over-25-characters\n.test\n' + fence,
      fence + '\n\n\n **Test** [S1] <img> \n' + fence.repeat(2) + 'x' + fence,
      '***X***\n**a\nb**<img src=x onerror="window.attacker=true">\n',
      tick.repeat(11) + 'abc\n' + tick.repeat(5) + 'end **foo**'
    ].join('\n');
    const rag = { sources: [{ citation: 'S1', title: 'Тест' }] };
    const web = { sources: [{ citation: 'W2', title: 'Test', url: 'https://example.com/' }] };
    function signature(node) {
      return JSON.stringify([
        node.textContent,
        Array.from(node.querySelectorAll('strong,code,.language,.citation,img'), (x) => [
          x.tagName,
          x.className,
          x.textContent
        ])
      ]);
    }
    for (const step of [1, 2, 7, 27, 53]) {
      PocketEvents({ type: 'boot', data: {} });
      const input = document.querySelector('#input');
      input.value = 'Go';
      input.dispatchEvent(new Event('input'));
      document.querySelector('#send').click();
      const id = window.id;
      PocketEvents({ type: 'ragSources', data: { id, result: rag } });
      PocketEvents({ type: 'webSources', data: { id, result: web } });
      let content = '';
      for (let i = 0; i < sample.length; i += step) {
        const chunk = sample.slice(i, i + step);
        content += chunk;
        PocketEvents({ type: 'chunk', data: { id, content: chunk } });
        while (updates.length) updates.shift()();
        const prose = document.querySelector('article:last-child .prose');
        if (prose.querySelector('img') || prose.querySelector('button:enabled'))
          throw Error('Untrusted or active markup');
        cases.push({ content, actual: signature(prose) });
      }
      PocketEvents({ type: 'complete', data: { id } });
      if (!document.querySelector('.citation:enabled')) throw Error('Final citation disabled');
    }
    // Replay snapshots as non-streaming history. Each prefix must have exactly the
    // same text, emphasis, language labels, code and source buttons as a fresh render.
    for (let i = 0; i < cases.length; i += 50) {
      const batch = cases.slice(i, i + 50);
      PocketEvents({
        type: 'boot',
        data: {
          messages: batch.map(({ content }) => ({ role: 'assistant', content, state: 'done', rag, web }))
        }
      });
      const results = document.querySelectorAll('.prose');
      for (let j = 0; j < batch.length; j++) {
        const wanted = signature(results[j]);
        if (wanted !== batch[j].actual) return { ...batch[j], wanted };
      }
    }
    return cases.length;
  });
  if (typeof outcome !== 'number') assert.fail(JSON.stringify(outcome));
  console.log('PASS: ' + outcome + ' streamed prefixes agree with static answers');
}
(async () => {
  const root = process.argv[2] || path.resolve(__dirname, '../..');
  const browser = await chromium.launch({
    headless: true,
    executablePath: process.env.CHAT_QA_BROWSER || undefined,
    args: ['--no-sandbox', '--disable-dev-shm-usage']
  });
  try {
    const page = await browser.newPage({ viewport: { width: 393, height: 852 }, deviceScaleFactor: 2 });
    const errors = [];
    page.on('pageerror', (err) => errors.push(err.message));
    await page.addInitScript(() => {
      window.Pocket = {
        ready() {
          window.PocketEvents({
            type: 'boot',
            data: {
              messages: Array.from({ length: 20 }, (_, i) =>
                i % 2
                  ? {
                      role: 'assistant',
                      id: 'old' + i,
                      content: '**Предыдущий** текст. Example.\n'.repeat(40),
                      state: 'done',
                      reasoning: 'Old.'
                    }
                  : { role: 'user', content: 'Example', view_text: 'Example' }
              )
            }
          });
          window.PocketEvents({ type: 'state', data: { ready: true, context: 2048 } });
        },
        send(id) {
          window.id = id;
        },
        save(s) {
          window.saved = s;
        }
      };
    });
    await page.goto(pathToFileURL(path.join(root, 'app/src/main/assets/chat.html')).href);
    const result = await page.evaluate(() => {
      const first = document.querySelector('article');
      first.nextElementSibling.querySelector('details').open = true;
      const drawQueue = [];
      const timer = window.setTimeout;
      window.setTimeout = (fn, delay, ...args) =>
        delay === 100 ? drawQueue.push(fn) : timer(fn, delay, ...args);
      const input = document.querySelector('#input');
      input.value = 'Русский и English';
      input.dispatchEvent(new Event('input'));
      document.querySelector('#send').click();
      const emit = (type, data) => window.PocketEvents({ type, data: { ...data, id: window.id } });
      emit('agentStatus', { phase: 'planning' });
      emit('agentStatus', { phase: 'answer' });
      const prose = document.querySelector('article:last-child .prose');
      // Count invalidated text by summing removals, plus replaced character data.
      const observer = new MutationObserver(() => {});
      observer.observe(prose, { childList: true, subtree: true, characterDataOldValue: true });
      let removed = 0,
        ticks = 0,
        s = '';
      const start = performance.now();
      for (let i = 0; i < 200; i++) {
        for (const part of ['Пункт ', String(i), ' **English** ', 'текст. Казань.', '\n']) {
          s += part;
          emit('chunk', { content: part });
        }
        while (drawQueue.length) {
          drawQueue.shift()();
          ticks++;
        }
        for (const record of observer.takeRecords()) {
          for (const n of record.removedNodes) removed += n.textContent.length;
          if (record.type === 'characterData' && !record.target.data.startsWith(record.oldValue))
            removed += record.oldValue.length;
        }
      }
      const ms = performance.now() - start;
      const streamed = prose.textContent;
      const strong = prose.querySelectorAll('strong').length;
      observer.disconnect();
      emit('complete', { reason: 'stop' });
      const finished = document.querySelector('article:last-child .prose').textContent;
      return {
        ms,
        chars: s.length,
        ticks,
        removed,
        strong,
        correct:
          streamed === s.replace(/\*\*/g, '') &&
          streamed === finished &&
          JSON.parse(window.saved).messages.at(-1).content === s,
        kept:
          first === document.querySelector('article') &&
          first.nextElementSibling.querySelector('details').open
      };
    });
    assert.deepEqual(errors, []);
    assert.equal(result.ticks, 200);
    assert.equal(result.strong, 200);
    assert(result.correct);
    if (!process.argv[2]) {
      await fragments(page);
      assert.deepEqual(errors, []);
      assert(result.kept);
      assert(result.removed < result.chars);
    }
    console.log(JSON.stringify(result));
  } finally {
    await browser.close();
  }
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
