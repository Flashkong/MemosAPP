(function () {
  if (window.__memosNativeVideoPreloadGuardInstalled) return;
  window.__memosNativeVideoPreloadGuardInstalled = true;

  var POSTER_PRELOAD = "metadata";

  function shouldDowngradeMedia(el) {
    if (!el || el.tagName !== "VIDEO") return false;
    if (el.hasAttribute && (el.hasAttribute("controls") || el.hasAttribute("autoplay"))) {
      return false;
    }
    return true;
  }

  function downgradePreload(el) {
    if (!shouldDowngradeMedia(el)) return;
    try {
      if (el.getAttribute("preload") === "auto") {
        el.setAttribute("preload", POSTER_PRELOAD);
      }
    } catch (e) {
      // Never break the page on unexpected media elements.
    }
  }

  try {
    var originalSetAttribute = Element.prototype.setAttribute;
    if (originalSetAttribute && !originalSetAttribute.__memosVideoGuardWrapped) {
      var wrappedSetAttribute = function (name, value) {
        if (this instanceof HTMLMediaElement &&
            String(name).toLowerCase() === "preload" &&
            String(value).toLowerCase() === "auto" &&
            shouldDowngradeMedia(this)) {
          value = POSTER_PRELOAD;
        }
        return originalSetAttribute.call(this, name, value);
      };
      wrappedSetAttribute.__memosVideoGuardWrapped = true;
      Element.prototype.setAttribute = wrappedSetAttribute;
    }
  } catch (e) {
    // Fall through to the descriptor and observer guards below.
  }

  try {
    var descriptor = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, "preload");
    if (descriptor && descriptor.set && !descriptor.set.__memosVideoGuardWrapped) {
      var wrappedSetter = function (value) {
        if (String(value).toLowerCase() === "auto" && shouldDowngradeMedia(this)) {
          value = POSTER_PRELOAD;
        }
        return descriptor.set.call(this, value);
      };
      wrappedSetter.__memosVideoGuardWrapped = true;
      Object.defineProperty(HTMLMediaElement.prototype, "preload", {
        configurable: true,
        enumerable: descriptor.enumerable,
        get: descriptor.get,
        set: wrappedSetter
      });
    }
  } catch (e) {
    // Fall through to the observer guard below.
  }

  function scan(root) {
    if (!root || !root.querySelectorAll) return;
    try {
      var videos = root.querySelectorAll ? root.querySelectorAll('video[preload="auto"]') : [];
      for (var i = 0; i < videos.length; i++) {
        downgradePreload(videos[i]);
      }
    } catch (e) {
      // Ignore scanning failures.
    }
  }

  var observer = null;
  try {
    observer = new MutationObserver(function (mutations) {
      for (var i = 0; i < mutations.length; i++) {
        var mutation = mutations[i];
        if (mutation.type === "attributes" && mutation.target && mutation.target.tagName === "VIDEO") {
          downgradePreload(mutation.target);
        } else if (mutation.type === "childList" && mutation.addedNodes) {
          for (var j = 0; j < mutation.addedNodes.length; j++) {
            var node = mutation.addedNodes[j];
            if (!node || node.nodeType !== 1) continue;
            if (node.tagName === "VIDEO") {
              downgradePreload(node);
            } else {
              scan(node);
            }
          }
        }
      }
    });
    var root = document.documentElement || document;
    observer.observe(root, {
      subtree: true,
      childList: true,
      attributes: true,
      attributeFilter: ["preload"]
    });
  } catch (e) {
    // Observation is a fallback; direct property/attribute guards still apply.
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", function () {
      scan(document);
    }, { once: true });
  } else {
    scan(document);
  }
  window.__memosNativeVideoPreloadGuardCheck = function () {
    scan(document);
  };
})();