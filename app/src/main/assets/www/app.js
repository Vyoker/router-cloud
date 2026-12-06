(function () {
  "use strict";

  var SERVICES = ["Google Drive", "Dropbox", "MediaFire", "Telegram"];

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
    try { refreshHomeServices(); } catch (e) { /* abaikan */ }
  }
  // Dipanggil dari Kotlin (hasil login / status tersimpan).
  window.setStatus = function (text, connected) { setStatus(text, connected); };

  // --- Kartu error login (pesan asli server) ---
  var errCardEl = document.getElementById("errCard");
  var errTextEl = document.getElementById("errText");
  window.showAuthError = function (msg) {
    errTextEl.textContent = msg;
    errCardEl.hidden = false;
  };
  window.clearAuthError = function () { errCardEl.hidden = true; };
  document.getElementById("errClose").addEventListener("click", function () {
    errCardEl.hidden = true;
  });

  // --- Kartu info Telegram (bisa di-dismiss, diingat) ---
  var tgCardEl = document.getElementById("tgCard");
  try {
    if (window.localStorage && localStorage.getItem("rc_tg_card") === "1") {
      tgCardEl.hidden = true;
    }
  } catch (e) { /* abaikan */ }
  document.getElementById("tgCardClose").addEventListener("click", function () {
    tgCardEl.hidden = true;
    try { if (window.localStorage) localStorage.setItem("rc_tg_card", "1"); } catch (e) { /* abaikan */ }
  });

  var NEED_LABEL = {
    "Google Drive": "Client ID Google",
    "Dropbox": "App Key Dropbox",
    "MediaFire": "App ID + API Key + Email + Password MediaFire",
    "Telegram": "Bot Token Telegram"
  };

  function hasBridge() { return !!(window.Android && window.Android.connect); }

  function fmConnected() {
    try {
      if (window.Android && window.Android.connectedList) {
        return JSON.parse(window.Android.connectedList() || "[]");
      }
    } catch (e) { /* abaikan */ }
    return [];
  }

  function refreshHomeServices() {
    var connected = fmConnected();
    document.querySelectorAll(".service-btn").forEach(function (btn) {
      var name = btn.getAttribute("data-service");
      var on = connected.indexOf(name) >= 0;
      btn.classList.toggle("on", on);
      var st = btn.querySelector(".svc-state");
      if (st) st.textContent = on ? "Terhubung" : "Belum terhubung";
    });
  }

  function openSettings() {
    switchTab("more");
    var box = document.getElementById("settingsBox");
    box.open = true;
    box.scrollIntoView({ behavior: "smooth", block: "center" });
  }

  function missingConfig(name) {
    if (name === "Google Drive") return !config.google_client_id;
    if (name === "Dropbox") return !config.dropbox_client_id;
    if (name === "MediaFire") {
      return !config.mediafire_api_id || !config.mediafire_api_key ||
        !config.mediafire_email || !config.mediafire_password;
    }
    if (name === "Telegram") return !config.telegram_bot_token;
    return true;
  }

  /** Alur hubungkan yang sama dipakai tombol Beranda, kartu Akun, dan kartu Telegram. */
  function tryConnect(name, btn, skipGuide) {
    if (!hasBridge()) {
      showToast("Buka di aplikasi Android untuk login " + name + ".");
      return;
    }
    // Layanan belum terhubung -> buka panduan dulu (bukan langsung login).
    if (!skipGuide && fmConnected().indexOf(name) < 0) {
      openGuide(name);
      return;
    }
    if (missingConfig(name)) {
      showToast("Isi dulu " + NEED_LABEL[name] + " di Pengaturan.");
      openSettings();
      return;
    }
    if (btn) btn.classList.add("connecting");
    setStatus("Status: Menghubungkan ke " + name + "...", false);
    if (hintEl) hintEl.textContent = name === "MediaFire" ? "Login MediaFire..." : "Login " + name + " dibuka di browser...";
    var res = "";
    try { res = window.Android.connect(name) || ""; } catch (e) { res = "error:" + e.message; }
    if (btn) setTimeout(function () { btn.classList.remove("connecting"); }, 1500);
    if (res === "need_config") {
      setStatus("Status: Disconnected", false);
      if (hintEl) hintEl.textContent = "Ketuk salah satu layanan untuk menghubungkan.";
      showToast("Isi dulu " + NEED_LABEL[name] + " di Pengaturan.");
      openSettings();
    } else if (res.indexOf("error:") === 0) {
      setStatus("Status: Disconnected", false);
      if (hintEl) hintEl.textContent = "Ketuk salah satu layanan untuk menghubungkan.";
      showToast(res.slice(6));
    }
    // "ok": hasil login datang dari native lewat window.setStatus / showToast / showAuthError.
  }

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
      tryConnect(name, btn);
    });
  });

  document.getElementById("tgCardAdd").addEventListener("click", function () {
    tryConnect("Telegram", null);
  });

  // --- Panduan (walk-through) v1.5 ---
  var GUIDES = {
    "Telegram": {
      title: "Cara isi Telegram",
      sub: "Buat bot sendiri di @BotFather, lalu tempel tokennya.",
      steps: [
        { text: "Buka Telegram, cari @BotFather, lalu ketuk Start.", url: "https://t.me/BotFather", urlLabel: "Buka @BotFather" },
        { text: "Kirim /newbot, lalu ikuti perintahnya: nama bot, kemudian username (harus berakhiran \"bot\").", copy: "/newbot" },
        { text: "Salin token dari balasan BotFather, lalu tempel di kolom Telegram Bot Token di Pengaturan." },
        { text: "PENTING: kirim /start ke bot yang baru dibuat — tanpa ini aplikasi tidak bisa menemukan chat kamu untuk kirim file.", copy: "/start" },
        { text: "Simpan Pengaturan, lalu ketuk tombol TELEGRAM untuk tes." }
      ]
    },
    "Google Drive": {
      title: "Cara isi Google Drive",
      sub: "Daftarkan aplikasi ini di Google Cloud Console, lalu tempel Client ID-nya.",
      steps: [
        { text: "Buka Google Cloud Console, lalu buat project baru.", url: "https://console.cloud.google.com", urlLabel: "Buka Cloud Console" },
        { text: "Aktifkan Google Drive API: buka Library, cari Google Drive API, lalu ketuk Enable.", url: "https://console.cloud.google.com/apis/library", urlLabel: "Buka API Library" },
        { text: "Buka Credentials, lalu Create Credentials, pilih OAuth client ID, tipe Android. Isi Package name di bawah ini dan SHA-1 dari kotak di atas panduan ini.", url: "https://console.cloud.google.com/apis/credentials", urlLabel: "Buka Credentials", copy: "com.router.cloud", copyLabel: "Package name" },
        { text: "Salin Client ID yang dibuat (bentuk xxx.apps.googleusercontent.com), lalu tempel di kolom Google Client ID di Pengaturan." },
        { text: "Buka OAuth consent screen, isi nama aplikasi, lalu tambahkan akun Google kamu di Test users (mode Testing).", url: "https://console.cloud.google.com/apis/credentials/consent", urlLabel: "Buka Consent Screen" },
        { text: "Simpan Pengaturan, lalu ketuk GOOGLE DRIVE untuk login ulang." }
      ]
    },
    "Dropbox": {
      title: "Cara isi Dropbox",
      sub: "Buat aplikasi di Dropbox App Console, lalu tempel App Key-nya.",
      steps: [
        { text: "Buka Dropbox App Console, lalu ketuk Create app.", url: "https://www.dropbox.com/developers/apps", urlLabel: "Buka App Console" },
        { text: "Pilih Scoped access, lalu Full Dropbox, beri nama aplikasi, lalu ketuk Create." },
        { text: "Di tab Settings, bagian Redirect URIs, tambah alamat di bawah ini, lalu ketuk Add.", copy: "com.router.cloud:/oauth2redirect", copyLabel: "Redirect URI" },
        { text: "Di tab Permissions, centang account_info.read, files.content.read, dan files.content.write, lalu ketuk Submit." },
        { text: "Salin App key (di tab Settings), lalu tempel di kolom Dropbox App Key di Pengaturan." },
        { text: "Simpan Pengaturan, lalu ketuk DROPBOX untuk login." }
      ]
    },
    "MediaFire": {
      title: "Cara isi MediaFire",
      sub: "Buat aplikasi di developer MediaFire, lalu isi App ID, API Key, email, dan password.",
      steps: [
        { text: "Buka halaman developer MediaFire (login dulu), lalu buat aplikasi.", url: "https://www.mediafire.com/developers/apps/", urlLabel: "Buka Developer MediaFire" },
        { text: "Salin App ID dan API Key dari aplikasi yang dibuat." },
        { text: "Isi juga Email dan Password akun MediaFire kamu di Pengaturan — login API baru membutuhkannya." },
        { text: "Simpan Pengaturan, lalu ketuk MEDIAFIRE untuk login." }
      ]
    }
  };

  var guideService = "";
  var guideSheetEl = document.getElementById("guideSheet");

  function copyValue(v) {
    try {
      if (window.Android && window.Android.copyText) { window.Android.copyText(v); return; }
    } catch (e) { /* lanjut ke fallback */ }
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(v).then(
        function () { showToast("Disalin."); },
        function () { showToast("Gagal menyalin."); }
      );
    } else {
      showToast("Salin manual: " + v);
    }
  }

  function openExternal(url) {
    try {
      if (window.Android && window.Android.openUrl) { window.Android.openUrl(url); return; }
    } catch (e) { /* lanjut */ }
    window.open(url, "_blank");
  }

  function openGuide(name) {
    var g = GUIDES[name];
    if (!g) return;
    guideService = name;
    document.getElementById("guideTitle").textContent = g.title;
    document.getElementById("guideSub").textContent = g.sub;
    var shaBox = document.getElementById("guideShaBox");
    if (name === "Google Drive") {
      shaBox.hidden = false;
      var sha = "";
      try { if (window.Android && window.Android.getSigningSha1) sha = window.Android.getSigningSha1() || ""; } catch (e) { sha = ""; }
      document.getElementById("guideSha").textContent = sha || "Tidak bisa dibaca — buka panduan ini di aplikasi Android.";
      document.getElementById("guideShaCopy").style.display = sha ? "" : "none";
    } else {
      shaBox.hidden = true;
    }
    var ol = document.getElementById("guideSteps");
    ol.innerHTML = "";
    g.steps.forEach(function (st, i) {
      var li = document.createElement("li");
      var num = document.createElement("span");
      num.className = "gs-num";
      num.textContent = String(i + 1);
      var body = document.createElement("div");
      body.className = "gs-body";
      var p = document.createElement("p");
      p.textContent = st.text;
      body.appendChild(p);
      if (st.copy) {
        if (st.copyLabel) {
          var lb = document.createElement("p");
          lb.className = "guide-val-label";
          lb.textContent = st.copyLabel;
          body.appendChild(lb);
        }
        var vr = document.createElement("div");
        vr.className = "guide-val";
        var cd = document.createElement("code");
        cd.textContent = st.copy;
        var cb = document.createElement("button");
        cb.type = "button";
        cb.className = "copy-btn";
        cb.textContent = "Salin";
        cb.addEventListener("click", function () { copyValue(st.copy); });
        vr.appendChild(cd);
        vr.appendChild(cb);
        body.appendChild(vr);
      }
      if (st.url) {
        var ub = document.createElement("button");
        ub.type = "button";
        ub.className = "guide-link-btn";
        ub.textContent = st.urlLabel || "Buka situs";
        ub.addEventListener("click", function () { openExternal(st.url); });
        body.appendChild(ub);
      }
      li.appendChild(num);
      li.appendChild(body);
      ol.appendChild(li);
    });
    guideSheetEl.hidden = false;
  }
  window.openGuide = openGuide;

  function closeGuide() { guideSheetEl.hidden = true; }

  document.getElementById("guideClose").addEventListener("click", closeGuide);
  document.getElementById("guideSettings").addEventListener("click", function () {
    closeGuide();
    openSettings();
  });
  document.getElementById("guideLogin").addEventListener("click", function () {
    closeGuide();
    tryConnect(guideService, null, true);
  });
  document.getElementById("guideShaCopy").addEventListener("click", function () {
    var t = document.getElementById("guideSha").textContent.trim();
    if (t && t !== "—") copyValue(t);
  });

  document.querySelectorAll("[data-guide]").forEach(function (b) {
    b.addEventListener("click", function () { openGuide(b.getAttribute("data-guide")); });
  });

  // --- Tab + bottom nav ---
  var fabEl = document.getElementById("fabAdd");
  function switchTab(name) {
    document.querySelectorAll(".tab").forEach(function (t) {
      t.classList.toggle("active", t.id === "tab-" + name);
    });
    document.querySelectorAll(".nav-btn").forEach(function (b) {
      b.classList.toggle("active", b.getAttribute("data-tab") === name);
    });
    fabEl.hidden = (name !== "accounts");
    window.scrollTo(0, 0);
    if (name === "accounts") loadAccounts();
    else if (name === "backup") loadBackup();
    else if (name === "files") fmRefreshTabs();
    else if (name === "home") refreshHomeServices();
  }
  window.switchTab = switchTab;
  document.querySelectorAll(".nav-btn").forEach(function (btn) {
    btn.addEventListener("click", function () {
      switchTab(btn.getAttribute("data-tab"));
    });
  });

  // --- Pengaturan ---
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
      "cfg-mf-email": "mediafire_email",
      "cfg-mf-pass": "mediafire_password",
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
      mediafire_email: document.getElementById("cfg-mf-email").value.trim(),
      mediafire_password: document.getElementById("cfg-mf-pass").value.trim(),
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

  loadConfig();

  // --- Util format ---
  function fmtSize(n) {
    if (!n) return "";
    if (n < 1024) return n + " B";
    if (n < 1048576) return (n / 1024).toFixed(1) + " KB";
    if (n < 1073741824) return (n / 1048576).toFixed(1) + " MB";
    return (n / 1073741824).toFixed(2) + " GB";
  }

  // Format Indonesia: koma desimal ("2,1 KB dari 2,1 GB terpakai").
  function fmtSizeID(n) {
    if (n === null || n === undefined || n < 0) return "";
    if (n < 1024) return n + " B";
    var v, u;
    if (n < 1048576) { v = n / 1024; u = " KB"; }
    else if (n < 1073741824) { v = n / 1048576; u = " MB"; }
    else { v = n / 1073741824; u = " GB"; }
    var s = v >= 100 ? String(Math.round(v)) : v.toFixed(1);
    return s.replace(".", ",") + u;
  }

  function fmtDate(s) {
    if (!s) return "";
    var d = new Date(typeof s === "number" ? s : s);
    if (isNaN(d.getTime())) return "";
    return d.getDate() + "/" + (d.getMonth() + 1) + "/" + d.getFullYear();
  }

  var MONTHS_ID = ["Jan", "Feb", "Mar", "Apr", "Mei", "Jun", "Jul", "Agu", "Sep", "Okt", "Nov", "Des"];
  function fmtDateTime(ts) {
    var d = new Date(ts);
    if (isNaN(d.getTime())) return "";
    var hh = ("0" + d.getHours()).slice(-2);
    var mm = ("0" + d.getMinutes()).slice(-2);
    return d.getDate() + " " + MONTHS_ID[d.getMonth()] + " " + d.getFullYear() + ", " + hh + ":" + mm;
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

  // --- Tab Akun v1.4 ---
  var ICONS = {
    "Google Drive": '<svg viewBox="0 0 24 24"><path d="M8 3h8l4 7-4 7H8L4 10z" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/><path d="M8 3l4 7-4 7" fill="none" stroke="currentColor" stroke-width="1.4"/></svg>',
    "Dropbox": '<svg viewBox="0 0 24 24"><path d="M12 3l8 4.5-8 4.5L4 7.5z" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/><path d="M4 12l8 4.5L20 12M4 16.5L12 21l8-4.5" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linejoin="round"/></svg>',
    "MediaFire": '<svg viewBox="0 0 24 24"><path d="M12 3c1 3-2 5-2 8a4.5 4.5 0 0 0 9 0c0-2-1-3.5-2-5-.5 1.5-1.5 2-2.5 2C15 6 14 4 12 3z" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/><path d="M9 21h6" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg>',
    "Telegram": '<svg viewBox="0 0 24 24"><path d="M21 3L3 10.5l6 2.5M21 3l-7 18-5-7.5M21 3L9 13" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/></svg>'
  };
  var acctData = {};

  // Dipanggil dari Kotlin (hasil accountInfo).
  window.onAccountInfo = function (b64) {
    var res = fmB64ToJson(b64);
    if (!res.ok) {
      if (res.code === "relogin_google") {
        showToast("Token Google lama (scope drive.file). Ketuk Google Drive untuk login ulang.");
      } else {
        showToast(res.error || "Gagal memuat info akun.");
      }
      return;
    }
    if (res.service) {
      acctData[res.service] = res;
      renderAccounts();
    }
  };

  function loadAccounts() {
    var connected = fmConnected();
    SERVICES.forEach(function (s) {
      if (connected.indexOf(s) >= 0) {
        try { if (window.Android && window.Android.accountInfo) window.Android.accountInfo(s); } catch (e) { /* abaikan */ }
      }
    });
    renderAccounts();
  }

  function renderAccounts() {
    var list = document.getElementById("acctList");
    list.innerHTML = "";
    var connected = fmConnected();
    SERVICES.forEach(function (s) {
      var on = connected.indexOf(s) >= 0;
      var d = acctData[s] || null;
      var card = document.createElement("div");
      card.className = "acct-card";
      var av = document.createElement("div");
      av.className = "acct-avatar";
      av.innerHTML = ICONS[s] || "";
      var mid = document.createElement("div");
      mid.className = "acct-mid";
      var nm = document.createElement("p");
      nm.className = "acct-name";
      nm.textContent = on ? (d && d.name ? d.name : s) : s;
      var sub = document.createElement("p");
      sub.className = "acct-sub";
      sub.textContent = on ? (s + (d && d.email ? " · " + d.email : "")) : "Belum terhubung";
      mid.appendChild(nm);
      mid.appendChild(sub);
      if (on) {
        if (s === "Telegram") {
          // Telegram tidak punya kuota — tampilkan jumlah file + total
          // ukuran tersimpan dari index (bukan bar kuota palsu).
          var note = document.createElement("p");
          note.className = "acct-note";
          if (d && typeof d.file_count === "number") {
            note.textContent = d.file_count + " file · total " +
              fmtSizeID(d.used >= 0 ? d.used : 0) + " tersimpan";
          } else if (d) {
            note.textContent = "Penyimpanan bot Telegram";
          } else {
            note.textContent = "Memuat info akun...";
          }
          mid.appendChild(note);
        } else if (d && d.used >= 0 && d.total > 0) {
          var pct = Math.min(100, Math.round(d.used / d.total * 100));
          var bar = document.createElement("div");
          bar.className = "quota-bar";
          var fill = document.createElement("div");
          fill.className = "quota-fill" + (pct < 50 ? " low" : "");
          fill.style.width = pct + "%";
          bar.appendChild(fill);
          var qt = document.createElement("p");
          qt.className = "quota-text";
          qt.textContent = fmtSizeID(d.used) + " dari " + fmtSizeID(d.total) + " terpakai";
          mid.appendChild(bar);
          mid.appendChild(qt);
        } else if (d && d.used >= 0) {
          var qt2 = document.createElement("p");
          qt2.className = "quota-text";
          qt2.textContent = fmtSizeID(d.used) + " terpakai";
          mid.appendChild(qt2);
        } else if (d) {
          var qt3 = document.createElement("p");
          qt3.className = "acct-note";
          qt3.textContent = "Kuota tidak tersedia";
          mid.appendChild(qt3);
        } else {
          var qt4 = document.createElement("p");
          qt4.className = "acct-note";
          qt4.textContent = "Memuat info akun...";
          mid.appendChild(qt4);
        }
        var off = document.createElement("button");
        off.type = "button";
        off.className = "acct-btn danger";
        off.textContent = "Putuskan";
        off.addEventListener("click", function () {
          if (confirm("Putuskan " + s + "?")) {
            delete acctData[s];
            renderAccounts();
            try { window.Android.disconnect(s); } catch (e) { /* abaikan */ }
          }
        });
        mid.appendChild(off);
      } else {
        var gbtn = document.createElement("button");
        gbtn.type = "button";
        gbtn.className = "acct-btn ghost";
        gbtn.textContent = "Cara isi";
        gbtn.addEventListener("click", function () { openGuide(s); });
        mid.appendChild(gbtn);
        var on2 = document.createElement("button");
        on2.type = "button";
        on2.className = "acct-btn";
        on2.textContent = "Hubungkan";
        on2.addEventListener("click", function () { tryConnect(s, null); });
        mid.appendChild(on2);
      }
      card.appendChild(av);
      card.appendChild(mid);
      list.appendChild(card);
    });
  }

  // --- FAB + sheet Tambah akun ---
  var addSheetEl = document.getElementById("addSheet");
  fabEl.addEventListener("click", function () {
    var list = document.getElementById("addList");
    list.innerHTML = "";
    var targets = SERVICES.filter(function (s) { return fmConnected().indexOf(s) < 0; });
    if (!targets.length) {
      var p = document.createElement("p");
      p.className = "fm-note";
      p.textContent = "Semua layanan sudah terhubung.";
      list.appendChild(p);
    }
    targets.forEach(function (t) {
      var b = document.createElement("button");
      b.type = "button";
      b.textContent = t;
      b.addEventListener("click", function () {
        closeSheets();
        tryConnect(t, null);
      });
      list.appendChild(b);
    });
    addSheetEl.hidden = false;
  });
  document.getElementById("addCancel").addEventListener("click", closeSheets);

  // --- Tab Cadangan v1.4 (riwayat transfer) ---
  function loadBackup() {
    var arr = [];
    try {
      if (window.Android && window.Android.getTransferLog) {
        arr = JSON.parse(window.Android.getTransferLog() || "[]");
      }
    } catch (e) { arr = []; }
    var list = document.getElementById("backupList");
    var empty = document.getElementById("backupEmpty");
    list.innerHTML = "";
    empty.hidden = arr.length > 0;
    arr.forEach(function (it) {
      var li = document.createElement("li");
      li.className = "bk-row";
      var dot = document.createElement("span");
      dot.className = "bk-dot" + (it.ok ? "" : " fail");
      var mid = document.createElement("div");
      mid.className = "bk-mid";
      var nm = document.createElement("p");
      nm.className = "bk-name";
      nm.textContent = it.file || "(file)";
      var meta = document.createElement("p");
      meta.className = "bk-meta";
      var mode = it.mode === "move" ? "Pindah" : "Salin";
      meta.textContent = mode + ": " + it.src + " → " + it.dst + " · " + fmtDateTime(it.ts) +
        (it.ok ? "" : " · Gagal: " + (it.message || ""));
      mid.appendChild(nm);
      mid.appendChild(meta);
      li.appendChild(dot);
      li.appendChild(mid);
      list.appendChild(li);
    });
  }

  document.getElementById("backupClear").addEventListener("click", function () {
    if (!confirm("Hapus seluruh riwayat transfer?")) return;
    try { if (window.Android && window.Android.clearTransferLog) window.Android.clearTransferLog(); } catch (e) { /* abaikan */ }
    loadBackup();
    showToast("Riwayat dihapus.");
  });

  // --- File Manager v1.3 (kini di tab Berkas) ---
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

  // Dipanggil dari Kotlin (hasil listFiles).
  window.onFilesResult = function (b64) {
    var res = fmB64ToJson(b64);
    var statsEl = document.getElementById("fmStats");
    if (!res.ok) {
      if (res.code === "relogin_google") {
        showToast("Token Google lama (scope drive.file). Ketuk Google Drive untuk login ulang.");
      } else {
        showToast(res.error || "Gagal memuat file.");
      }
      fmNoteEl.textContent = fmServiceNote();
      if (statsEl) statsEl.hidden = true;
      renderFmList([]);
      return;
    }
    fmNoteEl.textContent = fmServiceNote();
    // Header statistik Telegram: jumlah file + total ukuran tersimpan.
    if (statsEl) {
      if (fmService === "Telegram") {
        var files = res.files || [];
        var total = 0;
        files.forEach(function (f) { total += f.size || 0; });
        statsEl.textContent = files.length + " file · total " + fmtSizeID(total) + " tersimpan";
        statsEl.hidden = false;
      } else {
        statsEl.hidden = true;
      }
    }
    fmLastFiles = res.files || [];
    renderFmList(fmLastFiles);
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
    root.addEventListener("click", function () { fmResetSearch(); fmFolder = ""; fmStack = []; fmLoad(); });
    fmCrumbEl.appendChild(root);
    fmStack.forEach(function (cr, i) {
      var sep = document.createElement("span");
      sep.textContent = " / ";
      fmCrumbEl.appendChild(sep);
      var b = document.createElement("button");
      b.type = "button";
      b.textContent = cr.name;
      b.addEventListener("click", function () {
        fmResetSearch();
        fmStack = fmStack.slice(0, i + 1);
        fmFolder = cr.id;
        fmLoad();
      });
      fmCrumbEl.appendChild(b);
    });
  }

  // --- Sorting file v1.7 (pilihan tersimpan, default Nama A–Z) ---
  var FM_SORT_KEY = "rc_fm_sort";
  var fmSort = "name-asc";
  try {
    var savedSort = window.localStorage && localStorage.getItem(FM_SORT_KEY);
    if (savedSort) fmSort = savedSort;
  } catch (e) { /* abaikan */ }
  var fmLastFiles = [];

  function fmExt(name) {
    var n = name || "";
    var i = n.lastIndexOf(".");
    return i >= 0 ? n.slice(i + 1).toLowerCase() : "";
  }
  function fmInList(list, ext) {
    return (" " + list + " ").indexOf(" " + ext + " ") >= 0;
  }
  // Kelompok jenis file: Folder, Gambar, Video, Audio, Dokumen, Arsip, Lainnya.
  function fmTypeGroup(f) {
    if (f.type === "folder") return 0;
    var ext = fmExt(f.name);
    if (fmInList("jpg jpeg png gif webp bmp svg", ext)) return 1;
    if (fmInList("mp4 mkv webm mov avi", ext)) return 2;
    if (fmInList("mp3 wav ogg flac m4a", ext)) return 3;
    if (fmInList("pdf doc docx xls xlsx ppt pptx txt md rtf csv", ext)) return 4;
    if (fmInList("zip rar 7z tar gz bz2", ext)) return 5;
    return 6;
  }
  function fmTime(f) {
    if (!f.modified) return 0;
    var t = new Date(f.modified).getTime();
    return isNaN(t) ? 0 : t;
  }
  function fmCompareName(a, b) {
    return (a.name || "").toLowerCase().localeCompare((b.name || "").toLowerCase());
  }
  function sortFmFiles(files) {
    var arr = files.slice();
    arr.sort(function (a, b) {
      // Folder selalu di atas, lalu urut sesuai pilihan.
      var folderFirst = (a.type === "folder" ? 0 : 1) - (b.type === "folder" ? 0 : 1);
      if (folderFirst !== 0) return folderFirst;
      if (fmSort === "name-desc") return fmCompareName(b, a);
      if (fmSort === "type") {
        var g = fmTypeGroup(a) - fmTypeGroup(b);
        return g !== 0 ? g : fmCompareName(a, b);
      }
      if (fmSort === "size-desc") return (b.size || 0) - (a.size || 0);
      if (fmSort === "size-asc") return (a.size || 0) - (b.size || 0);
      if (fmSort === "date-desc") return fmTime(b) - fmTime(a);
      if (fmSort === "date-asc") return fmTime(a) - fmTime(b);
      return fmCompareName(a, b);
    });
    return arr;
  }

  var fmSortEl = document.getElementById("fmSort");
  if (fmSortEl) {
    fmSortEl.value = fmSort;
    fmSortEl.addEventListener("change", function () {
      fmSort = fmSortEl.value;
      try { if (window.localStorage) localStorage.setItem(FM_SORT_KEY, fmSort); } catch (e) { /* abaikan */ }
      renderFmList(fmLastFiles);
    });
  }

  // --- Pencarian file v1.8 (filter nama di folder yang sedang dibuka) ---
  var fmQuery = "";
  var fmSearchEl = document.getElementById("fmSearch");
  var fmSearchClearEl = document.getElementById("fmSearchClear");
  function fmResetSearch() {
    fmQuery = "";
    if (fmSearchEl) fmSearchEl.value = "";
    if (fmSearchClearEl) fmSearchClearEl.hidden = true;
  }
  if (fmSearchEl) {
    fmSearchEl.addEventListener("input", function () {
      fmQuery = fmSearchEl.value.trim().toLowerCase();
      if (fmSearchClearEl) fmSearchClearEl.hidden = !fmSearchEl.value;
      renderFmList(fmLastFiles);
    });
  }
  if (fmSearchClearEl) {
    fmSearchClearEl.addEventListener("click", function () {
      fmResetSearch();
      renderFmList(fmLastFiles);
      if (fmSearchEl) fmSearchEl.focus();
    });
  }

  function renderFmList(files) {
    files = sortFmFiles(files);
    if (fmQuery) {
      files = files.filter(function (f) { return (f.name || "").toLowerCase().indexOf(fmQuery) >= 0; });
    }
    fmListEl.innerHTML = "";
    fmEmptyEl.hidden = files.length > 0;
    fmEmptyEl.textContent = fmQuery ? "Tidak ada file yang cocok." : "Belum ada file di sini.";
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
          fmResetSearch();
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
    addSheetEl.hidden = true;
    document.getElementById("guideSheet").hidden = true;
    document.getElementById("renameSheet").hidden = true;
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
      fmResetSearch();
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
      } else if (act === "rename") {
        openRenameSheet();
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

  // --- Ganti nama file v1.8 ---
  var renameSheetEl = document.getElementById("renameSheet");
  var renameInputEl = document.getElementById("renameInput");
  function openRenameSheet() {
    if (!fmSelected) return;
    document.getElementById("renameOld").textContent = fmSelected.name;
    renameInputEl.value = fmSelected.name;
    renameSheetEl.hidden = false;
    setTimeout(function () { renameInputEl.focus(); renameInputEl.select(); }, 50);
  }
  document.getElementById("renameSave").addEventListener("click", function () {
    if (!fmSelected) { renameSheetEl.hidden = true; return; }
    var name = renameInputEl.value.trim();
    if (!name) { showToast("Isi nama baru."); return; }
    if (/[/\\]/.test(name)) { showToast("Nama file tidak boleh mengandung / atau \\."); return; }
    if (name === fmSelected.name) { renameSheetEl.hidden = true; return; }
    renameSheetEl.hidden = true;
    if (fmService === "Telegram") {
      showToast("Nama tampilan Telegram diubah (file di server tidak bisa diganti nama).");
    }
    try { window.Android.renameFile(fmService, fmSelected.id, name, false); } catch (e) { /* abaikan */ }
  });
  document.getElementById("renameCancel").addEventListener("click", function () {
    renameSheetEl.hidden = true;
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
  refreshHomeServices();

  // --- Panel progres transfer v1.8 ---
  // Dipanggil dari Kotlin (CloudFiles + DownloadManager) sebagai
  // Base64(JSON): {id, name, phase, done, total, status, message}.
  var tpPanelEl = document.getElementById("transferPanel");
  var tpRows = {};
  function tpSize(n) { return n ? fmtSize(n) : "0 B"; }
  function tpPhaseLabel(p, st) {
    if (st === "done") return "Selesai";
    if (st === "error") return "Gagal";
    if (p === "upload") return "Mengunggah...";
    if (p === "download") return "Mengunduh...";
    return "Transfer...";
  }
  window.onTransferProgress = function (b64) {
    var res = fmB64ToJson(b64);
    if (!res.id) return;
    var row = tpRows[res.id];
    if (!row) {
      var el = document.createElement("div");
      el.className = "tp-row";
      var nm = document.createElement("p");
      nm.className = "tp-name";
      nm.textContent = res.name || "File";
      var meta = document.createElement("p");
      meta.className = "tp-meta";
      var bar = document.createElement("div");
      bar.className = "tp-bar";
      var fill = document.createElement("div");
      fill.className = "tp-fill";
      bar.appendChild(fill);
      el.appendChild(nm);
      el.appendChild(meta);
      el.appendChild(bar);
      tpPanelEl.appendChild(el);
      row = { el: el, metaEl: meta, fillEl: fill };
      tpRows[res.id] = row;
      tpPanelEl.hidden = false;
    }
    var pct = (res.total > 0) ? Math.min(100, Math.round(res.done / res.total * 100)) : -1;
    row.fillEl.style.width = pct >= 0 ? pct + "%" : "100%";
    row.fillEl.classList.toggle("indet", pct < 0 && res.status === "running");
    var meta = tpPhaseLabel(res.phase, res.status);
    if (res.status === "running") {
      meta += " " + tpSize(res.done) + (res.total > 0 ? " dari " + tpSize(res.total) + " (" + pct + "%)" : "");
    } else if (res.message) {
      meta += (res.status === "done" ? " — " : ": ") + res.message;
    }
    row.metaEl.textContent = meta;
    if (res.status === "done" || res.status === "error") {
      row.el.classList.add(res.status === "done" ? "tp-done" : "tp-error");
      var id = res.id;
      var wait = res.status === "done" ? 3000 : 5000;
      setTimeout(function () {
        var r = tpRows[id];
        if (r) { r.el.remove(); delete tpRows[id]; }
        if (tpPanelEl.children.length === 0) tpPanelEl.hidden = true;
      }, wait);
    }
  };

  // --- Animasi latar: grid bergerak + partikel melayang ---
  var canvas = document.getElementById("bg-canvas");
  var ctx = canvas.getContext("2d");
  var W = 0, H = 0, dpr = 1;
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
    // Grid kini CSS (.bg-grid di style.css) — canvas hanya partikel.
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
