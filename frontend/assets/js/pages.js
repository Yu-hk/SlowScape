/* =========================================================================
   慢境 · pages.js
   四个页面：home（舒缓视频流）/ generate（安静生成）/ watch（沉浸播放+呼吸引导）/ mine（风景库）
   全部使用 Lucide 图标 + Token 颜色，无 emoji、无裸 hex。
   ========================================================================= */
(function () {
  "use strict";
  var UI = window.UI, MOCK = window.MOCK, API = window.API;
  // 拉后端 /feed 并入 MOCK，同时清掉"后端没有"的孤儿（防旧会话留下的空卡）。
  function syncBackendFeed() {
    if (window.Auth && !window.Auth.isLoggedIn()) return Promise.resolve([]);
    var accountKey = MOCK.userKey("feed");
    return API.feed().then(function (items) {
      if (!accountKey || accountKey !== MOCK.userKey("feed")) return [];
      var backendIds = {};
      (items || []).forEach(function (a) { backendIds[a.video_id] = a; });
      try { MOCK.removeStaleFeed && MOCK.removeStaleFeed(backendIds); } catch (e) {}
      (items || []).slice().reverse().forEach(function (a) { try { MOCK.pushGenerated(a); } catch (e) {} });
      return items || [];
    }).catch(function () { UI.toast("生成历史暂时无法同步，已保留本地内容"); return []; });
  }
  function syncBackendFavorites() {
    if (!(window.Auth && window.Auth.isLoggedIn()) || !API.favorites) return Promise.resolve();
    var key = MOCK.userKey("favorites");
    var migratedKey=MOCK.userKey("favorites-cloud-migrated");
    var migrate=Promise.resolve();
    if(localStorage.getItem(migratedKey)!=="1") {
      var local=MOCK.favoriteAssets();
      migrate=Promise.all(local.map(function(a){
        if(key!==MOCK.userKey("favorites"))throw new Error("账号已切换");
        return API.setFavorite(a.video_id,true).catch(function(error){if(error.status===404)return;throw error;});
      })).then(function(){if(key===MOCK.userKey("favorites"))localStorage.setItem(migratedKey,"1");});
    }
    return migrate.then(function(){return API.favorites();}).then(function (items) { if (key === MOCK.userKey("favorites")) MOCK.replaceFavorites(items); });
  }
  function saveFavorite(asset, button) {
    if (!(window.Auth && window.Auth.isLoggedIn())) { window.App.requireLogin(location.hash); return; }
    if (button) button.disabled = true;
    var enabled = !MOCK.isFavorite(asset.video_id), key = MOCK.userKey("favorites");
    var request = window.SLOWSCAPE_DEMO_MODE === true ? Promise.resolve() : API.setFavorite(asset.video_id, enabled);
    request.then(function () {
      if (key !== MOCK.userKey("favorites")) return;
      if (MOCK.isFavorite(asset.video_id) !== enabled) MOCK.toggleFavorite(asset);
      if (button && (!button.getAttribute || button.getAttribute("data-video-id") === asset.video_id)) { button.classList.toggle("fav-on", enabled); button.setAttribute("aria-pressed",String(enabled)); }
      UI.toast(enabled ? "已同步到风景册" : "已移出收藏");
    }).catch(function (error) { UI.toast(error.message || "收藏同步失败，请重试"); })
      .finally(function () { if (button) button.disabled = false; });
  }
  // 后端素材库缓存：后端可达时以后端库为准（否则回退 MOCK.library），feed 置前。
  var backendLibrary = [];
  function syncBackendLibrary() {
    return API.library({ page: 1, limit: 100 }).then(function (items) {
      backendLibrary = Array.isArray(items) ? items : [];
      return backendLibrary;
    }).catch(function () { return []; });
  }
  // 合成显示列表：后端库（有则用）/ MOCK 库 + feed，去重；近期生成置前。
  function unionLibraryFeed() {
    var lib = backendLibrary.length ? backendLibrary : MOCK.library;
    var items = lib.slice();
    MOCK.feedAssets().forEach(function (a) {
      if (!items.some(function (x) { return x.video_id === a.video_id; })) items.unshift(a);
    });
    return items;
  }
  // ============================================================
  // 首页 / 舒缓视频流
  // ============================================================
  window.Pages = window.Pages || {};

  // 客户端分页：每页 step 条。有存量时给"再往下走一段"，走完了给"停一停"页脚。
  function paginate(host, getAll, opts) {
    opts = opts || {};
    var step = opts.step || 9;
    var shown = step;
    var moreBtn = null, restEl = null;
    function clearFoot() {
      if (moreBtn && moreBtn.parentNode) moreBtn.parentNode.removeChild(moreBtn);
      moreBtn = null;
      if (restEl && restEl.parentNode) restEl.parentNode.removeChild(restEl);
      restEl = null;
    }
    function render() {
      var all = getAll() || [];
      shown = Math.min(all.length, Math.max(step, shown));
      if(UI.releaseCards) UI.releaseCards(host);
      host.innerHTML = "";
      for (var idx = 0; idx < shown && idx < all.length; idx++) {
        host.appendChild(UI.buildCard(all[idx], !!opts.generated, idx));
      }
      clearFoot();
      if (!host.parentNode) return all;
      if (shown < all.length) {
        moreBtn = UI.el("button", { class: "btn btn-ghost load-more", type: "button", text: "再往下走一段 · 还有 " + (all.length - shown) + " 片" });
        moreBtn.addEventListener("click", function () { shown += step; render(); });
        host.parentNode.appendChild(moreBtn);
      } else if (all.length > 0) {
        restEl = UI.el("div", { class: "rest" }, [
          UI.el("span", { class: "rest-dot" }),
          UI.el("span", { text: "走到这里，就停一停" })
        ]);
        host.parentNode.appendChild(restEl);
      }
      return all;
    }
    return { render: render };
  }

  // ---- 慢时间：四时系统（晨 5-11 / 午 11-17 / 暮 17-20 / 夜 20-5） ----
  var PHASES = {
    morning: { key: "晨", greet: "晨安，雾还没散。" },
    noon:    { key: "午", greet: "午安，光正好。" },
    dusk:    { key: "暮", greet: "天快黑了，浪还慢着。" },
    night:   { key: "夜", greet: "夜安，星星替你值勤。" }
  };
  function phaseNow() {
    var h = new Date().getHours();
    if (h >= 5 && h < 11) return "morning";
    if (h >= 11 && h < 17) return "noon";
    if (h >= 17 && h < 20) return "dusk";
    return "night";
  }

  window.Pages.home = function (view) {
    view.innerHTML = "";
    var disposed = false, homeLoaded = window.SLOWSCAPE_DEMO_MODE === true, homeFeed = [];
    function homeItems() {
      if (window.SLOWSCAPE_DEMO_MODE === true) return unionLibraryFeed();
      if (!homeLoaded) return [];
      var items = backendLibrary.slice();
      homeFeed.slice().reverse().forEach(function (a) {
        if (!items.some(function (x) { return x.video_id === a.video_id; })) items.unshift(a);
      });
      return items;
    }
    var phase = phaseNow();
    var root = UI.el("div", { class: "home", "data-phase": phase });

    // 大地背景：与登录极光、详情深海拼成"天·地·海"世界轴；纯自然本地图，缓慢轮播
    var LAND_IMG = [
      "/assets/img/land/land-1.jpg",
      "/assets/img/land/land-2.jpg",
      "/assets/img/land/land-3.jpg",
    ];
    var bg = UI.el("div", { class: "home-bg" });
    var landSlides = LAND_IMG.map(function (url, i) {
      var s = UI.el("div", { class: "slide", style: "background-image:url('" + url + "')" + (i === 0 ? ";opacity:1" : "") });
      bg.appendChild(s);
      return s;
    });
    var landCur = 0;
    var landTimer = setInterval(function () {
      landSlides[landCur].style.opacity = "0";
      landCur = (landCur + 1) % landSlides.length;
      landSlides[landCur].style.opacity = "1";
    }, 8000);
    root.appendChild(bg);

    // ---- 此刻舞台：全屏慢视频 + 四时问候 + 呼吸条（吸 4s · 屏 7s · 呼 8s） ----
    var featured = homeItems()[0] || null;
    var stage = UI.el("section", { class: "stage", role: "button", tabindex: "0", "aria-label": "进入沉浸观看",
      "aria-busy": featured ? "false" : "true", "aria-disabled": featured ? "false" : "true" });
    stage.appendChild(UI.el("div", { class: "scrim" }));
    stage.appendChild(UI.el("div", { class: "stage-greet" }, [
      UI.el("div", { class: "eyebrow", text: PHASES[phase].key + " · 此刻" }),
      UI.el("h1", { text: PHASES[phase].greet }),
      UI.el("p", { class: "stage-meta", text: featured ? (featured.title || UI.sceneLabel(UI.assetGroup(featured))) + " · " + (featured.source === "library" ? "官方库" : "我的生成") + " · 约 " + (featured.duration || 12) + " 秒" : "风景正在抵达…" })
    ]));
    var breathText = UI.el("span", { class: "phase-text", text: "吸 · 4" });
    stage.appendChild(UI.el("div", { class: "stage-breath" }, [
      UI.el("div", { class: "bar" }, UI.el("i")),
      breathText
    ]));
    root.appendChild(stage);
    view.appendChild(root);
    var stageVideo = featured ? UI.mountProgressiveVideo(stage, featured, { upgrade: true }) : null;
    function setFeatured(asset) {
      if (stageVideo) stageVideo.destroy();
      featured = asset;
      stage.setAttribute("aria-busy", "false");
      stage.setAttribute("aria-disabled", asset ? "false" : "true");
      stage.querySelector(".stage-meta").textContent = asset
        ? (asset.title || UI.sceneLabel(UI.assetGroup(asset))) + " · " + (asset.source === "library" ? "官方库" : "我的生成") + " · 约 " + (asset.duration || 12) + " 秒"
        : "暂无可播放的风景";
      stageVideo = asset ? UI.mountProgressiveVideo(stage, asset, { upgrade: true }) : null;
    }
    function goStage() { if (featured) window.App.navigate("#/watch/" + featured.video_id); }
    stage.addEventListener("click", goStage);
    stage.addEventListener("keydown", function (e) { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); goStage(); } });

    // 呼吸条文字与 CSS 19s 填充动画同频（吸 4s · 屏 7s · 呼 8s）
    var BREATH = [{ n: "吸", d: 4000 }, { n: "屏", d: 7000 }, { n: "呼", d: 8000 }];
    var bIdx = 0, bTimer = null, bCount = null;
    var reducedMotion = window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    function bStep() {
      var p = BREATH[bIdx], remain = Math.ceil(p.d / 1000);
      breathText.textContent = p.n + " · " + remain;
      bCount = setInterval(function () { remain--; if (remain > 0) breathText.textContent = p.n + " · " + remain; }, 1000);
      bTimer = setTimeout(function () { clearInterval(bCount); bIdx = (bIdx + 1) % BREATH.length; bStep(); }, p.d);
    }
    if (reducedMotion) breathText.textContent = "随它呼吸"; else bStep();

    // ---- 风向 + 风景长卷 ----
    var sec = UI.el("section", { class: "section container" });
      sec.appendChild(UI.el("div", { class: "section-head" }, [
        UI.el("div", {}, [
          UI.el("h2", { class: "section-title", text: "风景长卷" }),
          UI.el("div", { class: "section-sub", text: "随呼吸缓缓展开" })
        ]),
        UI.el("a", { class: "btn btn-ghost", href: "#/generate" }, [UI.icon("plus", 20), document.createTextNode("种一片")])
      ]));
    // —— 风向：按后端 scene_tags 维度聚合，一缕风把你带到某片风景 ——
    var sceneFilter = "all";
    var sceneOrder = ["rainy_forest", "dusk_coast", "snowy_pine", "misty_wheat", "free", "gradient"];
    function normScene(k) { return k === "ai_generated" ? "gradient" : k; }
    var winds = UI.el("div", { class: "winds" }, [
      UI.el("span", { class: "winds-label" }, [UI.icon("wind", 16), document.createTextNode("风向")])
    ]);
    var chips = UI.el("div", { class: "chips" });
    winds.appendChild(chips);
    function buildChips() {
      var present = {};
      homeItems().forEach(function (a) { present[normScene(UI.assetGroup(a))] = true; });
      var keys = sceneOrder.filter(function (k) { return present[k]; });
      chips.innerHTML = "";
      ["all"].concat(keys).forEach(function (key) {
        var label = key === "all" ? "全部" : UI.sceneLabel(key);
        var chip = UI.el("button", { class: "chip" + (key === sceneFilter ? " selected" : ""), type: "button", "data-scene": key, text: label });
        chip.addEventListener("click", function () {
          sceneFilter = key;
          Array.prototype.forEach.call(chips.children, function (c) { c.classList.toggle("selected", c.getAttribute("data-scene") === key); });
          pager.render();
        });
        chips.appendChild(chip);
      });
    }
    buildChips();
    sec.appendChild(winds);
    var grid = UI.el("div", { class: "scroll" });
    function filteredFeed() {
      var list = homeItems();
      return sceneFilter === "all" ? list : list.filter(function (a) { return normScene(UI.assetGroup(a)) === sceneFilter; });
    }
    var pager = paginate(grid, filteredFeed, { step: 9 });
    sec.appendChild(grid);
    pager.render();
      root.appendChild(sec);
      // 生成完成 · 顶部轻柔滑入新卡
      var unsub = MOCK.onAnyTask(function (t) {
        if (t && !t._initialSnapshot && t.status === "succeeded" && t.asset) {
          if (!homeFeed.some(function (a) { return a.video_id === t.asset.video_id; })) homeFeed.unshift(t.asset);
          if (sceneFilter !== "all" && UI.assetGroup(t.asset) !== sceneFilter) return;
          if (grid.querySelector('[data-id="' + t.asset.video_id + '"]')) return;
          var c = UI.buildCard(t.asset, true, -1);
          grid.insertBefore(c, grid.firstChild);
          c.classList.remove("enter"); void c.offsetWidth; c.classList.add("enter");
          UI.toast("一片新的风景长好了");
        }
      });
      // 首次加载从后端拉真实素材库 + 生成历史，结束后用最新列表重绘长卷。
      Promise.all([syncBackendFeed(), syncBackendLibrary()]).then(function (results) {
        if (disposed) return;
        homeFeed = results[0] || [];
        homeLoaded = true;
        buildChips(); pager.render();
        setFeatured(homeItems()[0] || null);
      });
      return function () {
        disposed = true;
        unsub(); clearInterval(landTimer);
        if (bTimer) clearTimeout(bTimer);
        if (bCount) clearInterval(bCount);
        if (stageVideo && stageVideo.destroy) stageVideo.destroy();
      };
    };

  // ============================================================
  // 生成输入页 / 安静表单 + 呼吸进度
  // ============================================================
  window.Pages = window.Pages || {};
  window.Pages.generate = function (view) {
    view.innerHTML = "";
    var cleanups = [];
    var disposed = false;
    var wrap = UI.el("div", { class: "quiet container" });
    var form = UI.el("form", { class: "form" });
    var lead = UI.el("div", { class: "lead" }, [
      UI.el("h2", { text: "想种一片什么样的风景？" }),
      UI.el("p", { text: "描述得越具体，它越像你心里那片安静。" })
    ]);
    var ta = UI.el("textarea", {
      class: "field", rows: "4", maxlength: "200",
      placeholder: "例如：被薄雾覆盖的针叶林，风很轻", "aria-label": "描述你想看到的景色"
    });
    var row = UI.el("div", { class: "row" }, [
      UI.el("span", { class: "label", text: "或，从一粒种子开始" }),
      UI.el("span", { class: "t-muted t-mono", id: "charcount", text: "0 / 200" })
    ]);
    var chips = UI.el("div", { class: "chips", id: "chips" });
    var submitZone = UI.el("div", { class: "submit-zone" });
    var btn = UI.el("button", { class: "btn btn-primary", type: "submit", disabled: "" }, [UI.icon("plus", 20), document.createTextNode("种下这片风景")]);
    var capabilityStatus = UI.el("div", { class: "capability-status", role: "status", text: "正在确认生成服务状态…" });
    var retryCapability = UI.el("button", { class: "btn btn-ghost btn-sm capability-retry", type: "button", text: "重新检查生成服务" });
    retryCapability.style.display = "none";
    var submitError = UI.el("div", { class: "form-error", role: "alert" });
    var aiBtnLabel = document.createTextNode("AI 帮我挑参考图");
    var aiBtn = UI.el("button", { class: "btn btn-ghost", type: "button" }, [UI.icon("image", 20), aiBtnLabel]);
    aiBtn.disabled = true;
    submitZone.appendChild(btn); submitZone.appendChild(aiBtn);
    var suggestCard = UI.el("div", { class: "suggest-card", style: "display:none" });
    form.appendChild(ta); form.appendChild(row); form.appendChild(chips);
    var rp = UI.refPicker({ max: 2, library: [] });
    form.appendChild(rp.el); form.appendChild(submitZone); form.appendChild(capabilityStatus);
    form.appendChild(retryCapability); form.appendChild(submitError); form.appendChild(suggestCard);

    var doneZone = UI.el("div", { class: "generate-done" });
    wrap.appendChild(lead); wrap.appendChild(UI.el("div", { class: "seed-card" }, [form])); wrap.appendChild(doneZone);
    view.appendChild(wrap);

    API.getPresets().then(function (res) {
      (res.presets || []).forEach(function (p) {
        var c = UI.el("button", { class: "chip", type: "button", "data-prompt": p.prompt }, [UI.icon("wind", 16), document.createTextNode(p.name)]);
        c.addEventListener("click", function () {
          ta.value = p.prompt; syncCount();
          chips.querySelectorAll(".chip").forEach(function (x) { x.classList.remove("selected"); });
          c.classList.add("selected"); syncBtn();
        });
        chips.appendChild(c);
      });
    }).catch(function () {
      UI.toast("场景预设暂时不可用，可以手动输入描述");
    });

    function syncCount() { var n = (ta.value || "").length; var cc = document.getElementById("charcount"); if (cc) cc.textContent = n + " / 200"; }
    var submitting = false, libraryReady = false, providerReady = false;
    function syncBtn() { btn.disabled = submitting || !libraryReady || !providerReady || !(ta.value || "").trim(); }
    function checkCapability() {
      providerReady = false;
      capabilityStatus.textContent = "正在确认生成服务状态…";
      retryCapability.style.display = "none";
      syncBtn();
      API.generationCapability().then(function (result) {
        if (disposed) return;
        providerReady = result.available === true;
        capabilityStatus.textContent = providerReady ? (result.demo ? "本地演示生成：结果是素材占位，不会调用真实生成服务。" : "") : "当前未配置视频生成服务，暂时无法提交。";
        retryCapability.style.display = providerReady ? "none" : "";
        syncBtn();
      }).catch(function () {
        if (disposed) return;
        capabilityStatus.textContent = "暂时无法确认生成服务状态，请重试。";
        retryCapability.style.display = "";
        syncBtn();
      });
    }
    retryCapability.addEventListener("click", checkCapability);
    checkCapability();
    API.library({ page: 1, limit: 100 }).then(function (items) {
      if (disposed) return;
      rp.setLibrary(items);
      libraryReady = items.length > 0;
      aiBtn.disabled = !libraryReady;
      if (!libraryReady) submitError.textContent = "参考图库暂无素材，暂时无法生成";
      syncBtn();
    }).catch(function () {
      if (disposed) return;
      submitError.textContent = "参考图库暂时不可用，请稍后再试";
      syncBtn();
    });
    ta.addEventListener("input", function () { syncCount(); syncBtn(); if (ta.value.trim()) chips.querySelectorAll(".chip").forEach(function (x) { x.classList.remove("selected"); }); });
    form.addEventListener("submit", function (e) { e.preventDefault(); var prompt = (ta.value || "").trim(); if (!prompt || !libraryReady || !providerReady) return; startGenerate(prompt); });

    aiBtn.addEventListener("click", function () {
      var p = (ta.value || "").trim();
      if (!p) { UI.toast("先描述一下你想看的风景"); ta.focus(); return; }
      aiBtn.disabled = true; var saved = aiBtnLabel.textContent; aiBtnLabel.textContent = "AI 挑选中…";
      API.suggestReferences(p).then(function (d) {
        var refs = (d && d.references) || [];
        if (!refs.length) { UI.toast("暂时挑不出参考图，你手动选也行"); return; }
        rp.set(refs);
        renderSuggestCard(d);
      }).catch(function () {
        UI.toast("选图接口暂时不可用，你手动选也行");
      }).finally(function () { aiBtn.disabled = false; aiBtnLabel.textContent = saved; });
    });

    function renderSuggestCard(d) {
      var refs = d.references || [];
      suggestCard.innerHTML = "";
      var head = UI.el("div", { class: "suggest-card__head" }, [
        UI.icon("image", 18),
        UI.el("span", { text: "AI 为你挑好了参考图" }),
        UI.el("span", { class: "suggest-card__tag", text: d.strategy || "auto" })
      ]);
      var refsRow = UI.el("div", { class: "suggest-card__refs" });
      refs.slice(0, 2).forEach(function (r, i) {
        if (i > 0) refsRow.appendChild(UI.icon("arrow-right", 18));
        var img = UI.el("img", { class: "suggest-thumb__img", src: r || "", alt: i === 0 ? "起始参考图" : "过渡参考图", loading: "lazy" });
        img.addEventListener("error", function () { img.style.display = "none"; });
        refsRow.appendChild(UI.el("div", { class: "suggest-thumb" }, [
          img,
          UI.el("span", { class: "suggest-thumb__role", text: i === 0 ? "起" : "终" })
        ]));
      });
      var promptLine = UI.el("p", { class: "suggest-card__prompt" }, [
        document.createTextNode("建议描述：" + (d.suggested_prompt || (ta.value || ""))),
        d.reason ? UI.el("span", { class: "suggest-card__reason", text: "（" + d.reason + "）" }) : null
      ].filter(Boolean));
      var actions = UI.el("div", { class: "suggest-card__actions" });
      var useBtn = UI.el("button", { class: "btn btn-ghost btn-sm", type: "button", text: "用建议描述" });
      var clearBtn = UI.el("button", { class: "btn btn-ghost btn-sm", type: "button", text: "不用参考图" });
      useBtn.addEventListener("click", function () { ta.value = d.suggested_prompt || ta.value; syncCount(); syncBtn(); });
      clearBtn.addEventListener("click", function () { rp.set([]); suggestCard.style.display = "none"; });
      actions.appendChild(useBtn); actions.appendChild(clearBtn);
      suggestCard.appendChild(head); suggestCard.appendChild(refsRow); suggestCard.appendChild(promptLine); suggestCard.appendChild(actions);
      suggestCard.style.display = "";
    }

    function startGenerate(prompt) {
      if (submitting) return;
      submitting = true;
      submitError.textContent = "正在提交生成请求…";
      syncBtn();
      var refs = rp.get(); if (!refs.length) refs = rp.fallback();
      var ripple = UI.el("div", { class: "ripple" });
      ["ring", "ring", "ring", "core"].forEach(function (c) { ripple.appendChild(UI.el("span", { class: c })); });
      var sw = UI.el("div", { class: "stage-words" });
      ["构图", "上色", "起风"].forEach(function (s, i) {
        if (i > 0) sw.appendChild(UI.el("span", { class: "sep", text: "·" }));
        sw.appendChild(UI.el("span", { class: "step", "data-step": s, text: s }));
      });
      var breathe = UI.el("div", { class: "breathe-wrap" }, [
        ripple,
        UI.el("div", { class: "breathe-label", text: "正在为你酝酿一片风景……" }),
        sw,
        UI.el("div", { class: "breathe-sub", text: "不用等，先去别处走走也行。" })
      ]);

      function setStage(stage) {
        if (!stage) return;
        var steps = breathe.querySelectorAll(".step"), order = ["构图", "上色", "起风"], idx = order.indexOf(stage);
        steps.forEach(function (s, i) { s.classList.remove("done", "current"); if (i < idx) s.classList.add("done"); else if (i === idx) s.classList.add("current"); });
      }

      function showFailure(message, title) {
        if (disposed) return;
        breathe.querySelector(".breathe-label").textContent = title || "这次没有生成完成";
        breathe.querySelector(".breathe-sub").textContent = message || "请稍后再试，已有风景不会受到影响。";
        doneZone.innerHTML = "";
        doneZone.appendChild(UI.el("button", { class: "btn btn-primary", type: "button", onclick: function () { window.App.navigate("#/generate"); } }, [UI.icon("refresh-cw", 20), document.createTextNode("重新生成")]));
        doneZone.classList.add("show");
      }

      API.createGeneration({ prompt: prompt, duration: 10, resolution: "720p", aspect_ratio: "16:9", references: refs }).then(function (acc) {
        if (disposed) return;
        form.style.display = "none"; lead.style.display = "none";
        wrap.appendChild(breathe);
        var unsub = null, pollTimer = null, successTimer = null, done = false;
        var consecutiveErrors = 0, pollDeadline = Date.now() + 7 * 60 * 1000;
        function clearPoll() { if (pollTimer) clearTimeout(pollTimer); pollTimer = null; }
        cleanups.push(function () { if (unsub) unsub(); clearPoll(); if (successTimer) clearTimeout(successTimer); });
        function finish(asset, errorMessage, title) {
          if (done || disposed) return; done = true;
          if (unsub) unsub();
          clearPoll();
          if (!asset) { showFailure(errorMessage, title); return; }
          try { MOCK.pushGenerated(asset); } catch (e) {}
          successTimer = setTimeout(function () {
            if (disposed) return;
            breathe.querySelector(".breathe-label").textContent = "这片风景已经长好了。";
            breathe.querySelector(".breathe-sub").textContent = "它会在首页静静等你。";
            doneZone.innerHTML = "";
            doneZone.appendChild(UI.el("div", { class: "breathe-label", text: "已为你留出一片风景" }));
            doneZone.appendChild(UI.el("button", { class: "btn btn-primary", type: "button", onclick: function () { window.App.navigate("#/"); } }, [UI.icon("home", 20), document.createTextNode("回到首页看看")]));
            doneZone.classList.add("show");
          }, 1200);
        }
        function onUpdate(t) { if (!t) return; setStage(t.stage || UI.statusToStage(t.status)); }
        if (acc.backend) {
          function showUnknown(message, loginRequired) {
            if (done || disposed) return;
            clearPoll();
            breathe.querySelector(".breathe-label").textContent = "暂时无法确认生成进度";
            breathe.querySelector(".breathe-sub").textContent = message;
            doneZone.innerHTML = "";
            doneZone.appendChild(UI.el("button", { class: "btn btn-primary", type: "button", onclick: function () {
              if (disposed) return;
              if (loginRequired) {
                if (window.Auth) window.Auth.logout();
                window.App.navigate("#/login");
                return;
              }
              doneZone.classList.remove("show");
              breathe.querySelector(".breathe-label").textContent = "正在重新查看生成进度……";
              breathe.querySelector(".breathe-sub").textContent = "不用重新提交，原任务仍可继续查询。";
              consecutiveErrors = 0; pollDeadline = Date.now() + 7 * 60 * 1000;
              pollTask();
            } }, [UI.icon(loginRequired ? "log-in" : "refresh-cw", 20),
              document.createTextNode(loginRequired ? "重新登录" : "重新查看进度")]));
            doneZone.classList.add("show");
          }
          function schedulePoll(delay) {
            if (!done && !disposed) pollTimer = setTimeout(pollTask, delay);
          }
          function pollTask() {
            if (done || disposed) return;
            pollTimer = null;
            if (Date.now() >= pollDeadline) {
              showUnknown("等待时间较长，任务可能仍在后台运行。请稍后重新查看进度。");
              return;
            }
            API.getTask(acc.task_id).then(function (t) {
              if (done || disposed) return;
              if (!t || !t.status) throw new Error("任务状态暂不可用");
              onUpdate(t);
              consecutiveErrors = 0;
              if (t && t.status === "succeeded") finish(t.asset);
              else if (t && t.status === "failed") finish(null, t.error && t.error.message);
              else if (t.status === "cancelled") finish(null, "任务已取消。", "本次生成已取消");
              else schedulePoll(1500);
            }).catch(function (error) {
              if (done || disposed) return;
              if (error && error.status === 404) { finish(null, "任务不存在，请重新生成。"); return; }
              if (error && (error.status === 401 || error.status === 403)) {
                showUnknown("登录状态可能已失效，请重新登录。原任务仍会在后台继续。", true);
                return;
              }
              consecutiveErrors++;
              if (consecutiveErrors >= 5) {
                showUnknown("连续查询失败，任务可能仍在后台运行。请检查网络后重新查看进度。");
              } else {
                schedulePoll(Math.min(1500 * Math.pow(2, consecutiveErrors - 1), 10000));
              }
            });
          }
          pollTask();
        } else {
          unsub = MOCK.subscribe(acc.task_id, function (t) {
            onUpdate(t);
            if (t.status === "succeeded") finish(t.asset);
            else if (t.status === "failed") finish(null, t.error && t.error.message);
            else if (t.status === "cancelled") finish(null, "任务已取消。", "本次生成已取消");
          });
          if (done && unsub) unsub();
        }
      }, function (e) {
        if (disposed) return;
        submitting = false;
        if (e && e.code === 2503) {
          providerReady = false;
          capabilityStatus.textContent = "当前未配置视频生成服务，暂时无法提交。";
          retryCapability.style.display = "";
        }
        submitError.textContent = (e && e.message) || "提交失败，请稍后再试";
        syncBtn();
      });
    }
    syncBtn();
    return function () {
      disposed = true;
      cleanups.forEach(function (f) { try { f(); } catch (e) {} });
      cleanups.length = 0;
    };
  };

  // ============================================================
  // 沉浸播放 / 呼吸引导（4-7-8）
  // ============================================================
  window.Pages = window.Pages || {};
  window.Pages.watch = function (view, params) {
    var disposed = false, mountedCleanup = null;
    view.innerHTML = "";
    if (window.SLOWSCAPE_DEMO_MODE === true) return mountWatch(view, params, unionLibraryFeed());
    view.appendChild(UI.el("p", { class: "quiet container", role: "status", text: "正在寻找这片风景…" }));
    API.getVideo(params.id).then(function (asset) {
      if (!asset) { var missing = new Error("视频不存在"); missing.status = 404; throw missing; }
      if (asset.video_id !== params.id) throw new Error("视频标识不匹配");
      return Promise.all([syncBackendLibrary(), syncBackendFeed(), syncBackendFavorites().catch(function(){UI.toast("收藏暂时无法同步");})]).then(function (results) {
        return { asset: asset, feed: results[1] || [] };
      });
    }).then(function (result) {
      if (disposed) return;
      var seen = {}, items = [result.asset].concat(backendLibrary, result.feed).filter(function (a) {
        if (!a || !a.video_id || seen[a.video_id]) return false;
        seen[a.video_id] = true;
        return true;
      });
      mountedCleanup = mountWatch(view, params, items);
    }).catch(function (error) {
      if (disposed) return;
      view.innerHTML = "";
      view.appendChild(UI.el("div", { class: "empty quiet container", role: "alert" }, [
        UI.el("h2", { text: error && error.status === 404 ? "这片风景暂时走远了" : "风景暂时无法加载" }),
        UI.el("p", { text: error && error.status === 404 ? "视频不存在，或你没有权限观看。" : "请检查网络后重试。" }),
        UI.el("button", { class: "btn btn-ghost", type: "button", onclick: function () { window.App.navigate("#/watch/" + encodeURIComponent(params.id)); } }, "重新查看")
      ]));
    });
    return function () { disposed = true; if (mountedCleanup) mountedCleanup(); };
  };

  function mountWatch(view, params, watchItems) {
    view.innerHTML = "";
    var id = params.id;
    var root = UI.el("div", { class: "watch" });
    // 程序化星空背景（canvas 渲染，无图片）
    var starCanvas = UI.el("canvas", { class: "starfield" });
    root.appendChild(starCanvas);
    var star = null;
    try { if (window.Starfield) star = window.Starfield.mount(starCanvas); } catch (e) { star = null; }

    // 居中舞台外壳：视频在左、内容在右，两侧留白透出星空
    var shell = UI.el("div", { class: "watch-shell" });
    var main = UI.el("div", { class: "watch-main" });
    var hero = UI.el("div", { class: "watch-video" });   // 视频影院卡（兼作 idle 隐藏锚点）
    var stage = UI.el("div", { class: "stage" });
    var stageBreathe = UI.el("div", { class: "stage-breathe" });
    var back = UI.el("a", { class: "back", href: "#/" }, [UI.icon("arrow-left", 20), document.createTextNode("返回")]);
    var pacerAnchor = UI.el("div", { class: "pacer-anchor" });
    var controls = UI.el("div", { class: "controls" });
    stage.appendChild(stageBreathe);
    hero.appendChild(stage); hero.appendChild(back); hero.appendChild(pacerAnchor); hero.appendChild(controls);

    var panel = UI.el("div", { class: "watch-panel" });
    var meta = UI.el("div", { class: "w-meta" });
    var wTitle = UI.el("h1", { class: "w-title" });
    var wChips = UI.el("div", { class: "w-chips" });
    meta.appendChild(wTitle); meta.appendChild(wChips);
    var author = UI.el("div", { class: "w-author" });
    var stats = UI.el("div", { class: "w-stats" });
    var desc = UI.el("div", { class: "w-desc" });
    panel.appendChild(meta); panel.appendChild(author); panel.appendChild(stats); panel.appendChild(desc);

    // ---- 耳语抽屉：评论收进右侧滑出层，默认视野只剩风景 ----
    var whisperCount = UI.el("span", { class: "wh-count" });
    var whisperClose = UI.el("button", { class: "wh-close", type: "button", "aria-label": "收起耳语" }, UI.icon("x", 18));
    var cdList = UI.el("div", { class: "cd-list" });
    var cdFoot = UI.el("div", { class: "cd-foot" });
    var whisper = UI.el("aside", { class: "whisper", "aria-label": "评论" }, [
      UI.el("div", { class: "wh-head" }, [
        UI.el("span", { class: "wh-title", text: "耳语" }),
        whisperCount,
        whisperClose
      ]),
      cdList,
      cdFoot
    ]);

    main.appendChild(hero);
    main.appendChild(panel);
    shell.appendChild(main);
    root.appendChild(shell);
    root.appendChild(whisper);
    view.appendChild(root);

    // 抽屉开合：控制条评论按钮 / 热度行评论数 / Esc / 关闭钮 四处入口
    whisper.hidden = true; whisper.inert = true;
    whisper.setAttribute("role", "dialog");
    var whisperOpen = false, btnWhisper = null, returnFocus = null;
    function setWhisper(open) {
      if (open && !whisperOpen) returnFocus = document.activeElement;
      whisperOpen = open;
      whisper.hidden = !open; whisper.inert = !open;
      whisper.setAttribute("aria-modal", String(open));
      whisper.classList.toggle("open", open);
      if (btnWhisper) { btnWhisper.classList.toggle("is-on", open); btnWhisper.setAttribute("aria-expanded", String(open)); }
      if (open && whisperClose.focus) whisperClose.focus();
      else if (!open && returnFocus && returnFocus.focus) returnFocus.focus();
      resetIdle();
    }
    whisperClose.addEventListener("click", function () { setWhisper(false); });
    root.addEventListener("keydown", function (e) {
      if (!whisperOpen) return;
      if (e.key === "Escape") { e.preventDefault(); setWhisper(false); }
      if (e.key === "Tab") {
        var focusable = Array.prototype.slice.call(whisper.querySelectorAll("button:not([disabled]), input:not([disabled]), a[href]"));
        if (!focusable.length) return;
        var first=focusable[0], last=focusable[focusable.length-1];
        if (e.shiftKey && document.activeElement === first) { e.preventDefault(); if(last.focus) last.focus(); }
        else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); if(first.focus) first.focus(); }
      }
    });

    function bumpPlay(vid) {
      try { var k = MOCK.userKey("plays"); if (!k) return 0; var m = JSON.parse(localStorage.getItem(k) || "{}"); m[vid] = (m[vid] || 0) + 1; localStorage.setItem(k, JSON.stringify(m)); return m[vid]; } catch (e) { return 0; }
    }
    function getPlay(vid) { try { var k = MOCK.userKey("plays"); if (!k) return 0; var m = JSON.parse(localStorage.getItem(k) || "{}"); return m[vid] || 0; } catch (e) { return 0; } }

    var roam = null, pacer = null;
    // 程序化星空背景：按场景切换"夜空气氛"键（mood），颜色与星点微染由 CSS .watch.mood-* 类承载。
    // 保留与视频场景的呼应——但现在是"颜色"而非"照片"：无下载、无模糊、无色温撞车。
    // 每个资产可用 a.mood 覆盖（标签错配的视频单独指定更协调的氛围，如 v-1082）。
    // 整页氛围覆盖：设为某套 mood 键即把 watch 背景全局锁定为该色调（用于挑选整站主色快速预览）。
    // 置 null 即恢复"按视频场景自动配色"。默认 null。
    var WATCH_MOOD_OVERRIDE = null;
    function moodKeyForAsset(a) {
      if (WATCH_MOOD_OVERRIDE) return WATCH_MOOD_OVERRIDE;
      if (a && a.mood) return a.mood;
      return (a && a.scene_tags && a.scene_tags[0]) || "free";
    }
    var MOOD_KEYS = ["dusk_coast", "misty_wheat", "rainy_forest", "snowy_pine", "free", "gradient"];
    function setWatchMood(a) {
      var key = moodKeyForAsset(a);
      for (var mi = 0; mi < MOOD_KEYS.length; mi++) root.classList.remove("mood-" + MOOD_KEYS[mi]);
      root.classList.add("mood-" + key);
      if (star) {
        function readRGB(name, fb) {
          var raw = (getComputedStyle(root).getPropertyValue(name) || "").trim();
          var p = raw.split(",").map(function (n) { return parseInt(n, 10); });
          if (p.length === 3 && !isNaN(p[0])) return { r: p[0], g: p[1], b: p[2] };
          return fb;
        }
        star.setTint({
          star: readRGB("--mood-star", { r: 200, g: 214, b: 255 }),
          nebula: readRGB("--mood-nebula", { r: 56, g: 86, b: 146 }),
          mw: readRGB("--mood-mw", { r: 200, g: 214, b: 255 })
        });
      }
    }
    var favoriteControl = null;
    var cmtLabel = null, currentVideoId = null, commentRequestId = 0, watchDisposed = false;
    // 只使用已从后端确认可访问的目标视频及同组素材；演示模式使用本地列表。
    var items = watchItems;

    function showEmpty() {
      stage.appendChild(UI.el("div", { class: "poster", style: "background:var(--surface-warm)" }));
      root.appendChild(UI.el("div", { class: "empty", style: "position:absolute;inset:0;margin:auto;height:fit-content" }, [
        UI.el("div", { class: "ic" }, UI.icon("info", 24)),
        UI.el("h3", { text: "这片风景暂时走远了" }),
        UI.el("p", { text: "换个心情，去首页挑一片？" }),
        UI.el("button", { class: "btn btn-ghost", type: "button", onclick: function () { window.App.navigate("#/"); } }, [UI.icon("home", 20), document.createTextNode("回到首页")])
      ]));
    }

    var requested = items.find(function (a) { return a.video_id === id; });
    if (!requested) { showEmpty(); return function () { if (star) star.destroy(); }; }
    // 同主题分组 + 生成时间升序：用户先做 A 后做 B 的自然流。
    var grp = UI.assetGroup(requested);
    items = items.filter(function (a) { return UI.assetGroup(a) === grp; })
      .sort(function (a, b) { return new Date(a.created_at || 0) - new Date(b.created_at || 0); });
    // 进入即预加载整组候选背景，组内切换零闪（加载视频时把适配的背景图也拉进缓存）
    // 程序化星空背景随场景切换，无需预加载图片
    var start = 0;
    for (var i = 0; i < items.length; i++) { if (items[i].video_id === id) { start = i; break; } }

    roam = UI.mountRoaming(stage, items, start, {
      interval: 30000,
      noAuto: true,
      onActive: function (a) {
        bumpPlay(a.video_id);
        setWatchMood(a);
        renderBody(a);
        resetIdle(); // 切换视频时短暂显示控制条
      }
    });
    // 不再 setTimeout 显示 stage-hint——中央留给风景本身。
    buildPacer();
    buildControls();
    // ---- 控制 UI 自动隐藏（沉浸看风景，不被打扰） ----
    var idleTimer = null, UI_HIDDEN = false;
    function showHeroUI() { if (!UI_HIDDEN) return; UI_HIDDEN = false; hero.classList.remove("is-idle"); }
    function hideHeroUI() { if (UI_HIDDEN) return; UI_HIDDEN = true; hero.classList.add("is-idle"); }
    function startIdleTimer() {
      clearTimeout(idleTimer);
      idleTimer = setTimeout(function () {
        var v = roam ? roam.getActive() : null;
        if (v && !v.paused && !whisperOpen && !(hero.contains && hero.contains(document.activeElement))) hideHeroUI();
      }, 3000);
    }
    function cancelIdle() { clearTimeout(idleTimer); showHeroUI(); }
    function resetIdle() { cancelIdle(); startIdleTimer(); }
    root.addEventListener("focusin", resetIdle);
    root.addEventListener("keydown", resetIdle);
    root.addEventListener("mousemove", resetIdle);
    root.addEventListener("touchstart", resetIdle);
    // 首次加载，视频自动播放 → 3s 后控制条淡出
    setTimeout(function () { var v = roam ? roam.getActive() : null; if (v && !v.paused) startIdleTimer(); }, 1000);

    function renderBody(a) {
      if (!a) return;
      if(favoriteControl){var favorite=MOCK.isFavorite(a.video_id);favoriteControl.classList.toggle("fav-on",favorite);favoriteControl.setAttribute("aria-pressed",String(favorite));favoriteControl.setAttribute("data-video-id",a.video_id);}
      wTitle.textContent = a.title || UI.sceneLabel(UI.assetGroup(a)) || "无题";
      wChips.innerHTML = "";
      wChips.appendChild(UI.el("span", { class: "source-chip " + (a.source === "library" ? "is-lib" : "is-mine"), text: a.source === "library" ? "官方库" : "我的生成" }));
      wChips.appendChild(UI.el("span", { class: "scene-chip", text: UI.sceneLabel(UI.assetGroup(a)) }));
      renderAuthor(a);
      renderStats(a);
      desc.textContent = UI.describe(a);
      loadComments(a);
    }

    function renderAuthor(a) {
      var isLib = a.source === "library";
      var aname = isLib ? "慢境 · 官方库" : ((window.Auth && window.Auth.username) || "我");
      author.innerHTML = "";
      var avatar = UI.el("div", { class: "w-avatar", text: (aname.slice(0, 1) || "?").toUpperCase() });
      var info = UI.el("div", { class: "w-author-info" });
      info.appendChild(UI.el("div", { class: "w-author-name", text: aname }));
      info.appendChild(UI.el("div", { class: "w-author-sub", text: isLib ? "平台精选 · 来源 Mixkit" : "这片风景由你生成" }));
      var fk = MOCK.userKey("follow." + (isLib ? "lib" : "me"));
      var on = false; try { on = !!fk && localStorage.getItem(fk) === "1"; } catch (e) {}
      var follow = UI.el("button", { class: "w-follow" + (on ? " is-on" : ""), type: "button", text: on ? "已关注" : (isLib ? "关注" : "收藏作者") });
      follow.addEventListener("click", function () {
        on = !on; try { if (fk) localStorage.setItem(fk, on ? "1" : "0"); } catch (e) {}
        follow.classList.toggle("is-on", on);
        follow.textContent = on ? "已关注" : (isLib ? "关注" : "收藏作者");
      });
      author.appendChild(avatar); author.appendChild(info); author.appendChild(follow);
    }

    function renderStats(a) {
      stats.innerHTML = "";
      var metaBits = [];
      if (a.duration) metaBits.push(a.duration + " 秒");
      if (a.resolution) metaBits.push(a.resolution);
      if (a.created_at) { try { metaBits.push(new Date(a.created_at).toLocaleDateString("zh-CN")); } catch (e) {} }
      var metaLine = UI.el("div", { class: "w-meta-line", text: metaBits.join(" · ") });
      var heatRow = UI.el("div", { class: "w-heat" });
      heatRow.appendChild(UI.el("div", { class: "w-heat-item" }, [UI.icon("play", 18), UI.el("span", { text: "你看过 " + getPlay(a.video_id) + " 次" })]));
      cmtLabel = UI.el("span", { text: "0 评论" });
      var cmtItem = UI.el("button", { class: "w-heat-item w-heat-btn", type: "button", "aria-label": "打开耳语" }, [UI.icon("message-circle", 18), cmtLabel]);
      cmtItem.addEventListener("click", function () { setWhisper(true); });
      heatRow.appendChild(cmtItem);
      stats.appendChild(metaLine);
      stats.appendChild(heatRow);
    }

    function fmtTime(iso) {
      try {
        var d = new Date(iso);
        if (isNaN(d.getTime())) return "";
        var diff = (Date.now() - d.getTime()) / 1000;
        if (diff < 60) return "刚刚";
        if (diff < 3600) return Math.floor(diff / 60) + " 分钟前";
        if (diff < 86400) return Math.floor(diff / 3600) + " 小时前";
        return d.toLocaleDateString("zh-CN");
      } catch (e) { return ""; }
    }

    function renderComment(c) {
      var item = UI.el("div", { class: "cd-item" });
      var avatar = UI.el("div", { class: "cd-avatar", text: ((c.username || "?").slice(0, 1) || "?").toUpperCase() });
      var bodyEl = UI.el("div", { class: "cd-body" });
      bodyEl.appendChild(UI.el("div", { class: "cd-meta" }, [
        UI.el("span", { class: "cd-name", text: c.username || "匿名" }),
        UI.el("span", { class: "cd-time", text: fmtTime(c.created_at) })
      ]));
      bodyEl.appendChild(UI.el("div", { class: "cd-text", text: c.content }));
      item.appendChild(avatar);
      item.appendChild(bodyEl);
      return item;
    }

    function updateTitleCount(n) {
      whisperCount.textContent = n > 0 ? n + " 条" : "";
      if (cmtLabel) cmtLabel.textContent = n + " 评论";
    }

    function loadComments(a) {
      if (!a || !a.video_id) return;
      var videoId = a.video_id, requestId = ++commentRequestId;
      currentVideoId = videoId;
      cdList.innerHTML = "";
      cdList.appendChild(UI.el("div", { class: "cd-loading", text: "加载中…" }));
      window.API.comments(videoId).then(function (list) {
        if (watchDisposed || requestId !== commentRequestId || currentVideoId !== videoId) return;
        cdList.innerHTML = "";
        var arr = Array.isArray(list) ? list : [];
        if (!arr.length) {
          cdList.appendChild(UI.el("div", { class: "cd-empty", text: "还没有评论，来写第一条吧" }));
        } else {
          arr.forEach(function (c) { cdList.appendChild(renderComment(c)); });
        }
        updateTitleCount(arr.length);
        buildFoot();
      }).catch(function () {
        if (watchDisposed || requestId !== commentRequestId || currentVideoId !== videoId) return;
        cdList.innerHTML = "";
        cdList.appendChild(UI.el("div", { class: "cd-empty", text: "评论加载失败，请稍后再试" }));
        buildFoot();
      });
    }

    function buildFoot() {
      cdFoot.innerHTML = "";
      var loggedIn = window.Auth && window.Auth.isLoggedIn && window.Auth.isLoggedIn();
      if (loggedIn) {
        var input = UI.el("input", { class: "cd-input", type: "text", placeholder: "说点什么…", "aria-label": "评论内容", maxlength: "500" });
        var send = UI.el("button", { class: "cd-send", type: "button", "aria-label": "发布耳语", onclick: function () {
          var v = input.value.trim();
          if (!v) return;
          var submittedVideoId = currentVideoId;
          send.disabled = true;
          window.API.postComment(submittedVideoId, v).then(function (d) {
            if (watchDisposed) return;
            if (d && d.code === 0) {
              input.value = "";
              if (currentVideoId === submittedVideoId) loadComments({ video_id: submittedVideoId });
              UI.toast("评论已发布");
            } else {
              UI.toast((d && d.message) || "评论失败");
            }
            send.disabled = false;
          }).catch(function () { if (!watchDisposed) UI.toast("评论失败，请稍后再试"); send.disabled = false; });
        } }, [UI.icon("send", 18)]);
        cdFoot.appendChild(input);
        cdFoot.appendChild(send);
      } else {
        cdFoot.appendChild(UI.el("a", { class: "cd-login-hint", href: "#/login", text: "登录后参与评论" }));
      }
    }

    function buildPacer() {
      var orb = UI.el("div", { class: "orb" }, UI.el("div", { class: "inner" }));
      var phase = UI.el("div", { class: "phase", text: "吸气" });
      var count = UI.el("div", { class: "count", text: "4" });
      pacerAnchor.appendChild(orb); pacerAnchor.appendChild(phase); pacerAnchor.appendChild(count);
      pacer = UI.makePacer(orb, phase, count);
      // 默认关闭，由控制条"呼吸"按钮按需启动
    }
    function togglePacer(btn) {
      var running = pacerAnchor.classList.toggle("is-running");
      if (running) { if (pacer) pacer.start(); } else { if (pacer) pacer.stop(); }
      if (btn) btn.classList.toggle("is-on", running);
    }

    function buildControls() {
      function av() { return roam.getActive(); }
      var mode = UI.el("select", { class: "watch-mode-picker", "aria-label": "漫游节奏" });
      [["0","留在这片"],["30000","慢漫游 · 30秒"],["60000","慢漫游 · 60秒"]].forEach(function(item){ mode.appendChild(UI.el("option",{value:item[0],text:item[1]})); });
      mode.addEventListener("change",function(){roam.setInterval(Number(mode.value));resetIdle();});
      controls.appendChild(mode);
      function grp(btns) { var d = UI.el("div", { class: "ctrl-group" }); btns.forEach(function (b) { d.appendChild(b); }); return d; }
      var btnPlay = UI.ctrlButton("pause", function () { var v = av(); if (!v) return; if (v.paused) { v.play(); UI.setBtnIcon(btnPlay, "pause"); roam.resumeRoam(); startIdleTimer(); } else { v.pause(); UI.setBtnIcon(btnPlay, "play"); roam.pauseRoam(); cancelIdle(); } }, false, "ctrl-primary");
      var btnPrev = UI.ctrlButton("chevron-left", function () { roam.prev(); UI.setBtnIcon(btnPlay, roam.getActive().paused ? "play" : "pause"); resetIdle(); });
      var btnNext = UI.ctrlButton("chevron-right", function () { roam.next(); UI.setBtnIcon(btnPlay, roam.getActive().paused ? "play" : "pause"); resetIdle(); });
      var fa = roam.getActiveAsset(), fav0 = fa && MOCK.isFavorite(fa.video_id);
      var btnFav = UI.ctrlButton("heart", function () { var a = roam.getActiveAsset(); if (a) saveFavorite(a, btnFav); }, fav0);
      favoriteControl = btnFav; if(fa) btnFav.setAttribute("data-video-id",fa.video_id);
      if (fav0) btnFav.classList.add("fav-on");
      var btnDl = UI.ctrlButton("download", function () {
        var a = roam.getActiveAsset(); if (!a || !a.master) return;
        UI.ensureFreshMedia(a, true).then(function () {
          var d = document.createElement("a");
          d.href = a.master;
          d.download = (a.title || "slowscape") + ".mp4";
          d.click();
          UI.toast("视频下载中…"); resetIdle();
        }).catch(function () { UI.toast("下载地址刷新失败，请稍后重试"); });
      });
      var btnFs = UI.ctrlButton("maximize", function () { if (!document.fullscreenElement) { (root.requestFullscreen || root.webkitRequestFullscreen || function () {}).call(root); } else if (document.exitFullscreen) { document.exitFullscreen(); } });
      btnWhisper = UI.ctrlButton("message-circle", function () { setWhisper(!whisperOpen); });
      btnWhisper.setAttribute("aria-label", "耳语");
      btnWhisper.setAttribute("aria-expanded", "false");
      // 功能分组：[播放] | [上一张 下一张] | [点赞 耳语 下载] | [全屏]
      [grp([btnPlay]), grp([btnPrev, btnNext]), grp([btnFav, btnWhisper, btnDl]), grp([btnFs])].forEach(function (g) { controls.appendChild(g); });
    }

    return function () { watchDisposed = true; clearTimeout(idleTimer); commentRequestId++; if (roam) roam.destroy(); if (pacer) pacer.stop(); if (star) star.destroy(); };
  };

  // ============================================================
  // 风景册（我的风景库：收藏 + 生成，按场景分组陈列）
  // ============================================================
  window.Pages = window.Pages || {};
  window.Pages.mine = function (view) {
    view.innerHTML = "";
    var disposed = false, key = MOCK.userKey("feed"), titleDrafts = {};
    var wrap = UI.el("div", { class: "section container" });
    wrap.appendChild(UI.el("h1", { text: "风景册" }));
    wrap.appendChild(UI.el("p", { class: "t-muted", text: "收藏与生成的，都收在这里。收藏会同步到账号，作品可重命名或删除。" }));
    var taskHost = UI.el("section", { class: "task-history", "aria-label": "生成记录" });
    var albumHost = UI.el("div");
    var status = UI.el("p", { role: "status", class: "t-muted", text: "正在同步风景册…" });
    wrap.appendChild(status); wrap.appendChild(taskHost); wrap.appendChild(albumHost); view.appendChild(wrap);
    function valid() { return !disposed && key === MOCK.userKey("feed"); }
    function manage(a) {
      var box = UI.el("div", { class: "work-actions" });
      var title = UI.el("input", { class: "field", value: titleDrafts[a.video_id] === undefined ? (a.title || "") : titleDrafts[a.video_id], maxlength: "128", "aria-label": "作品名称" });
      title.addEventListener("input", function(){ titleDrafts[a.video_id]=title.value; });
      var save = UI.el("button", { class: "btn btn-ghost btn-sm", type: "button", text: "保存名称" });
      var remove = UI.el("button", { class: "btn btn-ghost btn-sm", type: "button", text: "删除作品" });
      save.addEventListener("click", function () {
        var name=title.value.trim(); if (!name) { UI.toast("请填写作品名称"); return; }
        save.disabled=true;
        API.renameVideo(a.video_id,name).then(function () { if(valid()){ a.title=name; delete titleDrafts[a.video_id]; MOCK.pushGenerated(a); paint(); UI.toast("名称已保存"); } })
          .catch(function (error) { UI.toast(error.message || "保存失败"); }).finally(function () { save.disabled=false; });
      });
      var confirming=false;
      remove.addEventListener("click", function () {
        if(!confirming){ confirming=true; remove.textContent="确认删除视频及耳语"; return; }
        remove.disabled=true;
        API.deleteVideo(a.video_id).then(function () { if(valid()){ MOCK.removeAsset(a.video_id); delete titleDrafts[a.video_id]; paint(); if(window.Tasks) window.Tasks.start(); UI.toast("作品已删除，存储清理将在后台重试"); } })
          .catch(function(error){UI.toast(error.message || "删除失败");}).finally(function(){remove.disabled=false;});
      });
      box.appendChild(title);box.appendChild(save);box.appendChild(remove);return box;
    }
    function paint() {
      if(!valid()) return;
      if(UI.releaseCards) UI.releaseCards(albumHost);
      albumHost.innerHTML="";
      var all=unionFavFeed(); if(!all.length){albumHost.appendChild(emptyState());return;}
      var groups={};all.forEach(function(a){var group=UI.assetGroup(a);(groups[group]=groups[group]||[]).push(a);});
      Object.keys(groups).forEach(function(group){
        var section=UI.el("section",{class:"album-group"},UI.el("h2",{text:UI.sceneLabel(group)}));
        var grid=UI.el("div",{class:"scroll"});
        groups[group].forEach(function(a,i){var item=UI.el("div",{class:"work-item"},UI.buildCard(a,false,i));if(a.source!=="library")item.appendChild(manage(a));grid.appendChild(item);});
        section.appendChild(grid);albumHost.appendChild(section);
      });
    }
    function paintTasks(list) {
      if(!valid()) return;
      taskHost.innerHTML="";
      taskHost.appendChild(UI.el("h2",{text:"生成记录"}));
      var retry=UI.el("button",{class:"btn btn-ghost btn-sm",type:"button",text:"刷新生成记录"});
      retry.addEventListener("click",function(){retry.disabled=true;window.Tasks.refresh().catch(function(){UI.toast("生成记录暂时无法同步");}).finally(function(){retry.disabled=false;});});
      taskHost.appendChild(retry);
      if(!list.length)taskHost.appendChild(UI.el("p",{class:"t-muted",text:"还没有生成记录"}));
      var labels={queued:"排队中",processing:"生成／归档中",succeeded:"已完成",failed:"失败",cancelled:"已取消"};
      list.forEach(function(t){
        var row=UI.el("div",{class:"task-row"});row.appendChild(UI.el("strong",{text:t.prompt||"风景"}));
        row.appendChild(UI.el("span",{text:labels[t.status]||t.status}));
        if(t.error)row.appendChild(UI.el("p",{text:t.error.message||"生成失败"}));
        if(t.asset)row.appendChild(UI.el("a",{class:"link",href:"#/watch/"+encodeURIComponent(t.asset.video_id),text:"去看看"}));
        if(t.status==="queued"||t.status==="processing"){
          var cancel=UI.el("button",{class:"btn btn-ghost btn-sm",type:"button",text:"取消"});
          cancel.addEventListener("click",function(){cancel.disabled=true;window.Tasks.cancel(t.task_id).catch(function(error){UI.toast(error.message||"取消失败");}).finally(function(){cancel.disabled=false;});});row.appendChild(cancel);
          row.appendChild(UI.el("small",{class:"t-muted",text:"取消停止本地接收；已提交供应商的任务可能继续执行，本次预算不会退回。"}));
        }
        taskHost.appendChild(row);
      });
      paint();
    }
    paint();
    var unsubscribe = window.Tasks ? window.Tasks.subscribe(paintTasks) : function(){};
    if(window.Tasks){paintTasks(window.Tasks.snapshot());window.Tasks.start();}
    syncBackendFavorites().then(syncBackendFeed).then(function(){if(valid()){status.textContent="已同步";paint();}})
      .catch(function(){if(valid())status.textContent="同步失败，保留本地内容；请稍后重试。";});
    return function(){disposed=true;unsubscribe();};
  };
  function unionFavFeed() {
    var favs = MOCK.favoriteAssets(), feed = MOCK.feedAssets(), seen = {}, out = [];
    favs.concat(feed).forEach(function (a) { if (!seen[a.video_id]) { seen[a.video_id] = 1; out.push(a); } });
    return out;
  }
  function emptyState() {
    return UI.el("div", { class: "empty" }, [
      UI.el("div", { class: "ic" }, UI.icon("image", 24)),
      UI.el("h3", { text: "风景册还空着" }),
      UI.el("p", { text: "挑一片，先喘口气。种下或收藏后，它们会安静地待在这里。" }),
      UI.el("div", { class: "chips", style: "justify-content:center" }, [
        UI.el("a", { class: "btn btn-primary", href: "#/generate" }, [UI.icon("plus", 20), document.createTextNode("种一片风景")]),
        UI.el("a", { class: "btn btn-ghost", href: "#/" }, [UI.icon("home", 20), document.createTextNode("去首页看看")])
      ])
    ]);
  }
})();
