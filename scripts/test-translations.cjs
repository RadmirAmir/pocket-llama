// Exercise the entire offline dictionary independently of any screen.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const directory = path.join(__dirname, '../app/src/main/assets');
const raw = fs.readFileSync(path.join(directory, 'i18n-en.json'), 'utf8');
const dictionary = JSON.parse(raw);
const source = fs.readFileSync(path.join(directory, 'i18n.js'), 'utf8');

let loads = 0;
function page(language) {
  const window = {
    Notes: {
      language: () => language,
      translations() {
        loads++;
        return raw;
      }
    }
  };
  vm.runInNewContext(source, { window });
  return window.PocketI18n;
}
const ru = page('ru');
assert.equal(loads, 0);
const en = page('en');
assert.equal(loads, 1);

const keys = Object.keys(dictionary);
const phrases = keys.filter((k) => k.length >= 5).sort((a, b) => b.length - a.length);
function reference(s) {
  if (Object.hasOwn(dictionary, s)) return dictionary[s];
  for (const k of phrases) s = s.split(k).join(dictionary[k]);
  return s;
}
for (const key of keys) {
  assert.equal(ru.t(key), key);
  assert.equal(en.t(key), dictionary[key]);
  const sample = '• ' + key + ' 19 / 40';
  assert.equal(ru.status(sample), sample);
  assert.equal(en.status(sample), reference(sample));
}
console.log('PASS:', keys.length, 'RU/EN labels and embedded status phrases');
if (process.argv.includes('--bench')) {
  const messages = Array.from(
    { length: 150 },
    (_, i) => ['CPU · 4 · ' + i, 'Готово · ' + i, 'Распознаём · ' + i + ' %'][i % 3]
  );
  function median(run) {
    let elapsed = [];
    for (let i = 0; i < 13; i++) {
      const start = performance.now();
      for (const text of messages) run(text);
      if (i >= 2) elapsed.push(performance.now() - start);
    }
    return elapsed.sort((a, b) => a - b)[5];
  }
  console.log(
    JSON.stringify({
      messages: messages.length,
      referenceMs: median(reference),
      currentMs: median(en.status)
    })
  );
}
