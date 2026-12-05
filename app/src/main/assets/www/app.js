(function () {
  "use strict";

  var statusText = document.getElementById("statusText");
  var statusDot = document.getElementById("statusDot");
  var toastEl = document.getElementById("toast");
  var hintEl = document.getElementById("hintText");
  var toastTimer = null;
  var config = {};

  function showToast(msg) {
    toastEl.textContent = msg;
    toastEl.classList.add("show");
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { toastEl.classList.remove("show"); }, 3000);
  }
  window.showToast = showToast;

  function setStatus(text, connected) {
    statusText.textContent = text;
    statusDot.classList.toggle("busy", false);
    statusDot.style.background = connected ? "#3ddc84" : "#ff5252";
  }
  // Dipanggil dari Kotlin (hasil login / status tersimpan).
  window.setStatus = function (text, connected) { setStatus(text, connected); };

  var NEED_LABEL = {
    "Google Drive": "Client ID Google",
    "Dropbox": "App Key Dropbox",
    "MediaFire": "App ID + API Key MediaFire",
    "Telegram": "Bot Token Telegram"
  };
  var CONFIG_KEY = {
    "Google Drive": "google_client_id",
    "Dropbox": "dropbox_client_id",
    "MediaFire": "mediafire_api_id",
    "Telegram": "telegram_bot_token"
  };

  function hasBridge() { return !!(window.Android && window.Android.connect); }

  function loadConfig() {
    try {
      if (window.Android && window.Android.getConfig) {
        config = JSON.parse(window.Android.getConfig()) || {};
      }
    } catch (e) { config = {}; }
    var map = {
      "cfg-google": "google_client_id",
      "cfg-dropbox": "dropbox_client_id",
      "cfg-mf-id": "mediafire_api_id",
      "cfg-mf-key": "mediafire_api_key",
      "cfg-tg": "telegram_bot_token"
    };
    Object.keys(map).forEach(function (id) {
      var el = document.getElementById(id);
      if (el && config[map[id]]) el.value = config[map[id]];
    });
  }

  var saveBtn = document.getElementById("saveConfig");
  if (saveBtn) saveBtn.addEventListener("click", function () {
    var data = {
      google_client_id: document.getElementById("cfg-google").value.trim(),
      dropbox_client_id: document.getElementById("cfg-dropbox").value.trim(),
      mediafire_api_id: document.getElementById("cfg-mf-id").value.trim(),
      mediafire_api_key: document.getElementById("cfg-mf-key").value.trim(),
      telegram_bot_token: document.getElementById("cfg-tg").value.trim()
    };
    config = data;
    try {
      if (window.Android && window.Android.saveConfig) {
        window.Android.saveConfig(JSON.stringify(data));
      }
    } catch (e) { /* abaikan */ }
    showToast("Pengaturan disimpan.");
  });

  document.querySelectorAll(".service-btn").forEach(function (btn) {
    btn.addEventListener("click", function () {
      var name = btn.getAttribute("data-service");
      if (btn.classList.contains("connecting")) return;
      if (!hasBridge()) {
        // Pratinjau di browser biasa (tanpa bridge): perilaku lama.
        btn.classList.add("connecting");
        setStatus("Status: Menghubungkan ke " + name + "...", false);
        setTimeout(function () {
          btn.classList.remove("connecting");
          setStatus("Status: Disconnected", false);
          showToast("Buka di aplikasi Android untuk login " + name + ".");
        }, 1400);
        return;
      }
      var key = CONFIG_KEY[name];
      var needMediaFireKey = name === "MediaFire" && !config.mediafire_api_key;
      if ((key && !config[key]) || needMediaFireKey) {
        showToast("Isi dulu " + NEED_LABEL[name] + " di Pengaturan (bawah).");
        document.getElementById("settingsBox").open = true;
        document.getElementById("settingsBox").scrollIntoView({ behavior: "smooth", block: "center" });
        return;
      }
      btn.classList.add("connecting");
      setStatus("Status: Menghubungkan ke " + name + "...", false);
      hintEl.textContent = "Login " + name + " dibuka di browser...";
      var res = "";
      try { res = window.Android.connect(name) || ""; } catch (e) { res = "error:" + e.message; }
      setTimeout(function () { btn.classList.remove("connecting"); }, 1500);
      if (res === "need_config") {
        setStatus("Status: Disconnected", false);
        hintEl.textContent = "Ketuk salah satu layanan untuk menghubungkan.";
        showToast("Isi dulu " + NEED_LABEL[name] + " di Pengaturan (bawah).");
        document.getElementById("settingsBox").open = true;
      } else if (res.indexOf("error:") === 0) {
        setStatus("Status: Disconnected", false);
        hintEl.textContent = "Ketuk salah satu layanan untuk menghubungkan.";
        showToast(res.slice(6));
      }
      // "ok": hasil login datang dari native lewat window.setStatus / showToast.
    });
  });

  loadConfig();

  // --- Animasi latar: grid bergerak + partikel melayang ---
  var canvas = document.getElementById("bg-canvas");
  var ctx = canvas.getContext("2d");
  var W = 0, H = 0, dpr = 1, offset = 0;
  var dots = [];

  function resize() {
    dpr = Math.min(window.devicePixelRatio || 1, 2);
    W = window.innerWidth; H = window.innerHeight;
    canvas.width = Math.floor(W * dpr);
    canvas.height = Math.floor(H * dpr);
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    dots = [];
    var n = Math.floor((W * H) / 22000);
    for (var i = 0; i < n; i++) {
      dots.push({
        x: Math.random() * W, y: Math.random() * H,
        r: 1 + Math.random() * 2.2,
        s: 0.15 + Math.random() * 0.45,
        a: 0.25 + Math.random() * 0.5
      });
    }
  }

  function frame() {
    ctx.clearRect(0, 0, W, H);
    offset += 0.35;
    var gap = 46;
    ctx.strokeStyle = "rgba(0, 210, 255, 0.10)";
    ctx.lineWidth = 1;
    ctx.beginPath();
    for (var x = (offset % gap) - gap; x < W; x += gap) { ctx.moveTo(x, 0); ctx.lineTo(x, H); }
    for (var y = (offset % gap) - gap; y < H; y += gap) { ctx.moveTo(0, y); ctx.lineTo(W, y); }
    ctx.stroke();
    for (var i = 0; i < dots.length; i++) {
      var d = dots[i];
      d.y -= d.s;
      if (d.y < -6) { d.y = H + 6; d.x = Math.random() * W; }
      ctx.beginPath();
      ctx.arc(d.x, d.y, d.r, 0, Math.PI * 2);
      ctx.fillStyle = "rgba(0, 210, 255, " + d.a + ")";
      ctx.fill();
    }
    if (!document.hidden) requestAnimationFrame(frame);
    else setTimeout(function () { requestAnimationFrame(frame); }, 500);
  }

  window.addEventListener("resize", resize);
  document.addEventListener("visibilitychange", function () {
    if (!document.hidden) requestAnimationFrame(frame);
  });
  resize();
  requestAnimationFrame(frame);
})();
