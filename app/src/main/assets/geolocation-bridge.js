(function () {
  "use strict";
  var bridge = window.MemosAndroid;
  if (!bridge || typeof bridge.requestLocation !== "function") {
    return;
  }
  if (window.__memosNativeGeoBridgeInstalled) {
    return;
  }
  window.__memosNativeGeoBridgeInstalled = true;

  var pending = Object.create(null);
  var sequence = 0;

  window.__memosNativeLocation = function (id, data) {
    var entry = pending[id];
    if (!entry) {
      return;
    }
    delete pending[id];
    if (entry.timer) {
      clearTimeout(entry.timer);
    }
    if (data && data.ok) {
      var coords = {
        latitude: Number(data.latitude),
        longitude: Number(data.longitude),
        accuracy: typeof data.accuracy === "number" ? data.accuracy : 0,
        altitude: data.altitude === null || typeof data.altitude === "undefined" ? null : Number(data.altitude),
        altitudeAccuracy: null,
        heading: null,
        speed: null
      };
      var position = {
        coords: coords,
        timestamp: typeof data.timestamp === "number" ? data.timestamp : Date.now()
      };
      if (typeof entry.success === "function") {
        try {
          entry.success(position);
        } catch (err) {
          console.error("geolocation success callback failed", err);
        }
      }
    } else {
      var error = {
        code: data && typeof data.code === "number" ? data.code : 2,
        message: data && data.message ? String(data.message) : "Position unavailable",
        PERMISSION_DENIED: 1,
        POSITION_UNAVAILABLE: 2,
        TIMEOUT: 3
      };
      if (typeof entry.error === "function") {
        try {
          entry.error(error);
        } catch (err) {
          console.error("geolocation error callback failed", err);
        }
      }
    }
  };

  function requestNativePosition(success, error, timeoutMs) {
    var id = "g" + (++sequence).toString(36) + "_" + Math.random().toString(36).slice(2, 8);
    var entry = {
      success: success,
      error: error,
      timer: null
    };
    var timeout = typeof timeoutMs === "number" && timeoutMs > 0 ? Math.min(timeoutMs, 30000) : 20000;
    entry.timer = setTimeout(function () {
      if (!pending[id]) {
        return;
      }
      delete pending[id];
      if (typeof error === "function") {
        try {
          error({ code: 3, message: "Timeout expired", PERMISSION_DENIED: 1, POSITION_UNAVAILABLE: 2, TIMEOUT: 3 });
        } catch (err) {
          console.error("geolocation timeout callback failed", err);
        }
      }
    }, timeout);
    pending[id] = entry;
    try {
      bridge.requestLocation(id);
    } catch (err) {
      delete pending[id];
      clearTimeout(entry.timer);
      if (typeof error === "function") {
        error({ code: 2, message: "Position unavailable", PERMISSION_DENIED: 1, POSITION_UNAVAILABLE: 2, TIMEOUT: 3 });
      }
    }
  }

  var watches = Object.create(null);
  var watchSequence = 0;

  var geolocation = window.navigator ? window.navigator.geolocation : null;
  if (!geolocation) {
    return;
  }
  try {
    Object.defineProperty(geolocation, "getCurrentPosition", {
      configurable: true,
      writable: true,
      value: function (success, error, options) {
        var timeout = options && typeof options.timeout === "number" ? options.timeout : 0;
        requestNativePosition(success, error, timeout);
      }
    });
  } catch (err) {
    geolocation.getCurrentPosition = function (success, error, options) {
      var timeout = options && typeof options.timeout === "number" ? options.timeout : 0;
      requestNativePosition(success, error, timeout);
    };
  }
  try {
    Object.defineProperty(geolocation, "watchPosition", {
      configurable: true,
      writable: true,
      value: function (success, error, options) {
        var watchId = ++watchSequence;
        var active = true;
        var tick = function () {
          if (!active) {
            return;
          }
          var timeout = options && typeof options.timeout === "number" ? options.timeout : 0;
          requestNativePosition(function (position) {
            if (active && typeof success === "function") {
              success(position);
            }
          }, function (geoError) {
            if (active && typeof error === "function") {
              error(geoError);
            }
          }, timeout);
        };
        tick();
        watches[watchId] = setInterval(tick, 15000);
        return watchId;
      }
    });
    Object.defineProperty(geolocation, "clearWatch", {
      configurable: true,
      writable: true,
      value: function (watchId) {
        if (watches[watchId]) {
          clearInterval(watches[watchId]);
          delete watches[watchId];
        }
      }
    });
  } catch (err) {
    // watchPosition is optional for Memos; getCurrentPosition is the required API.
  }
})();