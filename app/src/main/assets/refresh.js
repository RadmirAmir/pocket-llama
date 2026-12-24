(function (root) {
  'use strict';

  // A single running read owns the bridge. While it is pending, remember one
  // more refresh. Navigation invalidates replies but never retries a mutation.
  function create({ enabled, read, interval, onError }) {
    let timer = 0;
    let generation = 0;
    let running = false;
    let queued = false;
    let forced = false;
    let retry = false;
    let followUntil = 0;

    function suspend() {
      generation++;
      clearTimeout(timer);
      queued = forced = retry = false;
    }

    function schedule(delay) {
      clearTimeout(timer);
      if (enabled()) timer = setTimeout(() => request(false), delay);
    }

    // Foreground services start asynchronously. Cover the interval between
    // accepting the action and the first durable "running" state.
    function follow(delay, duration = 12000) {
      followUntil = Date.now() + duration;
      schedule(delay);
    }

    async function request(force = false) {
      clearTimeout(timer);
      if (!enabled()) return;
      if (running) {
        queued = true;
        forced = forced || force;
        return;
      }
      running = true;
      const ticket = generation;
      const current = () => generation === ticket && enabled();
      let repeat = false;
      try {
        repeat = await read(current, force);
        if (current()) retry = false;
      } catch (error) {
        if (current()) {
          if (!retry) {
            retry = true;
            repeat = true;
          }
          if (force || !repeat) onError(error);
        }
      } finally {
        running = false;
        if (queued) {
          const next = forced;
          queued = forced = false;
          request(next);
        } else if (current() && (repeat || Date.now() < followUntil)) {
          schedule(interval);
        }
      }
    }

    return { request, follow, suspend };
  }

  root.PocketRefresh = Object.freeze({ create });
})(window);
