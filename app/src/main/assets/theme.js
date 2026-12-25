(function () {
  'use strict';
  var mode = 'auto';
  try {
    var bridge = window.Studio || window.Photos || window.Pocket || window.Notes;
    mode =
      bridge && bridge.appearance ? bridge.appearance() : localStorage.getItem('pocket-appearance') || 'auto';
  } catch (e) {}
  function apply(value) {
    mode = ['auto', 'light', 'dark'].indexOf(value) >= 0 ? value : 'auto';
    if (mode === 'auto') document.documentElement.removeAttribute('data-theme');
    else document.documentElement.setAttribute('data-theme', mode);
    try {
      localStorage.setItem('pocket-appearance', mode);
    } catch (e) {}
  }
  window.PocketTheme = {
    set: apply,
    get: function () {
      return mode;
    }
  };
  apply(mode);
})();
