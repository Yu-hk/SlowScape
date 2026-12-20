// api.js — 后端 API 客户端。仅显式开启 SLOWSCAPE_DEMO_MODE 时回退到前端 mock。
// 路径相对当前 origin，配合后端静态托管可单端口运行，无需跨域。
(function () {
  "use strict";
  var API_BASE = (window.SLOWSCAPE_API_BASE || "/api/v1/videos");
  var DEMO_MODE = window.SLOWSCAPE_DEMO_MODE === true;

  function req(path, opts) {
    opts = opts || {};
    var headers = { "Content-Type": "application/json" };
    if (opts.headers) Object.keys(opts.headers).forEach(function (name) { headers[name] = opts.headers[name]; });
    var token = window.Auth && window.Auth.token && window.Auth.token();
    if (token) headers.Authorization = "Bearer " + token;
    var controller = opts.timeoutMs && window.AbortController ? new window.AbortController() : null;
    var timeout = controller ? setTimeout(function () { controller.abort(); }, opts.timeoutMs) : null;
    return fetch(API_BASE + path, {
      method: opts.method || "GET",
      headers: headers,
      body: opts.body ? JSON.stringify(opts.body) : undefined,
      signal: controller ? controller.signal : undefined,
      cache: opts.cache,
    }).then(function (r) {
      return r.json().then(function (d) {
        if (!r.ok || !d || d.code !== 0) {
          var e = new Error((d && d.message) || "请求失败");
          e.status = r.status; e.code = d && d.code; e.api = true;
          throw e;
        }
        return d;
      });
    }).finally(function () { if (timeout) clearTimeout(timeout); });
  }

  function mayUseMock(error) { return DEMO_MODE && error && !error.api; }

  function dataOf(d) { return d && d.code === 0 ? d.data : null; }
  function generationRequest(body) {
    var key = (window.crypto && window.crypto.randomUUID)
      ? window.crypto.randomUUID()
      : String(Date.now()) + "-" + Math.random().toString(36).slice(2);
    var opts = { method: "POST", body: body, headers: { "Idempotency-Key": key }, timeoutMs: 30000 };
    // A lost response may follow a successful submission; retry with the same key.
    return req("/generate", opts).catch(function (error) {
      if (error && error.api) throw error;
      return req("/generate", opts);
    });
  }
  function mockLib() { return window.MOCK ? window.MOCK.library : []; }
  function mockFeed() { return window.MOCK ? window.MOCK.feedAssets() : []; }
  function findMock(id) {
    if (!window.MOCK) return null;
    return mockFeed().concat(window.MOCK.library).find(function (a) { return a.video_id === id; }) || null;
  }

  // 预生成库；失败回退 MOCK.library
  function library(params) {
    params = params || {};
    var q = [];
    if (params.scene) q.push("scene=" + encodeURIComponent(params.scene));
    if (params.page) q.push("page=" + params.page);
    if (params.limit) q.push("limit=" + params.limit);
    var qs = q.length ? "?" + q.join("&") : "";
    return req("/library" + qs).then(function (d) {
      var data = dataOf(d);
      if (data && data.items) return data.items;
      if (DEMO_MODE) return mockLib();
      throw new Error("素材库数据格式不正确");
    }).catch(function (e) { if (mayUseMock(e)) return mockLib(); throw e; });
  }

  // 我的风景（生成历史）；失败回退 MOCK.feedAssets
  function feed() {
    var all = [], page = 1;
    function next() {
      return req("/feed?page=" + page + "&limit=100", { timeoutMs: 10000, cache: "no-store" }).then(function (d) {
        var data = dataOf(d);
        if (!data || !Array.isArray(data.items) || typeof data.has_more !== "boolean")
          throw new Error("生成历史数据格式不正确");
        all = all.concat(data.items);
        if (data.has_more) {
          if (!data.items.length) throw new Error("生成历史分页未推进");
          page++; return next();
        }
        var seen = {};
        return all.filter(function (a) { if (!a || !a.video_id || seen[a.video_id]) return false; seen[a.video_id] = true; return true; });
      });
    }
    return next().catch(function (e) { if (mayUseMock(e)) return mockFeed(); throw e; });
  }

  // 生成：后端返回 {task_id, status}，失败回退 MOCK.createGeneration
  function generate(body) {
    return generationRequest(body).then(function (d) {
      var data = dataOf(d);
      if (data && data.task_id) return { backend: true, task_id: data.task_id };
      throw new Error("no task_id");
    }).catch(function (e) {
      if (mayUseMock(e) && window.MOCK) {
        var t = window.MOCK.createGeneration(body);
        return { backend: false, task: t };
      }
      throw e;
    });
  }

  function getTask(id) {
    return req("/tasks/" + encodeURIComponent(id), { timeoutMs: 10000 }).then(function (d) { return dataOf(d); })
      .catch(function (e) { if (mayUseMock(e) && window.MOCK) return window.MOCK.getTask(id); throw e; });
  }

  function getVideo(id) {
    var publicPath = !(window.Auth && window.Auth.token && window.Auth.token()) ? "/library/" : "/";
    return req(publicPath + encodeURIComponent(id), { timeoutMs: 10000, cache: "no-store" }).then(function (d) {
      var v = dataOf(d); if (v) return v;
      if (DEMO_MODE) return findMock(id);
      throw new Error("视频数据格式不正确");
    }).catch(function (e) { if (mayUseMock(e)) return findMock(id); throw e; });
  }

  // 评论区（真实后端，需登录态带 token）
  function comments(videoId) {
    return req("/" + encodeURIComponent(videoId) + "/comments").then(function (d) {
      if (d && d.code === 0 && Array.isArray(d.data)) return d.data;
      return [];
    }).catch(function (e) { if (mayUseMock(e)) return []; throw e; });
  }
  function postComment(videoId, content) {
    var token = (window.Auth && window.Auth.token && window.Auth.token()) || "";
    return fetch(API_BASE + "/" + encodeURIComponent(videoId) + "/comments", {
      method: "POST",
      headers: { "Content-Type": "application/json", "Authorization": "Bearer " + token },
      body: JSON.stringify({ content: content })
    }).then(function (r) { return r.json(); });
  }

  // 场景预设词库；仅显式演示模式允许回退到本地数据。
  function mockPresets() { return window.MOCK ? window.MOCK.presets : []; }
  function getPresets() {
    return req("/presets").then(function (d) {
      var data = dataOf(d);
      if (data && Array.isArray(data.presets)) return { presets: data.presets };
      throw new Error("场景预设数据格式不正确");
    }).catch(function (e) { if (mayUseMock(e)) return { presets: mockPresets() }; throw e; });
  }
  function generationCapability() {
    return req("/generation-capability", { timeoutMs: 10000 }).then(function (d) {
      var data = dataOf(d);
      if (data && typeof data.available === "boolean") return data;
      throw new Error("生成服务状态数据格式不正确");
    }).catch(function (e) {
      if (mayUseMock(e)) return { available: true, demo: true };
      throw e;
    });
  }

  // 生成：后端返回 {task_id, status}（openapi GenerateAccept），失败回退 MOCK.createGeneration
  // 返回统一形态 { task_id, backend }，供 pages.js 订阅/轮询。
  function createGeneration(payload) {
    var account = window.Auth && window.Auth.currentUser ? window.Auth.currentUser() : null;
    var owner = account && account.id;
    return generationRequest(payload).then(function (d) {
      var data = dataOf(d);
      if (data && data.task_id) {
        var user = window.Auth && window.Auth.currentUser ? window.Auth.currentUser() : null;
        if (owner && (!user || user.id !== owner)) throw new Error("账号已切换，原账号的任务仍可从生成记录查询");
        if (window.Tasks) window.Tasks.track(data.task_id);
        return { task_id: data.task_id, backend: true };
      }
      throw new Error("no task_id");
    }).catch(function (e) {
      if (mayUseMock(e) && window.MOCK) {
        var t = window.MOCK.createGeneration(payload);
        return { task_id: t.task_id, backend: false };
      }
      throw e;
    });
  }

  // r2v 选图预览：POST /suggest-references，返回 AI 挑选的参考图 + 过渡 prompt
  function suggestReferences(prompt) {
    return req("/suggest-references", { method: "POST", body: { prompt: prompt || "" } }).then(function (d) {
      var data = dataOf(d);
      if (data) return data;
      return mockSuggest(prompt);
    }).catch(function (e) { if (mayUseMock(e)) return mockSuggest(prompt); throw e; });
  }
  function mockSuggest(prompt) {
    return { references: [], suggested_prompt: prompt || "", strategy: "mock", reason: "前端 mock 模式" };
  }

  function allPages(path) {
    var page = 1, items = [];
    function next() { return req(path + "?page=" + page + "&limit=100", { timeoutMs: 10000, cache: "no-store" }).then(function (d) {
      var data = dataOf(d);
      if (!data || !Array.isArray(data.items) || typeof data.has_more !== "boolean") throw new Error("列表格式不正确");
      items = items.concat(data.items);
      if (!data.has_more) return items;
      if (!data.items.length) throw new Error("分页未推进");
      page++; return next();
    }); }
    return next();
  }
  window.API = {
    tasks: function () { return allPages("/tasks"); },
    favorites: function () { return allPages("/favorites"); },
    setFavorite: function (id, enabled) { return req("/" + encodeURIComponent(id) + "/favorite", { method: enabled ? "PUT" : "DELETE", timeoutMs: 10000 }); },
    cancelTask: function (id) { return req("/tasks/" + encodeURIComponent(id), { method: "DELETE", timeoutMs: 10000 }); },
    deleteVideo: function (id) { return req("/" + encodeURIComponent(id), { method: "DELETE", timeoutMs: 10000 }); },
    renameVideo: function (id, title) { return req("/" + encodeURIComponent(id), { method: "PATCH", body: { title: title }, timeoutMs: 10000 }); },
    library: library, feed: feed, generate: generate,
    getTask: getTask, getVideo: getVideo,
    getPresets: getPresets, generationCapability: generationCapability, createGeneration: createGeneration,
    suggestReferences: suggestReferences,
    comments: comments, postComment: postComment,
    base: API_BASE,
  };
})();
