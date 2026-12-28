(function () {
  if (window.__memosNativeThemeBridgeInstalled) {
    if (typeof window.__memosNativeThemeReport === "function") {
      window.__memosNativeThemeReport();
    }
    return;
  }
  window.__memosNativeThemeBridgeInstalled = true;

  var FALLBACK_COLORS = {
    light: "#f9f8f4",
    dark: "#0f0f0f",
    paper: "#f5ede4"
  };
  var TOKEN_MAP = {
    canvas: "--mu-canvas",
    surface: "--mu-surface",
    well: "--mu-well",
    line: "--mu-line",
    text: "--mu-text",
    secondary: "--mu-text-secondary",
    primary: "--mu-primary",
    onPrimary: "--mu-on-primary",
    danger: "--mu-danger",
    key: "--mu-key"
  };
  var nativeMatchMedia = typeof window.matchMedia === "function"
    ? window.matchMedia.bind(window) : null;
  var systemDark = false;
  try {
    if (window.MemosAndroid && typeof window.MemosAndroid.isSystemDark === "function") {
      systemDark = !!window.MemosAndroid.isSystemDark();
    } else if (nativeMatchMedia) {
      systemDark = !!nativeMatchMedia("(prefers-color-scheme: dark)").matches;
    }
  } catch (e) {
    systemDark = false;
  }

  var prefersLists = [];
  var FakeMediaQueryList = function (media, matches) {
    this.media = media;
    this.matches = matches;
    this.onchange = null;
    this._listeners = [];
    this._legacyListeners = [];
  };
  FakeMediaQueryList.prototype.addEventListener = function (type, listener) {
    if (type !== "change" || typeof listener !== "function") return;
    if (this._listeners.indexOf(listener) === -1) {
      this._listeners.push(listener);
    }
  };
  FakeMediaQueryList.prototype.removeEventListener = function (type, listener) {
    if (type !== "change") return;
    var index = this._listeners.indexOf(listener);
    if (index !== -1) this._listeners.splice(index, 1);
  };
  FakeMediaQueryList.prototype.addListener = function (listener) {
    if (typeof listener === "function" && this._legacyListeners.indexOf(listener) === -1) {
      this._legacyListeners.push(listener);
    }
  };
  FakeMediaQueryList.prototype.removeListener = function (listener) {
    var index = this._legacyListeners.indexOf(listener);
    if (index !== -1) this._legacyListeners.splice(index, 1);
  };

  function matchesForPrefersQuery(query) {
    var text = String(query || "").toLowerCase().replace(/\s+/g, " ");
    if (text.indexOf("prefers-color-scheme") === -1) return null;
    var darkQuery = /prefers-color-scheme ?: ?dark/.test(text);
    var lightQuery = /prefers-color-scheme ?: ?light/.test(text);
    if (!darkQuery && !lightQuery) return null;
    var result = darkQuery && !lightQuery ? systemDark
      : (lightQuery && !darkQuery ? !systemDark : systemDark);
    if (/^ ?not /.test(text)) {
      result = !result;
    }
    return result;
  }

  function notifyMediaQueryList(mql) {
    var next = matchesForPrefersQuery(mql.media);
    if (next === null || next === mql.matches) return;
    mql.matches = next;
    var event = {
      type: "change",
      media: mql.media,
      matches: next,
      target: mql,
      currentTarget: mql
    };
    if (typeof mql.onchange === "function") {
      try { mql.onchange.call(mql, event); } catch (e) {}
    }
    var listeners = mql._listeners.slice();
    for (var i = 0; i < listeners.length; i++) {
      try { listeners[i].call(mql, event); } catch (e) {}
    }
    var legacy = mql._legacyListeners.slice();
    for (var j = 0; j < legacy.length; j++) {
      try { legacy[j].call(mql, event); } catch (e) {}
    }
  }

  try {
    window.matchMedia = function (query) {
      var text = String(query == null ? "" : query);
      var matches = matchesForPrefersQuery(text);
      if (matches === null) {
        if (nativeMatchMedia) return nativeMatchMedia(text);
        return new FakeMediaQueryList(text, false);
      }
      var mql = new FakeMediaQueryList(text, matches);
      prefersLists.push(mql);
      return mql;
    };
  } catch (e) {
    // Keep the native matchMedia if the host property cannot be replaced.
  }

  function updateSystemDark(dark) {
    var next = !!dark;
    if (next === systemDark) {
      schedule();
      return;
    }
    systemDark = next;
    var lists = prefersLists.slice();
    for (var i = 0; i < lists.length; i++) {
      notifyMediaQueryList(lists[i]);
    }
    schedule();
  }

  window.__memosNativeUpdateSystemDark = updateSystemDark;

  var colorCanvas = null;
  var colorCtx = null;

  function ensureCanvas() {
    if (colorCanvas) return;
    try {
      colorCanvas = document.createElement("canvas");
      colorCanvas.width = 1;
      colorCanvas.height = 1;
      colorCtx = colorCanvas.getContext("2d", { willReadFrequently: true });
    } catch (e) {
      colorCanvas = null;
      colorCtx = null;
    }
  }

  function colorToRgba(value) {
    if (!value) return null;
    var text = String(value).trim().toLowerCase();
    if (!text || text === "transparent" || text === "none" || text === "initial" ||
        text === "inherit" || text === "unset") {
      return null;
    }
    ensureCanvas();
    if (!colorCtx) return null;
    try {
      colorCtx.clearRect(0, 0, 1, 1);
      colorCtx.fillStyle = "rgba(0, 0, 0, 0)";
      colorCtx.fillStyle = text;
      colorCtx.fillRect(0, 0, 1, 1);
      var data = colorCtx.getImageData(0, 0, 1, 1).data;
      if (!data || data[3] <= 0) return null;
      return { r: data[0], g: data[1], b: data[2], a: data[3] / 255.0 };
    } catch (e) {
      return null;
    }
  }

  function toHex(rgb) {
    function channel(value) {
      var n = Math.max(0, Math.min(255, Math.round(value)));
      var hex = n.toString(16);
      return hex.length === 1 ? "0" + hex : hex;
    }
    return "#" + channel(rgb.r) + channel(rgb.g) + channel(rgb.b);
  }

  function compositeLayers(layers) {
    var current = { r: 0, g: 0, b: 0, a: 0 };
    for (var i = layers.length - 1; i >= 0; i--) {
      var top = layers[i];
      var outA = top.a + current.a * (1 - top.a);
      if (outA <= 0) continue;
      current.r = (top.r * top.a + current.r * current.a * (1 - top.a)) / outA;
      current.g = (top.g * top.a + current.g * current.a * (1 - top.a)) / outA;
      current.b = (top.b * top.a + current.b * current.a * (1 - top.a)) / outA;
      current.a = outA;
    }
    if (current.a > 0 && current.a < 0.999) {
      var base = colorToRgba(readFallbackCanvasColorRaw()) || { r: 255, g: 255, b: 255, a: 1 };
      var overA = current.a + base.a * (1 - current.a);
      if (overA > 0) {
        current.r = (current.r * current.a + base.r * base.a * (1 - current.a)) / overA;
        current.g = (current.g * current.a + base.g * base.a * (1 - current.a)) / overA;
        current.b = (current.b * current.a + base.b * base.a * (1 - current.a)) / overA;
      }
    }
    return current;
  }

  function readEffectiveBackground(element) {
    if (!element) return "";
    var layers = [];
    var node = element;
    var guard = 0;
    while (node && node.nodeType === 1 && guard < 32) {
      var color = null;
      try {
        color = colorToRgba(window.getComputedStyle(node).backgroundColor);
      } catch (e) {
        color = null;
      }
      if (color) {
        layers.push(color);
        if (color.a >= 0.999) break;
      }
      node = node.parentElement;
    }
    if (!layers.length) return "";
    var result = compositeLayers(layers);
    return result.a > 0 ? toHex(result) : "";
  }

  var lastTokenStyle = null;

  function readTokensRaw() {
    var result = {};
    try {
      var style = window.getComputedStyle(document.documentElement);
      lastTokenStyle = style;
      for (var key in TOKEN_MAP) {
        if (!Object.prototype.hasOwnProperty.call(TOKEN_MAP, key)) continue;
        var raw = "";
        try {
          raw = style.getPropertyValue(TOKEN_MAP[key]).trim();
        } catch (e) {
          raw = "";
        }
        if (raw) {
          var rgba = colorToRgba(raw);
          if (rgba) result[key] = toHex(rgba);
        }
      }
    } catch (e) {
      lastTokenStyle = null;
    }
    return result;
  }

  function readFallbackCanvasColorRaw() {
    try {
      if (lastTokenStyle) {
        var raw = lastTokenStyle.getPropertyValue("--mu-canvas").trim();
        if (raw) return raw;
      }
    } catch (e) {}
    return "";
  }

  function readMetaColor() {
    try {
      var metas = document.querySelectorAll('meta[name="theme-color"]');
      for (var i = 0; i < metas.length; i++) {
        var meta = metas[i];
        var media = meta.getAttribute("media");
        var matches = true;
        if (media) {
          try {
            matches = window.matchMedia(media).matches;
          } catch (e) {
            matches = true;
          }
        }
        if (!matches) continue;
        var content = (meta.getAttribute("content") || "").trim();
        var rgba = colorToRgba(content);
        if (rgba) return toHex(rgba);
      }
    } catch (e) {}
    return "";
  }

  function isElementVisible(element) {
    try {
      var style = window.getComputedStyle(element);
      if (!style || style.display === "none" || style.visibility === "hidden" ||
          style.opacity === "0") {
        return false;
      }
      var rect = element.getBoundingClientRect();
      return rect && rect.width > 1 && rect.height > 1;
    } catch (e) {
      return false;
    }
  }

  function findTopBarColor() {
    try {
      var headers = document.querySelectorAll("header");
      for (var i = 0; i < headers.length; i++) {
        var header = headers[i];
        if (!isElementVisible(header)) continue;
        var rect = header.getBoundingClientRect();
        var viewportWidth = window.innerWidth || 360;
        if (rect.top > 2 || rect.bottom <= 0) continue;
        if (rect.width < viewportWidth * 0.5) continue;
        var color = readEffectiveBackground(header);
        if (color) return color;
      }
    } catch (e) {}
    try {
      if (document.elementsFromPoint) {
        var points = document.elementsFromPoint(
          Math.floor((window.innerWidth || 360) / 2), 6);
        for (var j = 0; j < points.length; j++) {
          var el = points[j];
          if (!el || el === document.body || el === document.documentElement) continue;
          if (!isElementVisible(el)) continue;
          var pointColor = readEffectiveBackground(el);
          if (pointColor) return pointColor;
        }
      }
    } catch (e) {}
    return "";
  }

  function readScheme() {
    try {
      var stored = window.localStorage && window.localStorage.getItem("memos-theme");
      if (stored) return String(stored).trim().toLowerCase();
    } catch (e) {}
    return "";
  }

  function resolveSystemDark() {
    try {
      var mql = window.matchMedia ? window.matchMedia("(prefers-color-scheme: dark)") : null;
      if (mql) return !!mql.matches;
    } catch (e) {}
    return systemDark;
  }

  var lastSnapshot = "";
  var scheduled = 0;
  var headObserver = null;
  var bodyObserver = null;

  function report() {
    try {
      if (window.top !== window) return;
      var root = document.documentElement;
      var appearance = (root && root.getAttribute("data-theme") || "").trim().toLowerCase();
      if (!appearance) {
        appearance = resolveSystemDark() ? "dark" : "light";
      }
      var scheme = readScheme();
      var palette = readTokensRaw();
      var barColor = findTopBarColor();
      if (!barColor) barColor = palette.canvas || "";
      if (!barColor) barColor = readEffectiveBackground(document.body) ||
        readEffectiveBackground(document.documentElement);
      if (!barColor) barColor = readMetaColor();
      if (!barColor) {
        barColor = FALLBACK_COLORS[appearance] ||
          (resolveSystemDark() ? FALLBACK_COLORS.dark : FALLBACK_COLORS.light);
      }
      if (!palette.canvas) palette.canvas = barColor;

      var payload = JSON.stringify({
        appearance: appearance,
        scheme: scheme,
        bar: barColor,
        palette: palette
      });
      if (payload === lastSnapshot) return;
      lastSnapshot = payload;

      if (window.MemosAndroid && typeof window.MemosAndroid.onThemeSnapshot === "function") {
        window.MemosAndroid.onThemeSnapshot(payload);
      } else if (window.MemosAndroid && typeof window.MemosAndroid.onThemeChanged === "function") {
        window.MemosAndroid.onThemeChanged(barColor, appearance);
      } else {
        lastSnapshot = "";
      }
    } catch (e) {
      // Never let theme observation break the Memos page.
    }
  }

  function schedule() {
    if (scheduled) return;
    scheduled = window.setTimeout(function () {
      scheduled = 0;
      report();
    }, 24);
  }

  window.__memosNativeThemeReport = report;

  function observeContent() {
    if (document.head && headObserver) {
      headObserver.observe(document.head, {
        childList: true,
        subtree: true,
        attributes: true,
        attributeFilter: ["content", "media", "name"]
      });
    }
    if (document.body && bodyObserver) {
      bodyObserver.observe(document.body, {
        attributes: true,
        attributeFilter: ["class", "style", "data-theme"]
      });
    }
    schedule();
  }

  try {
    if (window.MutationObserver) {
      var rootNode = document.documentElement;
      if (rootNode) {
        new MutationObserver(function () {
          observeContent();
          schedule();
        }).observe(rootNode, {
          attributes: true,
          attributeFilter: ["data-theme", "class", "style"]
        });
      }
      headObserver = new MutationObserver(schedule);
      bodyObserver = new MutationObserver(schedule);
      observeContent();
    }

    if (document.readyState === "loading") {
      document.addEventListener("DOMContentLoaded", observeContent, { once: true });
    }
    window.addEventListener("load", schedule, { once: true });
    window.addEventListener("pageshow", schedule);
    window.addEventListener("resize", schedule);
    document.addEventListener("visibilitychange", schedule);

    try {
      var mediaQuery = window.matchMedia("(prefers-color-scheme: dark)");
      if (mediaQuery.addEventListener) {
        mediaQuery.addEventListener("change", schedule);
      } else if (mediaQuery.addListener) {
        mediaQuery.addListener(schedule);
      }
    } catch (e) {
      // Older WebView fallback: periodic check below.
    }

    window.setInterval(schedule, 1500);
    schedule();
  } catch (e) {
    // Never let observer setup break the host page.
  }
})();