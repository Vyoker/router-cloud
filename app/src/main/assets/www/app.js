(function () {
  "use strict";

  var statusText = document.getElementById("statusText");
  var statusDot = document.getElementById("statusDot");
  var toastEl = document.getElementById("toast");
  var hintEl = document.getElementById("hintText");
  var toastTimer = null;
  var busyTimer = null;

  function showToast(msg) {
    toastEl.textContent = msg;
    toastEl.classList.add("show");
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { toastEl.classList.remove("show"); }, 2600);
  }

  function setStatus(text, busy) {
    statusText.textContent = text;
    statusDot.classList.toggle("busy", !!busy);
  }

  // Dipanggil dari Kotlin nanti saat OAuth sudah jadi.
  window.setStatus = function (text, connected) {
    setStatus(text, false);
    statusDot.style.background = connected ? "#3ddc84" : "#ff5252";
  };

  document.querySelectorAll(".service-btn").forEach(function (btn) {
    btn.addEventListener("click", function () {
      var name = btn.getAttribute("data-service");
      if (btn.classList.contains("connecting")) return;
      btn.classList.add("connecting");
      setStatus("Status: Menghubungkan ke " + name + "...", true);
      hintEl.textContent = "Menghubungkan ke " + name + "...";
      if (busyTimer) clearTimeout(busyTimer);
      busyTimer = setTimeout(function () {
        btn.classList.remove("connecting");
        setStatus("Status: Disconnected", false);
        hintEl.textContent = "Ketuk salah satu layanan untuk menghubungkan.";
        showToast("OAuth " + name + " belum tersedia - segera hadir.");
      }, 1400);
      try {
        if (window.Android && window.Android.connect) window.Android.connect(name);
      } catch (e) { /* WebView tanpa bridge: abaikan */ }
    });
  });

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
