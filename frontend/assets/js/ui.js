/* =========================================================================
   慢境 · ui.js
   通用 UI 助手：Lucide 图标渲染（返回 DOM 节点）、元素创建、渐进视频加载、Toast、工具。
   本文件与 pages.js / app.js 的调用约定一致：UI.icon 返回节点、UI.el(tag,attrs,children)。
   ========================================================================= */
(function () {
  "use strict";

  // ---- Lucide 图标（统一 1.5 描边，尺寸 16/20/24，返回 DOM 节点） ----
  function icon(name, size) {
    size = size || 20;
    var wrap = document.createElement("span");
    wrap.className = "lucide icon-" + size;
    wrap.setAttribute("aria-hidden", "true");
    var svg = (window.LUCIDE && window.LUCIDE[name]) || (window.LUCIDE && window.LUCIDE.image) || "";
    wrap.innerHTML = svg;
    return wrap;
  }

  // ---- 轻量元素创建（DOM 节点，支持 attrs + children） ----
  function el(tag, attrs, children) {
    var n = document.createElement(tag);
    if (attrs) Object.keys(attrs).forEach(function (k) {
      if (k === "class") n.className = attrs[k];
      else if (k === "html") n.innerHTML = attrs[k];
      else if (k === "text") n.textContent = attrs[k];
      else if (k.slice(0, 2) === "on" && typeof attrs[k] === "function") n.addEventListener(k.slice(2), attrs[k]);
      else if (attrs[k] != null) n.setAttribute(k, attrs[k]);
    });
    if (children) (Array.isArray(children) ? children : [children]).forEach(function (c) {
      if (c == null) return;
      n.appendChild(typeof c === "string" ? document.createTextNode(c) : c);
    });
    return n;
  }

  function esc(s) {
    return String(s == null ? "" : s).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }

  var SCENE_LABEL = {
    rainy_forest: "雨后森林", dusk_coast: "黄昏海岸",
    snowy_pine: "飘雪松林", misty_wheat: "晨雾麦田", free: "自在风景",
    gradient: "渐变作品", ai_generated: "渐变作品"
  };
  function sceneLabel(s) { return SCENE_LABEL[s] || "风景"; }

  // 视频描述：优先用资产自带 description，否则按场景生成一句舒缓说明（含来源与时长）
  function describe(a) {
    if (a && a.description) return a.description;
    var scene = (a && a.scene_tags && a.scene_tags[0]) || "free";
    var poeticByScene = {
      rainy_forest: "雨后，水珠从叶尖滑落，光线被洗得柔和。",
      dusk_coast: "黄昏把海岸线染暖，浪很轻，时间被拉长。",
      snowy_pine: "雪落得很慢，松林安静得能听见自己的呼吸。",
      misty_wheat: "晨雾漫过麦田，风很轻，光线朦胧如未醒。",
      free: "一处自在的风景，随呼吸慢慢展开。",
      gradient: "色彩缓缓流动，像一段没有情节的梦。",
      ai_generated: "色彩缓缓流动，像一段没有情节的梦。"
    };
    var poetic = poeticByScene[scene] || "一段舒缓的风景，适合慢慢看。";
    var src = (a && a.source === "library") ? "官方舒缓库" : "你";
    var dur = (a && a.duration) ? a.duration : 12;
    return poetic + " 来自" + src + "，时长约 " + dur + " 秒。";
  }

  // 兜底清洗：去除含 ⬛ 替换字符的损坏标题；缺省时按 videoId 取一个稳定短码显示
  function cleanTitle(title, videoId) {
    var s = (title == null ? "" : String(title)).trim();
    if (s && s.indexOf('\uFFFD') < 0) return s;
    var tail = (videoId || "").replace(/-/g, "").slice(-4);
    return "AI 渐变风景" + (tail ? " #" + tail : "");
  }
  // 提取"主题分组"：跳过 provider 名标签，返回第一个真实的场景；若没有则返回 'gradient'（AI 视频之间互切）。
  var PROVIDER_NAMES = ["wan", "hailuo", "kling", "seedance"];
  function assetGroup(asset) {
    var tags = (asset && asset.scene_tags) || [];
    for (var i = 0; i < tags.length; i++) {
      if (PROVIDER_NAMES.indexOf(tags[i]) < 0 && SCENE_LABEL[tags[i]]) return tags[i];
    }
    return asset && asset.source === "library" ? "free" : "gradient";
  }

  // 后端任务只有 status（queued/processing/succeeded/failed），无 stage 词，做近似映射
  function statusToStage(s) { return s === "queued" ? "构图" : (s === "processing" ? "上色" : "完成"); }

  var mediaRefreshes = {};
  var lastMediaRefreshNotice = 0;
  function noticeMediaRefreshFailure() {
    if (Date.now() - lastMediaRefreshNotice < 60 * 1000) return;
    lastMediaRefreshNotice = Date.now();
    toast("视频地址刷新失败，请检查登录或稍后重试");
  }
  function signedMediaExpiry(url) {
    try {
      var params = new URL(url).searchParams;
      if (!params.get("X-Amz-Signature")) return 0;
      var issued = params.get("X-Amz-Date") || "";
      var seconds = Number(params.get("X-Amz-Expires"));
      if (!/^\d{8}T\d{6}Z$/.test(issued) || !Number.isFinite(seconds) || seconds <= 0) return 0;
      var start = Date.UTC(Number(issued.slice(0, 4)), Number(issued.slice(4, 6)) - 1,
        Number(issued.slice(6, 8)), Number(issued.slice(9, 11)), Number(issued.slice(11, 13)),
        Number(issued.slice(13, 15)));
      return start + seconds * 1000;
    } catch (e) { return 0; }
  }
  function signedMediaNeedsRefresh(asset) {
    var preview = signedMediaExpiry(asset && asset.preview);
    var master = signedMediaExpiry(asset && asset.master);
    var expiry = preview && master ? Math.min(preview, master) : preview || master;
    return !!expiry && Date.now() + 60 * 1000 >= expiry;
  }
  function ensureFreshMedia(asset, force) {
    if (!asset || !asset.video_id ||
        !(signedMediaExpiry(asset.preview) || signedMediaExpiry(asset.master)) ||
        (!force && !signedMediaNeedsRefresh(asset))) return Promise.resolve(asset);
    var id = asset.video_id;
    if (!mediaRefreshes[id]) {
      mediaRefreshes[id] = window.API.getVideo(id).then(function (fresh) {
        if (!fresh || fresh.video_id !== id || !fresh.preview || !fresh.master)
          throw new Error("视频播放地址刷新失败");
        if (window.MOCK && window.MOCK.pushGenerated) window.MOCK.pushGenerated(fresh);
        return fresh;
      }).finally(function () { delete mediaRefreshes[id]; });
    }
    return mediaRefreshes[id].then(function (fresh) {
      asset.preview = fresh.preview;
      asset.master = fresh.master;
      return asset;
    });
  }

  // ---- 渐进视频加载：poster(底图) → preview(360) → master(1080) 无感替换 ----
  // parent 需为定位容器；返回 { video, destroy }。
  function mountProgressiveVideo(parent, asset, opts) {
    opts = opts || {};
    parent.style.backgroundImage = asset.poster ? "url('" + asset.poster + "')" : "none";
    parent.classList.add("poster-host");

    var poster = el("div", { class: "poster", style: asset.poster ? "background-image:url('" + asset.poster + "')" : "" });
    var video = el("video", {
      muted: "", loop: opts.loop === false ? null : "",
      playsinline: "", preload: "auto",
      poster: asset.poster
    });
    if (opts.muted !== false) video.muted = true;
    if (opts.autoplay !== false) video.autoplay = true;

    parent.appendChild(poster);
    parent.appendChild(video);

    function reveal() { video.classList.add("ready"); }
    video.addEventListener("loadeddata", reveal);
    var upgradeTimer = null, probe = null, destroyed = false;
    var quality = "preview", recoveryAttempts = 0, lastRecoveryAt = 0;
    video.addEventListener("playing", function () { reveal(); recoveryAttempts = 0; });
    function playUrl(url) {
      if (destroyed || !url) return;
      video.src = url;
      if (opts.autoplay !== false) {
        var p = video.play(); if (p && p.catch) p.catch(function () {});
      }
    }
    function scheduleUpgrade() {
      if (upgradeTimer) clearTimeout(upgradeTimer);
      if (opts.upgrade === false || !asset.master || asset.master === asset.preview) return;
      upgradeTimer = setTimeout(function () {
        if (destroyed) return;
        try {
          var target = asset.master;
          probe = el("video", { muted: "", preload: "auto", src: target });
          probe.muted = true;
          probe.addEventListener("canplay", function () {
            if (destroyed || asset.master !== target) return;
            quality = "master";
            playUrl(target);
          });
          probe.load();
        } catch (e) {}
      }, 2600);
    }
    function startPreview() {
      if (destroyed) return;
      quality = "preview";
      playUrl(asset.preview);
      scheduleUpgrade();
    }
    video.addEventListener("error", function () {
      if (destroyed || recoveryAttempts > 0 || Date.now() - lastRecoveryAt < 30 * 1000 ||
          !(signedMediaExpiry(asset.preview) || signedMediaExpiry(asset.master))) return;
      recoveryAttempts++;
      lastRecoveryAt = Date.now();
      var failedUrl = video.getAttribute("src");
      ensureFreshMedia(asset, true).then(function () {
        if (destroyed) return;
        var updated = quality === "master" ? asset.master : asset.preview;
        if (updated && updated !== failedUrl) {
          playUrl(updated);
          if (quality === "preview") scheduleUpgrade();
        }
      }).catch(noticeMediaRefreshFailure);
    });
    if (signedMediaNeedsRefresh(asset))
      ensureFreshMedia(asset).then(startPreview).catch(noticeMediaRefreshFailure);
    else startPreview();

    function destroy() {
      destroyed = true;
      if (upgradeTimer) clearTimeout(upgradeTimer);
      try { video.pause(); video.removeAttribute("src"); video.load(); if (probe) { probe.removeAttribute("src"); probe.load(); } } catch (e) {}
      if (video.parentNode) video.parentNode.removeChild(video);
      if (poster.parentNode) poster.parentNode.removeChild(poster);
    }
    return { video: video, destroy: destroy };
  }

  // ---- 沉浸漫游：多个风景之间 cross-fade 渐变过渡（不硬切） ----
  function makeRoamLayer() {
    var layer = el("div", { class: "roam-layer" });
    var poster = el("div", { class: "poster" });
    var video = el("video", { muted: "", loop: "", playsinline: "", preload: "auto" });
    video.muted = true;
    video.addEventListener("loadeddata", function () { video.classList.add("ready"); });
    video.addEventListener("playing", function () { video.classList.add("ready"); });
    layer.appendChild(poster); layer.appendChild(video);
    return { layer: layer, poster: poster, video: video };
  }
  function mountRoaming(stage, list, startIndex, opts) {
    opts = opts || {};
    var interval = opts.interval || 15000;
    var onActive = opts.onActive || function () {};
    stage.classList.add("roam");
    var layers = [makeRoamLayer(), makeRoamLayer()];
    layers.forEach(function (L) { stage.appendChild(L.layer); });
    var fog = el("div", { class: "roam-fog" });
    stage.appendChild(fog);
    var cur = 0, idx = startIndex || 0;
    function releaseVideo(v) { if (!v) return; v.pause(); v.removeAttribute("src"); v.load(); }
    function releaseProbe(L) { if (L.probe) { releaseVideo(L.probe); L.probe = null; } }
    if (idx < 0 || idx >= list.length) idx = 0;
    var roamTimer = null, paused = false, destroyed = false;
    function clearRoam() { if (roamTimer) { clearTimeout(roamTimer); roamTimer = null; } }
    function playLayer(L, url) {
      if (destroyed || !url) return;
      L.video.src = url;
      if (!paused) { var pl = L.video.play(); if (pl && pl.catch) pl.catch(function () {}); }
    }
    function scheduleMaster(L, asset, token) {
      if (L.masterTimer) clearTimeout(L.masterTimer);
      if (!asset.master || asset.master === asset.preview) return;
      L.masterTimer = setTimeout(function () {
        if (destroyed || L.loadToken !== token) return;
        try {
          var target = asset.master;
          var probe = L.probe = el("video", { muted: "", preload: "auto", src: target });
          probe.muted = true;
          probe.addEventListener("canplay", function () {
            if (destroyed || L.loadToken !== token || L !== layers[cur] || paused || asset.master !== target) return;
            L.quality = "master";
            playLayer(L, target);
          });
          probe.load();
        } catch (e) {}
      }, 2600);
    }
    function loadInto(L, asset) {
      releaseProbe(L);
      var token = L.loadToken = (L.loadToken || 0) + 1;
      L.asset = asset;
      L.quality = "preview";
      L.recoveryAttempts = 0;
      L.lastRecoveryAt = 0;
      L.loading = true;
      L.poster.style.backgroundImage = asset.poster ? "url('" + asset.poster + "')" : "none";
      L.video.poster = asset.poster;
      L.video.classList.remove("ready");
      L.video.pause();
      L.video.removeAttribute("src");
      L.video.load();
      L.video.loop = true;
      if (L.masterTimer) clearTimeout(L.masterTimer);
      function start() {
        if (destroyed || L.loadToken !== token) return;
        L.loading = false;
        playLayer(L, asset.preview);
        scheduleMaster(L, asset, token);
      }
      if (signedMediaNeedsRefresh(asset))
        ensureFreshMedia(asset).then(start).catch(function () {
          L.loading = false;
          noticeMediaRefreshFailure();
        });
      else start();
    }
    layers.forEach(function (L) {
      L.video.addEventListener("playing", function () { L.recoveryAttempts = 0; });
      L.video.addEventListener("error", function () {
        if (destroyed || L.loading || !L.asset || L.recoveryAttempts > 0 ||
            !(signedMediaExpiry(L.asset.preview) || signedMediaExpiry(L.asset.master)) ||
            Date.now() - (L.lastRecoveryAt || 0) < 30 * 1000) return;
        L.recoveryAttempts++;
        L.lastRecoveryAt = Date.now();
        var asset = L.asset, token = L.loadToken, failedUrl = L.video.getAttribute("src");
        ensureFreshMedia(asset, true).then(function () {
          if (destroyed || L.loadToken !== token) return;
          var updated = L.quality === "master" ? asset.master : asset.preview;
          if (updated && updated !== failedUrl) {
            playLayer(L, updated);
            if (L.quality === "preview") scheduleMaster(L, asset, token);
          }
        }).catch(noticeMediaRefreshFailure);
      });
    });
    function activate(targetIdx) {
      var nextIdx = ((targetIdx % list.length) + list.length) % list.length;
      if (nextIdx === idx) return;
      var curL = layers[cur], nextL = layers[1 - cur];
      loadInto(nextL, list[nextIdx]);
      // 触发柔雾过渡动画（先移除再强制重排，确保每次切换都重新播放）
      stage.classList.remove("is-transitioning");
      void stage.offsetWidth;
      stage.classList.add("is-transitioning");
      nextL.layer.classList.add("is-active");
      curL.layer.classList.remove("is-active");
      curL.video.pause();
      if (curL.masterTimer) clearTimeout(curL.masterTimer);
      releaseProbe(curL);
      cur = 1 - cur; idx = nextIdx;
      onActive(list[idx]);
      if (!paused) scheduleNext();
    }
    var automatic = !opts.noAuto;
    function scheduleNext() { clearRoam(); if (automatic && !paused && list.length > 1) roamTimer = setTimeout(function () { activate(idx + 1); }, interval); }
    loadInto(layers[cur], list[idx]);
    layers[cur].layer.classList.add("is-active");
    onActive(list[idx]);
    if (!opts.noAuto) scheduleNext();
    return {
      setInterval: function (milliseconds) { automatic = milliseconds > 0; interval = milliseconds || interval; clearRoam(); if (automatic && !paused) scheduleNext(); },
      next: function () { activate(idx + 1); },
      prev: function () { activate(idx - 1); },
      pauseRoam: function () { paused = true; clearRoam(); },
      resumeRoam: function () { if (paused) { paused = false; scheduleNext(); } },
      getActive: function () { return layers[cur].video; },
      getActiveAsset: function () { return list[idx]; },
      destroy: function () {
        destroyed = true;
        clearRoam();
        stage.classList.remove("is-transitioning");
        layers.forEach(function (L) {
          L.loadToken++;
          if (L.masterTimer) clearTimeout(L.masterTimer);
          try { releaseVideo(L.video); releaseProbe(L); } catch (e) {}
          if (L.layer.parentNode) L.layer.parentNode.removeChild(L.layer);
        });
        if (fog.parentNode) fog.parentNode.removeChild(fog);
        stage.classList.remove("roam");
      }
    };
  }

  // ---- 控制按钮（沉浸页/通用） ----
  var CTRL_LABELS = { pause:"暂停", play:"播放", heart:"收藏风景", download:"下载视频", maximize:"切换全屏", "chevron-left":"上一片风景", "chevron-right":"下一片风景", "message-circle":"打开耳语" };
  function ctrlButton(name, onClick, on, cls) {
    var b = el("button", { class: "ctrl" + (on ? " is-on" : "") + (cls ? " " + cls : ""), type: "button", "aria-label": CTRL_LABELS[name] || name, "aria-pressed": name === "heart" ? String(!!on) : null }, icon(name, 24));
    b.addEventListener("click", onClick);
    return b;
  }
  function setBtnIcon(b, name) { b.setAttribute("aria-label", CTRL_LABELS[name] || name); b.innerHTML = ""; b.appendChild(icon(name, 24)); }

  // ---- Toast ----
  var toastEl = null, toastTimer = null;
  function toast(msg) {
    if (!toastEl) { toastEl = el("div", { class: "toast", id: "toast", role: "status", "aria-live": "polite" }); document.body.appendChild(toastEl); }
    toastEl.textContent = msg;
    toastEl.classList.add("show");
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { toastEl.classList.remove("show"); }, 2600);
  }

  function releaseCards(root) { if(!root || !root.querySelectorAll)return; root.querySelectorAll(".card").forEach(function(card){if(card._releaseMedia)card._releaseMedia();}); }

  // ---- 视频卡（首页长卷 / 风景册 共用） ----
  // 长卷比例节奏：16:9 → 4:3 → 16:10 → 16:9 → 3:4 → 4:3 循环，靠真实比例差营造错落
  function ratioClassForIndex(i) {
    var pat = ["", " ratio-43", " ratio-1610", "", " ratio-34", " ratio-43"];
    return pat[i % pat.length];
  }
  function buildCard(a, fresh, i) {
    var cls = "card enter" + (fresh ? " is-new" : "") + (i >= 0 ? ratioClassForIndex(i) : "");
    var card = el("article", { class: cls, "data-id": a.video_id, role: "button", tabindex: "0", "aria-label": a.title });
    if (fresh) card.appendChild(el("span", { class: "badge-new", text: "新" }));
    var posterOk = !!(a.poster && /^https?:/.test(String(a.poster)));
    var thumb = el("div", { class: "thumb" + (posterOk ? "" : " thumb--empty") });
    var generatedFrame = a.source && a.source !== "library" && a.source !== "mock" && a.source !== "generated";
    if (posterOk && !generatedFrame) thumb.style.backgroundImage = "url('" + a.poster + "')";
    if (generatedFrame && a.preview) {
      var frame = el("video", { class: "frame-poster", muted: "", playsinline: "", preload: "metadata", "aria-hidden": "true" });
      frame.muted = true;
      var started = false;
      function loadFrame() {
        if(started) return; started=true;
        ensureFreshMedia(a).then(function(){if(card.isConnected === false)return;frame.src=a.preview;frame.load();}).catch(function(){thumb.classList.add("thumb--empty");});
      }
      frame.addEventListener("loadedmetadata",function(){if(Number.isFinite(frame.duration) && frame.duration>0)frame.currentTime=Math.min(0.01,frame.duration/2);});
      frame.addEventListener("loadeddata",function(){frame.pause();});
      thumb.appendChild(frame);
      if(window.IntersectionObserver){
        var observer=new window.IntersectionObserver(function(entries){entries.forEach(function(entry){if(entry.isIntersecting){observer.disconnect();loadFrame();}});});
        observer.observe(card);
        card._releaseMedia=function(){observer.disconnect();frame.pause();frame.removeAttribute("src");frame.load();};
      } else { loadFrame(); card._releaseMedia=function(){frame.pause();frame.removeAttribute("src");frame.load();}; }
    }
    thumb.appendChild(el("div", { class: "play" }, icon("play", 20)));
    card.appendChild(thumb);
    card.appendChild(el("div", { class: "meta" }, [
      el("span", { class: "title", text: cleanTitle(a.title, a.video_id) }),
      el("span", { class: "tag", text: sceneLabel(assetGroup(a)) })
    ]));
    function go() { if (window.App) window.App.navigate("#/watch/" + a.video_id); }
    card.addEventListener("click", go);
    card.addEventListener("keydown", function (e) { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); go(); } });

    // hover 延时起播 preview：慢半拍（550ms）才动，移出即收回；触屏与 reduced-motion 不启用
    var canHover = window.matchMedia && window.matchMedia("(hover: hover)").matches;
    var reduced = window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    if (canHover && !reduced && a.preview && /^https?:/.test(String(a.preview))) {
      var hoverTimer = null, hoverVideo = null;
      var releaseCover = card._releaseMedia;
      card._releaseMedia = function () { if (releaseCover) releaseCover(); if (hoverTimer) clearTimeout(hoverTimer); if (hoverVideo) { hoverVideo.pause(); hoverVideo.removeAttribute("src"); hoverVideo.load(); } };
      card.addEventListener("mouseenter", function () {
        hoverTimer = setTimeout(function () {
          if (hoverVideo) return;
          hoverVideo = el("video", { class: "hover-play", muted: "", loop: "", playsinline: "", preload: "auto", src: a.preview });
          hoverVideo.muted = true;
          hoverVideo.addEventListener("playing", function () { if (hoverVideo) hoverVideo.classList.add("ready"); });
          thumb.appendChild(hoverVideo);
          var p = hoverVideo.play(); if (p && p.catch) p.catch(function () {});
        }, 550);
      });
      card.addEventListener("mouseleave", function () {
        if (hoverTimer) { clearTimeout(hoverTimer); hoverTimer = null; }
        if (hoverVideo) { try { hoverVideo.pause(); } catch (e) {} if (hoverVideo.parentNode) hoverVideo.parentNode.removeChild(hoverVideo); hoverVideo = null; }
      });
    }
    return card;
  }

  // ---- 4-7-8 呼吸节律控制器（吸 4s / 屏 7s / 呼 8s，共 19s 循环） ----
  function makePacer(orb, phaseEl, countEl) {
    var phases = [{ name: "吸气", dur: 4000, from: 0.82, to: 1.14 }, { name: "屏息", dur: 7000, from: 1.14, to: 1.14 }, { name: "呼气", dur: 8000, from: 1.14, to: 0.82 }];
    var idx = 0, timer = null, cd = null, running = false;
    var reduced = window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    function step() {
      var p = phases[idx];
      phaseEl.textContent = p.name;
      if (!reduced) { orb.style.transition = "transform " + p.dur + "ms linear"; orb.style.transform = "scale(" + p.to + ")"; }
      var remaining = Math.ceil(p.dur / 1000);
      countEl.textContent = remaining;
      cd = setInterval(function () { remaining--; if (remaining >= 0) countEl.textContent = remaining; }, 1000);
      timer = setTimeout(function () { if (cd) clearInterval(cd); idx = (idx + 1) % phases.length; step(); }, p.dur);
    }
    return {
      start: function () { if (running) return; running = true; if (reduced) { phaseEl.textContent = "随它呼吸"; return; } step(); },
      stop: function () { running = false; if (timer) clearTimeout(timer); if (cd) clearInterval(cd); }
    };
  }

  // 参考风景选择器：从库勾选最多 max 片，作为可灵生成的参考素材（poster URL）
  function refPicker(opts) {
    opts = opts || {};
    var max = opts.max || 2;
    var lib = (opts.library || window.MOCK.library || []).slice();
    var selected = [], cardsByUrl = {};
    var grid = el('div', { class: 'ref-grid' });
    function renderCards() {
      grid.innerHTML = '';
      cardsByUrl = {};
      lib.forEach(function (a) {
        var card = el('button', { class: 'ref-card', type: 'button', 'aria-label': a.title }, [
          el('div', { class: 'ref-thumb', style: 'background-image:url(\'' + a.poster + '\')' }),
          el('span', { class: 'ref-name', text: cleanTitle(a.title, a.video_id) })
        ]);
        card.addEventListener('click', function () {
          var i = selected.indexOf(a.poster);
          if (i >= 0) { selected.splice(i, 1); card.classList.remove('on'); return; }
          if (selected.length >= max) {
            var first = selected.shift(), firstCard = cardsByUrl[first];
            if (firstCard) firstCard.classList.remove('on');
          }
          selected.push(a.poster);
          card.classList.add('on');
        });
        cardsByUrl[a.poster] = card;
        if (selected.indexOf(a.poster) >= 0) card.classList.add('on');
        grid.appendChild(card);
      });
    }
    renderCards();
    return {
      el: grid,
      get: function () { return selected.slice(); },
      set: function (posters) {
        selected.forEach(function (p) { var c = cardsByUrl[p]; if (c) c.classList.remove('on'); });
        selected = (posters || []).filter(function (p, i, all) {
          return !!cardsByUrl[p] && all.indexOf(p) === i;
        }).slice(0, max);
        selected.forEach(function (p) { cardsByUrl[p].classList.add('on'); });
      },
      setLibrary: function (items) {
        var previous = selected.slice();
        lib = (items || []).slice();
        selected = previous.filter(function (p) { return lib.some(function (a) { return a.poster === p; }); });
        renderCards();
      },
      fallback: function () { return lib.slice(0, max).map(function (x) { return x.poster; }); }
    };
  }

  window.UI = {
    icon: icon, el: el, esc: esc, sceneLabel: sceneLabel, describe: describe,
    cleanTitle: cleanTitle, assetGroup: assetGroup,
    signedMediaNeedsRefresh: signedMediaNeedsRefresh, ensureFreshMedia: ensureFreshMedia,
    mountProgressiveVideo: mountProgressiveVideo, mountRoaming: mountRoaming,
    ctrlButton: ctrlButton, setBtnIcon: setBtnIcon, toast: toast,
    releaseCards: releaseCards, buildCard: buildCard, makePacer: makePacer, statusToStage: statusToStage, refPicker: refPicker
  };
})();
