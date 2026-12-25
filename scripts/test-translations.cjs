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
const phrases = keys.filter((k) => k.length >= 5 || k === ' МБ').sort((a, b) => b.length - a.length);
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
for (const [source, expected] of [
  ['Загрузка аудио · 22.2 МБ из 88.1 МБ', 'Audio download · 22.2 MB of 88.1 MB'],
  ['Восстанавливаем соединение · попытка 2 из 3', 'Reconnecting · attempt 2 of 3'],
  [
    'Конспект · проход 2, часть 3 · пишем заметки, 400 знаков',
    'Summary · pass 2, part 3 · writing notes, 400 characters'
  ],
  [
    'Модель не укладывается в короткий ответ. Завершённые части сохранены [SUMMARY_LIMIT]',
    'The model exceeded the response limit. Completed parts are saved [SUMMARY_LIMIT]'
  ],
  [
    'Локальная LLM не отвечает после обрыва. Завершённые части сохранены; можно продолжить [SUMMARY_SERVER_LOST/502]',
    'The local model did not respond after a disconnect. Completed parts are saved. Resume when ready [SUMMARY_SERVER_LOST/502]'
  ],
  [
    'GGUF 800 MiB; оценка процесса 1250 MiB\nВеса и запас backend 900 MiB; рабочий резерв 200 MiB\nKV / состояние 150 MiB (attention, оценка по GGUF)\nRAM всего 4096 MiB; доступно сейчас 2048 MiB\nДоступно после резерва 1536 MiB; лимит RSS 1536 MiB',
    'GGUF 800 MiB · estimated process memory 1250 MiB\nWeights and backend reserve 900 MiB · work buffer 200 MiB\nKV and state 150 MiB (attention estimated from GGUF metadata)\nTotal RAM 4096 MiB · currently available 2048 MiB\nAvailable after reserve 1536 MiB · RSS limit 1536 MiB'
  ]
]) {
  assert.equal(ru.status(source), source);
  assert.equal(en.status(source), expected);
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
