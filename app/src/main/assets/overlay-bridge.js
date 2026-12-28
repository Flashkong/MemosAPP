(function () {
  if (window.__memosNativeOverlayBridgeInstalled) {
    if (typeof window.__memosNativeOverlayCheck === "function") {
      window.__memosNativeOverlayCheck();
    }
    return;
  }
  window.__memosNativeOverlayBridgeInstalled = true;
  var lastVisible = null;
  var scheduled = 0;

  function isVisibleDialog(el) {
    try {
      if (!el || !el.getBoundingClientRect) return false;
      if (el.closest && el.closest('[aria-hidden="true"]')) return false;
      var rect = el.getBoundingClientRect();
      if (rect.width < 1 || rect.height < 1) return false;
      var style = window.getComputedStyle(el);
      if (!style || style.display === "none" || style.visibility === "hidden" ||
          style.opacity === "0") {
        return false;
      }
      return true;
    } catch (e) {
      return false;
    }
  }

  function detect() {
    try {
      if (window.top !== window || !document.body) return false;
      var nodes = document.querySelectorAll('[role="dialog"], [role="alertdialog"]');
      for (var i = 0; i < nodes.length; i++) {
        if (isVisibleDialog(nodes[i])) return true;
      }
      return false;
    } catch (e) {
      return false;
    }
  }

  function report() {
    try {
      var visible = detect();
      if (visible === lastVisible) return;
      lastVisible = visible;
      if (window.MemosAndroid && typeof window.MemosAndroid.onPageOverlayChanged === "function") {
        window.MemosAndroid.onPageOverlayChanged(visible);
      } else {
        lastVisible = null;
      }
    } catch (e) {
      // Never let overlay observation break the Memos page.
    }
  }

  window.__memosNativeOverlayCheck = report;

  function schedule() {
    if (scheduled) return;
    scheduled = window.setTimeout(function () {
      scheduled = 0;
      report();
    }, 36);
  }

  function observe() {
    if (!window.MutationObserver || !document.documentElement) return;
    var observer = new MutationObserver(schedule);
    observer.observe(document.documentElement, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ["class", "style", "hidden", "aria-hidden", "data-open", "data-closed", "role"]
    });
    schedule();
  }

  try {
    observe();
    if (document.readyState === "loading") {
      document.addEventListener("DOMContentLoaded", observe, { once: true });
    }
    window.addEventListener("pageshow", schedule);
    window.addEventListener("resize", schedule);
    window.setInterval(report, 800);
    report();
  } catch (e) {
    // Never let observer setup break the host page.
  }
})();