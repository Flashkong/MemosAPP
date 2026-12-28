(function () {
  if (window.__memosNativeThemeBridgeInstalled) {
    if (typeof window.__memosNativeThemeReport === "function") {
      window.__memosNativeThemeReport();
    }
    return;
  }
  window.__memosNativeThemeBridgeInstalled = true;

  var FALLBACK_COLORS = {
    light: "#fafafa",
    dark: "#0f0f0f",
    paper: "#f5ede4"
  };
  var lastPayload = "";
  var scheduled = 0;
  var headObserver = null;
  var bodyObserver = null;

  function isValidColor(value) {
    if (!value) return false;
    var text = String(value).trim().toLowerCase();
    return /^#([0-9a-f]{3}|[0-9a-f]{6})$/.test(text) ||
      /^rgba?\(\s*\d{1,3}\s*,\s*\d{1,3}\s*,\s*\d{1,3}(\s*,\s*(0|1|0?\.\d+))?\s*\)$/.test(text);
  }

  function readMetaColor() {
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
      var content = (meta.getAttribute("content") || "").trim();
      if (matches && isValidColor(content)) {
        return content;
      }
    }
    return "";
  }

  function readComputedBackground() {
    var nodes = [document.body, document.documentElement];
    for (var i = 0; i < nodes.length; i++) {
      if (!nodes[i]) continue;
      try {
        var bg = window.getComputedStyle(nodes[i]).backgroundColor;
        if (isValidColor(bg) && bg !== "rgba(0, 0, 0, 0)") {
          return bg;
        }
      } catch (e) {
        // Ignore and try the next fallback.
      }
    }
    return "";
  }

  function resolveSystemDark() {
    try {
      return window.matchMedia("(prefers-color-scheme: dark)").matches;
    } catch (e) {
      return false;
    }
  }

  function report() {
    var appearance = "";
    try {
      if (window.top !== window) {
        return;
      }
      var root = document.documentElement;
      appearance = (root && root.getAttribute("data-theme") || "").trim().toLowerCase();
      var color = readMetaColor();
      if (!color && FALLBACK_COLORS[appearance]) {
        color = FALLBACK_COLORS[appearance];
      }
      if (!color) {
        color = readComputedBackground();
      }
      if (!color) {
        color = resolveSystemDark() ? FALLBACK_COLORS.dark : FALLBACK_COLORS.light;
      }
      if (!isValidColor(color)) {
        color = resolveSystemDark() ? FALLBACK_COLORS.dark : FALLBACK_COLORS.light;
      }
      var payload = color + "|" + appearance;
      if (payload === lastPayload) {
        return;
      }
      lastPayload = payload;
      if (window.MemosAndroid && typeof window.MemosAndroid.onThemeChanged === "function") {
        window.MemosAndroid.onThemeChanged(color, appearance);
      } else {
        lastPayload = "";
      }
    } catch (e) {
      // Never let theme observation break the Memos page.
    }
  }

  window.__memosNativeThemeReport = report;

  function schedule() {
    if (scheduled) return;
    scheduled = window.setTimeout(function () {
      scheduled = 0;
      report();
    }, 24);
  }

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
          attributeFilter: ["data-theme", "class", "style"],
          childList: true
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