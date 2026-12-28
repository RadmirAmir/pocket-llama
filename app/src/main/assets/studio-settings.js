(function () {
  'use strict';
  // Keep configuration and download state scoped to the settings screen.
  // In particular, late status updates must never replace an edited form.
  function create({
    $,
    el,
    button,
    icon,
    setIcon,
    call,
    toast,
    fail,
    openSheet,
    closeSheet,
    confirmSheet,
    actionRow,
    enabled,
    t: _t
  }) {
    let configData = null,
      configDirty = false,
      settingsKey = '',
      saveAdvanced = null;
    function bytes(n) {
      return n >= 1073741824
        ? (n / 1073741824).toFixed(1).replace('.', window.PocketI18n.language() === 'ru' ? ',' : '.') +
            _t(' ГБ')
        : Math.round(n / 1048576) + _t(' МБ');
    }
    const hub = window.PocketModelHub.create({
      $, el, button, icon, call, toast, fail, confirmSheet, closeSheet, bytes, t: _t,
      reload: () => refresh.follow(150, 3200),
      activate: saveConfig
    });
    let transfer = null;
    const cancelImport = $('cancelModelImport');
    function updateImport(p) {
      if (!transfer || p.id !== transfer.id || p.done < transfer.done) return;
      const stopping = p.stopping || transfer.stopping;
      transfer = { ...p, stopping };
      const title = stopping
        ? _t('Отменяем импорт…')
        : p.total > 0 && p.done === p.total
          ? _t('Проверяем файл')
          : _t('Импорт GGUF');
      if ($('importTitle').textContent !== title) $('importTitle').textContent = title;
      cancelImport.disabled = !!stopping;
      $('importBytes').textContent = bytes(p.done) + (p.total > 0 ? _t(' из ') + bytes(p.total) : '');
      const meter = $('importMeter');
      if (p.total > 0) {
        meter.max = p.total;
        meter.value = p.done;
      } else meter.removeAttribute('value');
    }
    function importSnapshot(p) {
      const panel = $('modelImport');
      if (!p || !p.id) {
        transfer = null;
        panel.hidden = true;
        return;
      }
      const fresh = !transfer || p.id !== transfer.id;
      if (fresh) transfer = p;
      panel.hidden = false;
      updateImport(p);
      if (fresh) panel.scrollIntoView({ block: 'nearest' });
    }
    cancelImport.onclick = async function () {
      if (!transfer) return;
      const { id } = transfer;
      updateImport({ ...transfer, stopping: true });
      try {
        await call('cancelModelImport', { id });
      } catch (e) {
        if (transfer && transfer.id === id) {
          transfer.stopping = false;
          updateImport(transfer);
          fail(e);
        }
      }
      loadSettings(false);
    };
    function modelLabel(name) {
      return name.replace(/-[0-9a-f]{8}\.gguf$/i, '').replace(/\.gguf$/i, '');
    }
    const refresh = window.PocketRefresh.create({
      enabled,
      onError: fail,
      interval: 2000,
      async read(current, force) {
        const data = await call('config', { modelHub: true });
        if (!current()) return false;
        configData = data;
        const key = JSON.stringify([
          data.config,
          data.models,
          data.projectors,
          data.active,
          data.ready,
          data.importing,
          data.busy,
          data.appearance,
          data.pinTimeoutSeconds
        ]);
        if ((key !== settingsKey || force) && !configDirty) {
          settingsKey = key;
          renderSettings(data);
        } else {
          const status = $('runtimeStatus');
          if (status && !data.importing && data.config.modelName) {
            status.textContent = window.PocketI18n.status(data.status);
            status.classList.toggle('ready', data.ready);
          }
          hub.update(data);
          if (data.catalogue) renderCatalogue(data.catalogue, data);
        }
        importSnapshot(data.importing && data.importProgress);
        return !!(
          data.active ||
          data.importing ||
          data.busy ||
          hub.running(data)
        );
      }
    });
    function loadSettings(force) {
      return refresh.request(force);
    }
    function settingsSection(label) {
      var section = el('section', 'settings-section');
      section.appendChild(el('div', 'section-label', label));
      return section;
    }
    function selectControl(id, values, current, disabled) {
      var select = el('select');
      select.id = id;
      values.forEach(function (pair) {
        var o = el('option', '', pair[1]);
        o.value = pair[0];
        select.append(o);
      });
      select.value = String(current);
      select.disabled = !!disabled;
      return select;
    }
    function settingSelect(block, label, sub, id, values, current, disabled) {
      var row = el('label', 'settings-row'),
        copy = el('div', 'row-copy');
      copy.append(el('strong', '', label));
      if (sub) copy.append(el('p', '', sub));
      var select = selectControl(id, values, current, disabled);
      row.append(copy, select);
      block.append(row);
      select.onchange = function () {
        var payload = {};
        payload[id] = typeof current === 'number' ? Number(select.value) : select.value;
        saveConfig(payload);
      };
      return select;
    }
    async function saveConfig(payload) {
      try {
        refresh.suspend();
        var data = await call('saveConfig', payload);
        data.ocr = configData.ocr;
        data.embedding = configData.embedding;
        configDirty = false;
        settingsKey = '';
        configData = data;
        renderSettings(data);
        if (
          data.active ||
          data.busy ||
          data.importing ||
          hub.running(data)
        )
          refresh.follow(1500);
        toast(_t('Настройки сохранены'));
        return true;
      } catch (e) {
        fail(e);
        loadSettings(true);
        return false;
      }
    }
    function renderSettings(data) {
      configDirty = false;
      var host = $('settingsContent'),
        c = data.config,
        locked = data.active || data.busy || data.importing;
      host.textContent = '';
      var languageSection = settingsSection(_t('Язык интерфейса')),
        languages = el('div', 'language-picker');
      [
        ['ru', 'RU · Русский'],
        ['en', 'EN · English']
      ].forEach(function (option) {
        var b = button(option[1], '', function () {
          if (option[0] === window.PocketI18n.language()) return;
          var change = function () {
            call('language', { value: option[0] }).catch(fail);
          };
          if (configDirty)
            confirmSheet(
              _t('Сменить язык?'),
              _t('Несохранённые параметры модели будут сброшены. Записи и документы сохранятся.'),
              _t('Сменить язык'),
              change
            );
          else change();
        });
        b.dataset.language = option[0];
        b.setAttribute('aria-pressed', window.PocketI18n.language() === option[0]);
        languages.append(b);
      });
      languageSection.append(
        languages,
        el(
          'p',
          'settings-description',
          _t('GigaAM v4 распознаёт русскую и английскую речь независимо от языка интерфейса.')
        )
      );
      host.append(languageSection);
      if (data.busy)
        host.appendChild(
          el(
            'p',
            'settings-busy',
            _t('Сейчас идёт запись или обработка. Параметры модели станут доступны после завершения.')
          )
        );
      var modelSection = settingsSection(_t('Модель для конспектов и чата')),
        card = el('div', 'model-card'),
        top = el('div', 'model-card-top'),
        symbol = el('div', 'model-symbol');
      symbol.append(icon('cpu'));
      var text = el('div', 'model-text'),
        selectedModel = data.models.find(function (m) {
          return m.name === c.modelName;
        });
      text.append(
        el('h3', '', selectedModel ? modelLabel(selectedModel.name) : _t('Выберите модель')),
        el(
          'p',
          'model-caption',
          selectedModel
            ? bytes(selectedModel.bytes) + _t(' · GGUF · на телефоне')
            : _t('GGUF · без облака и подписки')
        )
      );
      var more = button('', 'icon-button', modelMenu, 'more');
      more.setAttribute('aria-label', _t('Управление моделями'));
      more.disabled = locked;
      top.append(symbol, text, more);
      card.append(top);
      var actions = el('div', 'model-actions');
      if (selectedModel) {
        var start = button(
          data.active ? _t('Остановить') : data.importing ? _t('Добавляем…') : _t('Запустить для чата'),
          'primary',
          async function () {
            try {
              await call(data.active ? 'stopServer' : 'startServer');
              refresh.follow(250);
            } catch (e) {
              fail(e);
            }
          },
          data.active ? 'stop' : 'play'
        );
        start.disabled = data.busy || data.importing;
        var chat = button(
          _t('Открыть чат'),
          'secondary',
          function () {
            call('chat').catch(fail);
          },
          'chat'
        );
        chat.disabled = !data.ready;
        actions.append(start, chat);
      } else {
        var add = button(
          _t('Выбрать модель'),
          'primary',
          function () {
            hub.open('llm');
          },
          'cpu'
        );
        add.disabled = locked;
        actions.append(add);
      }
      card.append(actions);
      var status = el(
        'p',
        'runtime-status' + (data.ready ? ' ready' : ''),
        data.importing
          ? _t('Импортируем файл. Это может занять несколько минут.')
          : selectedModel
            ? window.PocketI18n.status(data.status)
            : _t('Для расшифровки речи модель уже встроена.')
      );
      status.id = 'runtimeStatus';
      card.append(status);
      var bar = el('div', 'memory-bar'),
        fill = el('i');
      fill.style.width =
        Math.max(1, Math.min(100, (data.availableBytes / Math.max(1, data.totalBytes)) * 100)) + '%';
      bar.append(fill);
      var caption = el('div', 'memory-caption');
      caption.append(
        el('span', '', _t('Свободно ') + bytes(data.availableBytes)),
        el('span', '', _t('Память ') + bytes(data.totalBytes))
      );
      card.append(bar, caption);
      modelSection.append(
        card,
        el(
          'p',
          'settings-description',
          _t(
            'Речь и языковая модель работают по очереди. При создании конспекта модель запускается и освобождает память автоматически.'
          )
        )
      );
      host.append(modelSection);
      if (data.models.length > 1) {
        var selection = settingsSection(_t('Выбор модели')),
          block = el('div', 'settings-block');
        settingSelect(
          block,
          _t('Языковая модель'),
          _t('Для конспектов и чата'),
          'modelName',
          data.models.map(function (m) {
            return [m.name, modelLabel(m.name)];
          }),
          c.modelName,
          locked
        );
        selection.append(block);
        host.append(selection);
      }
      var runtime = settingsSection(_t('Работа модели')),
        runtimeBlock = el('div', 'settings-block');
      settingSelect(
        runtimeBlock,
        _t('Вычисления'),
        _t('CPU — универсальный режим'),
        'backend',
        data.backends.map(function (b) {
          return [b, b === 'cpu' ? 'CPU' : b === 'vulkan' ? 'Vulkan · GPU' : 'OpenCL · GPU'];
        }),
        c.backend,
        locked
      );
      var contextValues = [512, 1024, 2048, 4096, 8192, 16384, 32768];
      if (contextValues.indexOf(c.contextPerSlot) < 0) contextValues.push(c.contextPerSlot);
      contextValues.sort(function (a, b) {
        return a - b;
      });
      settingSelect(
        runtimeBlock,
        _t('Объём контекста'),
        _t('Больше контекст — больше памяти'),
        'contextPerSlot',
        contextValues.map(function (n) {
          return [n, n.toLocaleString(window.PocketI18n.locale()) + _t(' ток.')];
        }),
        c.contextPerSlot,
        locked
      );
      runtime.append(runtimeBlock);
      host.append(runtime);
      var appearance = settingsSection(_t('Оформление')),
        picker = el('div', 'theme-picker');
      [
        ['auto', _t('Система'), 'auto'],
        ['light', _t('Светлая'), 'sun'],
        ['dark', _t('Тёмная'), 'moon']
      ].forEach(function (t) {
        var b = button(
          t[1],
          '',
          function () {
            window.PocketTheme.set(t[0]);
            call('theme', { value: t[0] })
              .then(function () {
                settingsKey = '';
                loadSettings(true);
              })
              .catch(fail);
          },
          t[2]
        );
        b.setAttribute('aria-pressed', window.PocketTheme.get() === t[0]);
        picker.append(b);
      });
      appearance.append(picker);
      host.append(appearance);
      var local = settingsSection(_t('Приватность')),
        localBlock = el('div', 'settings-block'),
        localRow = el('div', 'settings-row'),
        copy = el('div', 'row-copy');
      copy.append(
        el('strong', '', _t('Ваши разговоры остаются вашими.')),
        el(
          'p',
          '',
          _t('Аудио, фото, тексты и история чата зашифрованы на телефоне. Доступ к приложению защищён кодом.')
        )
      );
      localRow.append(icon('lock'), copy);
      localBlock.append(localRow);
      local.append(localBlock);
      host.append(local);
      var security = settingsSection(_t('Защита доступа')),
        securityBlock = el('div', 'settings-block');
      var timeoutRow = el('label', 'settings-row'),
        timeoutCopy = el('div', 'row-copy');
      timeoutCopy.append(el('strong', '', _t('Запрашивать код после сворачивания')));
      var savedTimeout = Number.isInteger(data.pinTimeoutSeconds) ? data.pinTimeoutSeconds : 60;
      var timeout = selectControl(
        'pinTimeoutSeconds',
        [
          [0, _t('Сразу')],
          [30, _t('30 секунд')],
          [60, _t('1 минута')],
          [300, _t('5 минут')]
        ],
        savedTimeout,
        false
      );
      timeout.onchange = async function () {
        var seconds = Number(timeout.value);
        timeout.disabled = true;
        try {
          await call('pinTimeout', { seconds: seconds });
          savedTimeout = seconds;
          data.pinTimeoutSeconds = seconds;
          toast(_t('Настройки сохранены'));
        } catch (e) {
          timeout.value = String(savedTimeout);
          fail(e);
        } finally {
          timeout.disabled = false;
        }
      };
      timeoutRow.append(timeoutCopy, timeout);
      securityBlock.append(timeoutRow);
      securityBlock.append(
        button(
          _t('Сменить код входа'),
          'text-button full',
          function () {
            call('security').catch(fail);
          },
          'lock'
        ),
        button(
          _t('Заблокировать Pocket'),
          'text-button full',
          function () {
            call('lock').catch(fail);
          },
          'lock'
        )
      );
      security.append(
        securityBlock,
        el(
          'p',
          'settings-description',
          _t(
            'При выключении экрана и ручной блокировке код нужен сразу. Фоновая запись остаётся зашифрованной.'
          )
        )
      );
      host.append(security);
      var advanced = settingsSection(_t('Для опытных пользователей')),
        toggle = button(data.isPlay ? _t('Параметры модели') : _t('Параметры и локальный API'), 'advanced-toggle', function () {
          var fields = $('advancedFields');
          fields.hidden = !fields.hidden;
          toggle.setAttribute('aria-expanded', !fields.hidden);
          setIcon(toggle.lastElementChild, fields.hidden ? 'down' : 'up');
        });
      var arrow = el('span');
      arrow.append(icon('down'));
      toggle.append(arrow);
      toggle.setAttribute('aria-expanded', 'false');
      toggle.setAttribute('aria-controls', 'advancedFields');
      var fields = el('div', 'advanced-fields');
      fields.id = 'advancedFields';
      fields.hidden = true;
      fields.append(
        el(
          'p',
          'settings-description',
          _t(
            'Меняйте параметры при остановленной модели. Для первого запуска подойдут CPU, 2 048 токенов и один запрос.'
          )
        )
      );
      function numeric(label, key, min, max) {
        var row = el('label', 'field-row'),
          input = el('input');
        input.type = 'number';
        input.inputMode = 'numeric';
        input.min = min;
        input.max = max;
        input.step = 1;
        input.value = c[key];
        input.dataset.key = key;
        input.disabled = locked;
        row.append(el('span', '', label), input);
        fields.append(row);
        input.oninput = function () {
          configDirty = true;
        };
      }
      function check(label, key) {
        var row = el('label', 'field-row'),
          input = el('input');
        input.type = 'checkbox';
        input.checked = c[key];
        input.dataset.key = key;
        input.disabled = locked;
        row.append(el('span', '', label), input);
        fields.append(row);
        input.onchange = function () {
          configDirty = true;
        };
      }
      numeric(_t('Потоки CPU'), 'threads', 1, 8);
      numeric(_t('Одновременные запросы'), 'slots', 1, 2);
      numeric(_t('Слои на GPU'), 'gpuLayers', 0, 999);
      numeric(_t('Бюджет памяти, МБ · 0 — авто'), 'budgetMiB', 0, 16384);
      numeric(_t('Резерв для Android, МБ'), 'systemReserveMiB', 512, 8192);
      numeric(_t('Резерв KV для неизвестной модели, МБ'), 'unknownKvMiB', 256, 16384);
      [
        [_t('Кэш ключей'), 'cacheK'],
        [_t('Кэш значений'), 'cacheV']
      ].forEach(function (pair) {
        var row = el('label', 'field-row'),
          select = selectControl(
            'advanced_' + pair[1],
            [
              ['f16', 'F16'],
              ['q8_0', 'Q8']
            ],
            c[pair[1]],
            locked
          );
        select.dataset.key = pair[1];
        select.onchange = function () {
          configDirty = true;
        };
        row.append(el('span', '', pair[0]), select);
        fields.append(row);
      });
      check(_t('Отображать файл через mmap'), 'mmap');
      check(_t('Быстрые ядра CPU'), 'cpuAcceleration');
      check(_t('Совместимость Vulkan'), 'vulkanCompatibility');
      check(_t('Блокировать запуск по оценке памяти'), 'strictMemory');
      check(_t('Работать с выключенным экраном'), 'stayAwake');
      var projRow = el('label', 'field-row'),
        proj = selectControl(
          'advanced_projectorName',
          [['', _t('Без изображений')]].concat(
            data.projectors.map(function (m) {
              return [m.name, modelLabel(m.name)];
            })
          ),
          c.projectorName,
          locked
        );
      proj.dataset.key = 'projectorName';
      proj.onchange = function () {
        configDirty = true;
      };
      projRow.append(el('span', '', _t('Модуль изображений · mmproj')), proj);
      fields.append(projRow);
      var addProj = button(
        _t('Добавить mmproj'),
        'text-button',
        function () {
          call('importModel', { projector: true }).catch(fail);
        },
        'image'
      );
      addProj.disabled = locked;
      fields.append(addProj);
      if (!data.isPlay) numeric(_t('Порт локального API'), 'port', 1024, 65535);
      if (!data.isPlay) check(_t('Доступ к API из локальной сети'), 'lan');
      saveAdvanced = async function () {
        var payload = {},
          valid = true;
        fields.querySelectorAll('[data-key]').forEach(function (input) {
          if (input.type === 'number') {
            var value = Number(input.value);
            if (
              !input.value ||
              !Number.isInteger(value) ||
              value < Number(input.min) ||
              value > Number(input.max)
            ) {
              valid = false;
              input.setAttribute('aria-invalid', 'true');
            } else {
              input.removeAttribute('aria-invalid');
              payload[input.dataset.key] = value;
            }
          } else payload[input.dataset.key] = input.type === 'checkbox' ? input.checked : input.value;
        });
        if (!valid) {
          toast(_t('Проверьте значения параметров'), true);
          return false;
        }
        return await saveConfig(payload);
      };
      var save = button(_t('Сохранить параметры'), 'primary save-settings', function () {
        saveAdvanced();
      });
      save.disabled = locked;
      fields.append(save);
      if (!data.isPlay) fields.append(
        button(
          _t('Скопировать ключ API'),
          'text-button full',
          function () {
            call('copyApiKey')
              .then(function () {
                toast(_t('Ключ API скопирован'));
              })
              .catch(fail);
          },
          'copy'
        )
      );
      fields.append(
        button(_t('Диагностика'), 'text-button full', logsSheet, 'info')
      );
      advanced.append(toggle, fields);
      host.append(advanced);
      hub.mount(host, data);
      catalogueKey = '';
      if (data.catalogue) renderCatalogue(data.catalogue, data);
      var footer = el('footer', 'settings-footer');
      footer.append(el('b', '', 'Pocket.'), el('div', '', _t('Версия ') + data.version));
      var privacy = el('div', 'footer-privacy');
      privacy.append(icon('lock'), el('span', '', _t('Сделано для жизни без облака')));
      footer.append(privacy);
      if (data.isPlay) footer.append(
        button(_t('Политика конфиденциальности'), 'text-button', function () {
          call('privacy').catch(fail);
        }, 'lock'),
        el('small', '', _t('Поиск работает на SearXNG под лицензией AGPLv3, без гарантий.')),
        button(_t('Исходники SearXNG (ZIP)'), 'text-button', function () {
          call('searchSources').catch(fail);
        }, 'info')
      );
      footer.append(
        button(
          _t('Лицензии компонентов'),
          'text-button',
          function () {
            call('licenses').catch(fail);
          },
          'info'
        )
      );
      host.append(footer);
    }
    var catalogueKey = '';
    function renderCatalogue(data, settings) {
      var host = $('catalogueContent');
      if (!host) return;
      var jobs = hub.jobs(data).filter(job => !(data.asr || []).some(pack => pack.id === job.id)),
        active = jobs.filter(j => j.active),
        locked = settings.active || settings.busy || settings.importing;
      var key = JSON.stringify([
        (data.models || []).map(function (m) {
          return [
            m.id,
            m.title,
            m.description,
            m.bytes,
            m.workingBytes,
            m.license,
            m.installed,
            m.selected,
            m.recommended,
            m.compatible,
            m.hasSpace,
            m.warning,
            m.partial > 0
          ];
        }),
        jobs.map(j => [j.id, j.active, j.state]),
        locked,
        data.refreshAvailable
      ]);
      if (key !== catalogueKey) {
        catalogueKey = key;
        host.textContent = '';
        host.append(
          el(
            'p',
            'settings-description',
            _t(
              'Меньше параметров — быстрее ответы. Две модели скачиваются одновременно, остальные ждут в очереди. Для чата и конспектов выберите одну.'
            )
          )
        );
        var progress = el('div', 'catalogue-progress');
        progress.id = 'catalogueProgress';
        progress.setAttribute('role', 'status');
        host.append(progress);
        if (active.length > 1) host.append(button(_t('Приостановить всё'), 'secondary full', () => {
          const pause = hub.jobs(data).some(job => job.active && (data.asr || []).some(pack => pack.id === job.id))
            ? Promise.all(active.map(({ id }) => call('pauseModelDownload', { id })))
            : call('pauseModelDownload', { id: '' });
          pause.then(() => refresh.follow(100, 3000)).catch(fail);
        }, 'pause'));
        (data.models || [])
          .slice()
          .sort(function (a, b) {
            return Number(b.recommended) - Number(a.recommended);
          })
          .forEach(function (m) {
            var card = el('article', 'catalogue-card' + (m.recommended ? ' recommended' : '')),
              top = el('div', 'catalogue-top'),
              copy = el('div');
            copy.append(el('h3', '', m.title));
            var badge = m.selected
              ? _t('Выбрана')
              : m.recommended
                ? _t('Рекомендуем для телефона')
                : m.installed
                  ? _t('Установлена')
                  : m.tier === 'fast'
                    ? _t('Меньше памяти')
                    : m.tier === 'quality'
                      ? _t('Больше ресурсов')
                      : _t('Баланс');
            copy.append(el('span', 'catalogue-badge', badge + ' · ' + m.license));
            const precision = (m.id || '').match(/(?:^|-)q[0-9](?:_[a-z0-9]+)*/i);
            let origin = '';
            try {
              const url = new URL(m.source);
              origin = url.hostname === 'huggingface.co' ? 'Hugging Face · ' + url.pathname.split('/')[1] : url.hostname;
            } catch (_) {}
            copy.append(el('div', 'models-origin', [precision ? precision[0].replace('-', '').toUpperCase() : '', origin].filter(Boolean).join(' · ')));
            top.append(copy);
            card.dataset.modelId = m.id;
            var sizes = el('dl', 'model-sizes');
            function size(label, value) {
              var item = el('div');
              item.append(el('dt', '', label), el('dd', '', value));
              sizes.append(item);
            }
            size(_t('Размер файла'), bytes(m.bytes));
            if (m.workingBytes > 0) size(_t('ОЗУ для работы'), '≈ ' + bytes(m.workingBytes));
            card.append(top, el('p', '', window.PocketI18n.status(m.description)), sizes);
            if (window.PocketI18n.status(m.warning))
              card.append(el('p', 'catalogue-warning', window.PocketI18n.status(m.warning)));
            if (!m.hasSpace && !m.installed)
              card.append(el('p', 'catalogue-warning', _t('Недостаточно места для загрузки')));
            var actions = el('div', 'model-actions'),
              current = active.some(job => job.id === m.id);
            if (current) {
              var pause = button(
                _t('Приостановить'),
                'secondary',
                function () {
                  call('pauseModelDownload', { id: m.id })
                    .then(function () {
                      refresh.follow(100, 3000);
                      toast(_t('Приостанавливаем. Загруженное сохранится.'));
                    })
                    .catch(fail);
                },
                'pause'
              );
              actions.append(pause);
            } else if (m.installed) {
              var use = button(
                m.selected ? _t('Выбрана') : _t('Использовать'),
                'primary',
                async function () {
                  try {
                    await call('useCatalogueModel', { id: m.id });
                    settingsKey = '';
                    await loadSettings(true);
                    refresh.follow(1700, 2000);
                    toast(_t('Модель выбрана. Можно открыть чат или создать конспект.'));
                  } catch (e) {
                    fail(e);
                  }
                },
                'check'
              );
              use.disabled = locked || m.selected || !m.compatible;
              actions.append(use);
            } else {
              var download = button(
                m.partial > 0 ? _t('Продолжить загрузку') : _t('Скачать'),
                'primary',
                function () {
                  confirmSheet(
                    m.partial > 0 ? _t('Продолжить загрузку?') : _t('Загрузить ') + m.title + '?',
                    (m.partial > 0 ? _t('Уже сохранено ') + bytes(m.partial) + '. ' : '') +
                      (origin ? origin + '. ' : '') + _t('Размер модели — ') +
                      bytes(m.bytes) +
                      _t(
                        '. Нужен интернет; для большого файла удобнее Wi-Fi. После загрузки чат и конспекты работают без сети.'
                      ) +
                      (m.license === 'LFM Open License v1.0'
                        ? ' ' + _t('Для коммерческого использования при годовой выручке от 10 млн долларов США уточните условия у Liquid AI.')
                        : ''),
                    _t('Загрузить'),
                    async function () {
                      try {
                        await call('downloadModel', { id: m.id });
                        closeSheet();
                        refresh.follow(300);
                      } catch (e) {
                        fail(e);
                      }
                    }
                  );
                },
                'download'
              );
              download.disabled = !m.compatible || !m.hasSpace;
              actions.append(download);
            }
            actions.append(
              button(
                _t('Источник'),
                'text-button',
                function () {
                  call('catalogueSource', { id: m.id }).catch(fail);
                },
                'info'
              )
            );
            card.append(actions);
            host.append(card);
          });
        var own = button(
          _t('Импортировать свой GGUF'),
          'text-button full',
          function () {
            call('importModel').catch(fail);
          },
          'plus'
        );
        own.disabled = locked;
        host.append(own);
        if (data.refreshAvailable)
          host.append(
            button(
              _t('Обновить каталог'),
              'text-button full',
              async function () {
                try {
                  await call('refreshCatalogue');
                  catalogueKey = '';
                  loadSettings(false);
                  toast(_t('Каталог обновлён'));
                } catch (e) {
                  fail(e);
                }
              },
              'refresh'
            )
          );
      }
      var p = $('catalogueProgress');
      if (p) {
        const visible = jobs.filter(j => j.active || j.state === 'error' || j.state === 'paused');
        p.hidden = !visible.length;
        p.textContent = '';
        for (const job of visible) {
          const m = (data.models || []).find(m => m.id === job.id);
          const row = el('div', 'models-transfer');
          const label = job.state === 'queued' ? _t('В очереди') :
            window.PocketI18n.status(job.stage || '') || _t('Можно продолжить загрузку');
          row.append(el('strong', '', (m ? m.title + ' · ' : '') + label));
          if (job.total) row.append(el('p', '', bytes(job.done || 0) + ' / ' + bytes(job.total)));
          if (job.error) row.append(el('p', 'catalogue-warning', window.PocketI18n.status(job.error)));
          if (job.active && job.state !== 'queued') {
            const track = el('div', 'job-track'), fill = el('div');
            fill.style.width = Math.max(1, Math.min(100, ((job.done || 0) / Math.max(1, job.total || 0)) * 100)) + '%';
            track.append(fill);
            row.append(track);
          }
          p.append(row);
        }
      }
    }
    function modelMenu() {
      if (!configData) return;
      var box = el('div');
      box.append(
        actionRow(_t('Каталог моделей'), _t('Подбор под ваш телефон'), 'cpu', function () {
          closeSheet();
          hub.open('llm');
        })
      );
      configData.models.forEach(function (m) {
        box.append(
          actionRow(
            modelLabel(m.name),
            bytes(m.bytes) + (m.name === configData.config.modelName ? _t(' · выбрана') : ''),
            'cpu',
            async function () {
              try {
                await saveConfig({ modelName: m.name });
                closeSheet();
              } catch (e) {
                fail(e);
              }
            }
          )
        );
      });
      box.append(
        actionRow(_t('Добавить модель'), _t('Импорт файла GGUF'), 'plus', function () {
          call('importModel').then(closeSheet).catch(fail);
        })
      );
      if (configData.config.modelName)
        box.append(
          actionRow(_t('Информация о модели'), _t('Архитектура и оценка памяти'), 'info', inspectSheet)
        );
      if (configData.config.modelName)
        box.append(
          actionRow(
            _t('Удалить выбранную модель'),
            _t('Исходный файл останется в своём месте'),
            'trash',
            function () {
              var name = configData.config.modelName;
              confirmSheet(
                _t('Удалить копию модели?'),
                _t('Файл будет удалён из приложения. Ваши записи и исходная модель останутся.'),
                _t('Удалить модель'),
                async function () {
                  try {
                    await call('deleteModel', { name: name });
                    closeSheet();
                    loadSettings(true);
                    toast(_t('Модель удалена'));
                  } catch (e) {
                    fail(e);
                  }
                },
                true
              );
            },
            true
          )
        );
      if (configData.projectors.length)
        box.append(
          actionRow(
            _t('Управление mmproj'),
            _t('Выбрать и удалить модуль изображений'),
            'image',
            projectorMenu
          )
        );
      openSheet(_t('Ваши модели'), box);
    }
    function projectorMenu() {
      var box = el('div');
      configData.projectors.forEach(function (m) {
        box.append(
          actionRow(
            modelLabel(m.name),
            bytes(m.bytes) + _t(' · удалить копию'),
            'trash',
            function () {
              confirmSheet(
                _t('Удалить mmproj?'),
                modelLabel(m.name),
                _t('Удалить'),
                async function () {
                  try {
                    await call('deleteModel', { name: m.name, projector: true });
                    closeSheet();
                    loadSettings(true);
                  } catch (e) {
                    fail(e);
                  }
                },
                true
              );
            },
            true
          )
        );
      });
      openSheet(_t('Модули изображений'), box);
    }
    async function inspectSheet() {
      try {
        var data = await call('inspect'),
          box = el('div');
        box.append(
          el(
            'p',
            'sheet-copy',
            modelLabel(data.model) + ' · ' + data.architecture + ' · ' + bytes(data.bytes)
          ),
          el('p', 'sheet-copy', data.memory),
          el('pre', 'logs', JSON.stringify(data.metadata, null, 2))
        );
        openSheet(_t('О модели'), box);
      } catch (e) {
        fail(e);
      }
    }
    async function logsSheet() {
      try {
        var data = await call('logs'),
          box = el('div');
        box.append(
          el('p', 'sheet-copy', data.memory || _t('Диагностика локального движка')),
          el('pre', 'logs', data.logs || _t('Журнал пока пуст.'))
        );
        if (data.endpoint) box.append(el('p', 'sheet-copy', data.endpoint));
        box.append(
          button(
            _t('Скопировать журнал'),
            'secondary full',
            function () {
              call('copy', { text: data.logs })
                .then(function () {
                  toast(_t('Журнал скопирован'));
                })
                .catch(fail);
            },
            'copy'
          )
        );
        openSheet(_t('Диагностика'), box);
      } catch (e) {
        fail(e);
      }
    }
    function leave(done) {
      if (!configDirty) {
        done();
        return;
      }
      confirmSheet(
        _t('Сохранить изменения?'),
        _t('Вы изменили параметры модели. Можно сохранить их или вернуться без изменений.'),
        _t('Сохранить'),
        async function () {
          if (saveAdvanced && (await saveAdvanced())) {
            configDirty = false;
            done();
          }
        }
      );
      const skip = button(_t('Вернуться без сохранения'), 'text-button full', function () {
        configDirty = false;
        settingsKey = '';
        done();
      });
      $('sheetContent').append(skip);
    }
    return { back: hub.back, refresh: loadSettings, suspend: refresh.suspend, leave, dirty: () => configDirty, updateImport };
  }
  window.PocketSettings = Object.freeze({ create });
})();
