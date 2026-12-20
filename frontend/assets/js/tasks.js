/* Account-scoped task recovery. Polling lives outside page lifecycles. */
(function () {
  "use strict";
  var owner = null, timer = null, tasks = [], listeners = [], busy = false, epoch = 0;
  function current() { var u = window.Auth && window.Auth.currentUser(); return u && u.id || null; }
  function notify() { listeners.slice().forEach(function (fn) { fn(tasks.slice()); }); }
  function reset() { epoch++; if (timer) clearTimeout(timer); timer = null; owner = null; tasks = []; busy = false; notify(); }
  function schedule() { if (timer) clearTimeout(timer); timer = null; if (owner && !document.hidden) timer = setTimeout(safeRefresh, tasks.some(active) ? 5000 : 30000); }
  function active(t) { return t.status === "queued" || t.status === "processing"; }
  function refresh() {
    var account = current();
    if (!account || window.SLOWSCAPE_DEMO_MODE === true) { reset(); return Promise.resolve([]); }
    if (account !== owner) { reset(); owner = account; }
    if (busy) return Promise.resolve(tasks.slice());
    busy = true; var version = epoch;
    return window.API.tasks().then(function (items) {
      if (version !== epoch || current() !== account) return [];
      var previous = {}; tasks.forEach(function (t) { previous[t.task_id] = t.status; });
      var signature = function(list) { return JSON.stringify(list.map(function(t){return [t.task_id,t.status,t.prompt,t.error,t.asset && t.asset.video_id,t.asset && t.asset.title];})); };
      var changed = signature(tasks) !== signature(items);
      tasks = items;
      tasks.forEach(function (t) {
        if (t.asset) window.MOCK.pushGenerated(t.asset);
        if (previous[t.task_id] !== t.status) { t._initialSnapshot = !previous[t.task_id]; window.MOCK.setTaskSnapshot(t); }
      });
      if (changed) notify(); return tasks.slice();
    }).catch(function (error) {
      if (version === epoch && (error.status === 401 || error.status === 403)) {
        reset(); if (window.Auth) window.Auth.logout();
      }
      throw error;
    }).finally(function () { if (version === epoch) { busy = false; schedule(); } });
  }
  // Timer invocations handle errors; an explicit refresh exposes them to its caller.
  function safeRefresh() { return refresh().catch(function () { return tasks.slice(); }); }
  window.Tasks = {
    start: safeRefresh, reset: reset, refresh: refresh,
    track: function (id) {
      var account = current(); if (!account) return;
      if (owner !== account) { reset(); owner = account; }
      if (!tasks.some(function (t) { return t.task_id === id; })) tasks.unshift({ task_id: id, status: "queued", prompt: "风景正在生成" });
      window.MOCK.setTaskSnapshot(tasks.find(function (t) { return t.task_id === id; })); notify(); safeRefresh();
    },
    snapshot: function () { return tasks.slice(); },
    subscribe: function (fn) { listeners.push(fn); return function () { listeners = listeners.filter(function (f) { return f !== fn; }); }; },
    cancel: function (id) { return window.API.cancelTask(id).then(refresh); }
  };
  // Safe timer callback, and suspend/recover polling when the tab is hidden.
  document.addEventListener("visibilitychange", function () { if (document.hidden) { if(timer) clearTimeout(timer); timer=null; } else safeRefresh(); });
})();
