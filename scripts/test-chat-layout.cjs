'use strict';
const assert = require('node:assert/strict');
const path = require('node:path');
const { checkAccessibility } = require('./ui-accessibility.cjs');
const { run } = require('./ui-test.cjs');

function chat({ language, translations }) {
  window.Pocket = {
    language: () => language,
    translations: () => translations,
    appearance: () => (language === 'en' ? 'dark' : 'light'),
    save: () => {},
    ready() {
      queueMicrotask(() => {
        PocketEvents({
          type: 'boot',
          data: {
            messages: [
              { role: 'user', content: 'Meeting agenda', view_text: 'Meeting agenda' },
              { role: 'assistant', content: 'Short summary' }
            ]
          }
        });
        PocketEvents({
          type: 'state',
          data: { ready: true, vision: true, model: 'Qwen.gguf', context: 8192, backend: 'cpu' }
        });
      });
    }
  };
}
run(async (open) => {
  let count = 0;
  const failures = [];
  for (const language of ['ru', 'en']) {
    const page = await open('chat', chat, { language });
    await page.waitForFunction(() => !document.getElementById('input').disabled);
    await page.evaluate(() => document.fonts.ready);
    await checkAccessibility(page, language + ' chat');
    for (const attachments of [false, true]) {
      if (attachments)
        await page.evaluate(() => {
          for (let i = 0; i < 4; i++)
            PocketEvents({
              type: 'attachment',
              data: {
                id: 'attachment' + i,
                kind: 'text',
                name: 'Очень длинное название отчёта за 2026 год - ' + i + '.txt',
                bytes: 45242,
                text: 'fixture'
              }
            });
          PocketEvents({ type: 'webState', data: { enabled: true } });
          PocketEvents({ type: 'ragState', data: { modelReady: true, sources: 3, passages: 5 } });
          document.getElementById('ragEnabled').click();
        });
      for (const [width, height] of [
        [320, 640],
        [393, 852],
        [320, 360],
        [393, 382],
        [640, 250]
      ]) {
        await page.setViewportSize({ width, height });
        for (const scale of [100, 130, 160]) {
          await page.evaluate((s) => (document.documentElement.style.fontSize = s + '%'), scale);
          await page.locator('#input').fill(attachments ? 'Meeting notes\n'.repeat(7) : 'Review');
          const issues = await page.evaluate((attachments) => {
            const problems = [];
            const rect = (id) => document.getElementById(id).getBoundingClientRect();
            const visible = (id) => {
              const box = rect(id);
              return (
                box.width > 0 &&
                box.height > 0 &&
                box.left >= -1 &&
                box.top >= -1 &&
                box.bottom <= innerHeight + 1 &&
                box.right <= innerWidth + 1
              );
            };
            for (const id of ['back', 'input', 'send', 'file', 'image', 'tools'])
              if (!visible(id)) problems.push(id + ' outside window ' + Math.round(rect(id).bottom));
            for (const id of ['send', 'file', 'image', 'tools']) {
              const target = rect(id);
              if (target.width < 48 || target.height < 48) problems.push('small ' + id);
            }
            if (attachments && (!visible('webBadge') || !visible('ragBadge')))
              problems.push('indicator hidden');
            if (!attachments && rect('feed').height < 45) problems.push('no transcript');
            if (document.documentElement.scrollWidth > innerWidth) problems.push('page overflow');
            return problems;
          }, attachments);
          count++;
          if (issues.length) failures.push({ language, width, height, scale, attachments, issues });
          if (process.env.CHAT_LAYOUT_DIR && scale !== 130)
            await page.screenshot({
              path: path.join(
                process.env.CHAT_LAYOUT_DIR,
                [language, width, height, scale, +attachments].join('-') + '.png'
              )
            });
        }
      }
    }
    await page.setViewportSize({ width: 320, height: 360 });
    await page.locator('#tools').click();
    await page.locator('#toolsPanel .options').waitFor();
    await checkAccessibility(page, language + ' chat tools');
    await page.locator('#maxTokens').selectOption('2048');
    await page.locator('#thinking').check();
    // A native IME can close or orientation change while the tools dialog has focus.
    await page.setViewportSize({ width: 393, height: 852 });
    await page.evaluate(
      () => new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(() => resolve())))
    );
    assert(await page.locator('#toolsPanel .options').isVisible());
    await page.locator('#closeTools').click();
    await page.locator('.composer .options').waitFor();
    assert.equal(await page.locator('#maxTokens').inputValue(), '2048');
    assert(await page.locator('#thinking').isChecked());
    await page.setViewportSize({ width: 320, height: 360 });
    await checkAccessibility(page, language + ' chat attachments');
    for (let i = 3; i >= 0; i--) {
      const remove = page.locator('#pending .remove');
      assert.equal(await remove.count(), i + 1);
      await remove.last().click();
      assert(await page.locator('#webBadge').isVisible());
    }
    assert.equal(await page.locator('#pending .remove').count(), 0);
    await page.evaluate(() => PocketEvents({ type: 'boot', data: { messages: [] } }));
    const prompts = page.locator('.suggestion');
    for (let i = 0; i < (await prompts.count()); i++) {
      await prompts.nth(i).click();
      const value = await page.locator('#input').inputValue();
      assert(value.length > 5);
      assert.equal(/[\u0400-\u04ff]/.test(value), language === 'ru', language + ' prompt ' + i);
    }
    await page.close();
  }
  assert.equal(
    failures.length,
    0,
    JSON.stringify(failures.slice(0, 4)) + ' (' + failures.length + ' of ' + count + ')'
  );
  console.log(
    'PASS ' + count + ' chat layouts with a reduced viewport, four attachments, RU/EN and large type'
  );
}).catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
