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
    try { fmRefreshTabs(); } catch (e) { /* abaikan */ }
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

  // --- File Manager v1.3 ---
  var fmService = "";
  var fmFolder = "";       // id/path folder saat ini ("" = root)
  var fmStack = [];        // breadcrumb [{id, name}]
  var fmSelected = null;   // file terpilih
  var fmMoveMode = "copy"; // "copy" | "move"

  var fmNoteEl = document.getElementById("fmNote");
  var fmCrumbEl = document.getElementById("fmCrumb");
  var fmListEl = document.getElementById("fmList");
  var fmEmptyEl = document.getElementById("fmEmpty");
  var fileSheetEl = document.getElementById("fileSheet");
  var destSheetEl = document.getElementById("destSheet");

  function fmConnected() {
    try {
      if (window.Android && window.Android.connectedList) {
        return JSON.parse(window.Android.connectedList() || "[]");
      }
    } catch (e) { /* abaikan */ }
    return [];
  }

  function fmRefreshTabs() {
    var connected = fmConnected();
    document.querySelectorAll(".fm-tab").forEach(function (btn) {
      var name = btn.getAttribute("data-service");
      var on = connected.indexOf(name) >= 0;
      btn.disabled = !on;
      btn.classList.toggle("off", !on);
    });
  }

  function fmServiceNote() {
    var notes = {
      "Google Drive": "Google Drive — semua file (scope penuh).",
      "Dropbox": "Dropbox — semua file.",
      "MediaFire": "MediaFire — semua file.",
      "Telegram": "Telegram: hanya file yang di-upload dari aplikasi ini."
    };
    return notes[fmService] || "Pilih layanan yang terhubung untuk melihat file.";
  }

  function fmB64ToJson(b64) {
    try {
      var bin = atob(b64);
      var bytes = new Uint8Array(bin.length);
      for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
      return JSON.parse(new TextDecoder("utf-8").decode(bytes));
    } catch (e) {
      return { ok: false, error: "Respons tidak dikenal." };
    }
  }

  function fmtSize(n) {
    if (!n) return "";
    if (n < 1024) return n + " B";
    if (n < 1048576) return (n / 1024).toFixed(1) + " KB";
    if (n < 1073741824) return (n / 1048576).toFixed(1) + " MB";
    return (n / 1073741824).toFixed(2) + " GB";
  }

  function fmtDate(s) {
    if (!s) return "";
    var d = new Date(typeof s === "number" ? s : s);
    if (isNaN(d.getTime())) return "";
    return d.getDate() + "/" + (d.getMonth() + 1) + "/" + d.getFullYear();
  }

  // Dipanggil dari Kotlin (hasil listFiles).
  window.onFilesResult = function (b64) {
    var res = fmB64ToJson(b64);
    if (!res.ok) {
      if (res.code === "relogin_google") {
        showToast("Token Google lama (scope drive.file). Ketuk Google Drive untuk login ulang.");
      } else {
        showToast(res.error || "Gagal memuat file.");
      }
      fmNoteEl.textContent = fmServiceNote();
      renderFmList([]);
      return;
    }
    fmNoteEl.textContent = fmServiceNote();
    renderFmList(res.files || []);
  };

  // Dipanggil dari Kotlin (hasil createFolder/delete/upload/download/transfer).
  window.onFilesOp = function (b64) {
    var res = fmB64ToJson(b64);
    if (!res.ok) {
      if (res.code === "relogin_google") {
        showToast("Token Google lama (scope drive.file). Ketuk Google Drive untuk login ulang.");
      } else {
        showToast(res.error || "Operasi gagal.");
      }
      return;
    }
    showToast(res.message || "Berhasil.");
    fmLoad();
  };

  function fmLoad() {
    if (!fmService) return;
    fmNoteEl.textContent = "Memuat...";
    renderCrumb();
    try {
      if (window.Android && window.Android.listFiles) {
        window.Android.listFiles(fmService, fmFolder);
      } else {
        fmNoteEl.textContent = fmServiceNote();
      }
    } catch (e) {
      fmNoteEl.textContent = fmServiceNote();
      showToast("Gagal memuat file.");
    }
  }

  function renderCrumb() {
    fmCrumbEl.innerHTML = "";
    var root = document.createElement("button");
    root.type = "button";
    root.textContent = fmService || "Semua File";
    root.addEventListener("click", function () { fmFolder = ""; fmStack = []; fmLoad(); });
    fmCrumbEl.appendChild(root);
    fmStack.forEach(function (cr, i) {
      var sep = document.createElement("span");
      sep.textContent = " / ";
      fmCrumbEl.appendChild(sep);
      var b = document.createElement("button");
      b.type = "button";
      b.textContent = cr.name;
      b.addEventListener("click", function () {
        fmStack = fmStack.slice(0, i + 1);
        fmFolder = cr.id;
        fmLoad();
      });
      fmCrumbEl.appendChild(b);
    });
  }

  function renderFmList(files) {
    fmListEl.innerHTML = "";
    fmEmptyEl.hidden = files.length > 0;
    files.forEach(function (f) {
      var li = document.createElement("li");
      li.className = "fm-row";
      var icon = document.createElement("span");
      icon.className = "fm-ico";
      icon.innerHTML = f.type === "folder"
        ? '<svg viewBox="0 0 24 24"><path d="M3 6h6l2 2h10v11H3z" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/></svg>'
        : '<svg viewBox="0 0 24 24"><path d="M6 3h9l4 4v14H6z" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/><path d="M14 3v5h5" fill="none" stroke="currentColor" stroke-width="1.6"/></svg>';
      var mid = document.createElement("span");
      mid.className = "fm-mid";
      var nm = document.createElement("span");
      nm.className = "fm-name";
      nm.textContent = f.name;
      var meta = document.createElement("span");
      meta.className = "fm-meta";
      var parts = [];
      if (f.type === "folder") {
        parts.push("Folder");
      } else {
        if (f.size) parts.push(fmtSize(f.size));
        if (f.modified) parts.push(fmtDate(f.modified));
      }
      meta.textContent = parts.join(" · ");
      mid.appendChild(nm);
      mid.appendChild(meta);
      li.appendChild(icon);
      li.appendChild(mid);
      if (f.type === "folder") {
        var del = document.createElement("button");
        del.type = "button";
        del.className = "fm-del";
        del.textContent = "Hapus";
        del.addEventListener("click", function (ev) {
          ev.stopPropagation();
          if (confirm("Hapus folder " + f.name + " beserta isinya?")) {
            try { window.Android.deleteFile(fmService, f.id, true); } catch (e) { /* abaikan */ }
          }
        });
        li.appendChild(del);
        li.addEventListener("click", function () {
          fmStack.push({ id: f.id, name: f.name });
          fmFolder = f.id;
          fmLoad();
        });
      } else {
        li.addEventListener("click", function () {
          fmSelected = f;
          document.getElementById("sheetName").textContent = f.name;
          fileSheetEl.hidden = false;
        });
      }
      fmListEl.appendChild(li);
    });
  }

  function closeSheets() {
    fileSheetEl.hidden = true;
    destSheetEl.hidden = true;
  }

  document.querySelectorAll(".fm-tab").forEach(function (btn) {
    btn.addEventListener("click", function () {
      if (btn.disabled) {
        showToast("Hubungkan layanan ini dulu.");
        return;
      }
      var name = btn.getAttribute("data-service");
      fmService = name;
      fmFolder = "";
      fmStack = [];
      fmSelected = null;
      document.querySelectorAll(".fm-tab").forEach(function (b) {
        b.classList.toggle("active", b === btn);
      });
      document.getElementById("fmNewFolderBtn").style.display = (name === "Telegram") ? "none" : "";
      document.getElementById("fmNewFolderBox").hidden = true;
      fmLoad();
    });
  });

  document.getElementById("fmUpload").addEventListener("click", function () {
    if (!fmService) { showToast("Pilih layanan dulu."); return; }
    try { window.Android.uploadFile(fmService, fmFolder); } catch (e) { showToast("Tidak bisa membuka pemilih file."); }
  });

  document.getElementById("fmNewFolderBtn").addEventListener("click", function () {
    if (!fmService) { showToast("Pilih layanan dulu."); return; }
    document.getElementById("fmNewFolderBox").hidden = false;
    document.getElementById("fmFolderName").focus();
  });

  document.getElementById("fmCreateFolder").addEventListener("click", function () {
    var name = document.getElementById("fmFolderName").value.trim();
    if (!name) { showToast("Isi nama folder."); return; }
    document.getElementById("fmFolderName").value = "";
    document.getElementById("fmNewFolderBox").hidden = true;
    try { window.Android.createFolder(fmService, fmFolder, name); } catch (e) { /* abaikan */ }
  });

  document.querySelectorAll("#fileSheet [data-act]").forEach(function (btn) {
    btn.addEventListener("click", function () {
      var act = btn.getAttribute("data-act");
      closeSheets();
      if (!fmSelected) return;
      if (act === "download") {
        showToast("Mengunduh " + fmSelected.name + "...");
        try { window.Android.downloadFile(fmService, fmSelected.id, fmSelected.name); } catch (e) { /* abaikan */ }
      } else if (act === "move" || act === "copy") {
        fmMoveMode = act;
        openDestSheet(act === "move" ? "Pindah ke layanan:" : "Salin ke layanan:");
      } else if (act === "delete") {
        if (confirm("Hapus " + fmSelected.name + "?")) {
          try { window.Android.deleteFile(fmService, fmSelected.id, false); } catch (e) { /* abaikan */ }
        }
      }
    });
  });

  function openDestSheet(title) {
    document.getElementById("destTitle").textContent = title;
    var list = document.getElementById("destList");
    list.innerHTML = "";
    var targets = fmConnected().filter(function (s) { return s !== fmService; });
    if (!targets.length) {
      var p = document.createElement("p");
      p.className = "fm-note";
      p.textContent = "Tidak ada layanan lain yang terhubung.";
      list.appendChild(p);
    }
    targets.forEach(function (t) {
      var b = document.createElement("button");
      b.type = "button";
      b.textContent = t;
      b.addEventListener("click", function () {
        closeSheets();
        showToast((fmMoveMode === "move" ? "Memindah " : "Menyalin ") + fmSelected.name + " ke " + t + "...");
        try { window.Android.transferFile(fmService, fmSelected.id, fmSelected.name, t, fmMoveMode === "move"); } catch (e) { /* abaikan */ }
      });
      list.appendChild(b);
    });
    destSheetEl.hidden = false;
  }

  document.getElementById("destCancel").addEventListener("click", closeSheets);

  fmRefreshTabs();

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
