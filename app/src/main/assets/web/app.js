/* ScreenBridge web client – runs in Safari on the iPad, served by the phone itself. */
(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const app = $('app'), stage = $('stage'), video = $('video'), img = $('jpeg'), touch = $('touch');
  const overlay = $('overlay'), ovTitle = $('ovTitle'), ovText = $('ovText'), ovBtn = $('ovBtn'), spinner = $('spinner');
  const codeForm = $('codeForm'), codeInput = $('codeInput');
  const pill = $('statusPill'), statusText = $('statusText'), banner = $('banner'), statsBox = $('stats');
  const menu = $('menu'), toastEl = $('toast'), kbd = $('kbd');

  // ------------------------------------------------------------------ persistent prefs
  const store = {
    get(k, d) { try { const v = localStorage.getItem('sb.' + k); return v === null ? d : v; } catch (_) { return d; } },
    set(k, v) { try { localStorage.setItem('sb.' + k, v); } catch (_) { /* private mode */ } },
  };

  const params = new URLSearchParams(location.search);
  let accessCode = params.get('k') || store.get('code', '');
  if (params.get('k')) store.set('code', params.get('k'));

  const state = {
    ws: null,
    pc: null,
    mode: 'none',              // 'webrtc' | 'jpeg' currently in use
    videoPref: store.get('video', 'auto'),   // auto | webrtc | jpeg
    touchMode: store.get('touch', ''),        // '' = use phone's default
    phoneTouchDefault: 'live',
    inputAvailable: true,
    screenW: 0, screenH: 0,
    connected: false,
    gotFrame: false,
    bye: false,
    retryTimer: null,
    retryDelay: 1000,
    rtcTimer: null,
    lastJpegUrl: null,
    showStats: false,
    jpegFrames: 0,
  };

  // ------------------------------------------------------------------ UI helpers
  function setPill(text, cls) {
    statusText.textContent = text;
    pill.classList.remove('good', 'bad');
    if (cls) pill.classList.add(cls);
  }

  function showOverlay(title, text, opts = {}) {
    ovTitle.textContent = title;
    ovText.textContent = text || '';
    spinner.classList.toggle('off', !opts.spin);
    ovBtn.hidden = !opts.button;
    if (opts.button) ovBtn.textContent = opts.button;
    codeForm.hidden = !opts.code;
    overlay.classList.remove('hidden');
  }
  function hideOverlay() { overlay.classList.add('hidden'); }

  let toastTimer = null;
  function toast(msg) {
    toastEl.textContent = msg;
    toastEl.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { toastEl.hidden = true; }, 2600);
  }

  function updateBanner() {
    if (state.connected && !state.inputAvailable) {
      banner.textContent = 'View only – turn on “Remote control” in the ScreenBridge app to use touch and keyboard.';
      banner.hidden = false;
    } else {
      banner.hidden = true;
    }
  }

  function layout() {
    // Put Android buttons at the side when the iPad is wider than the phone picture needs.
    const portraitPhone = (state.screenH || 16) >= (state.screenW || 9);
    const landscapeView = window.innerWidth > window.innerHeight;
    app.classList.toggle('nav-side', landscapeView && portraitPhone);
    app.classList.toggle('nav-bottom', !(landscapeView && portraitPhone));
  }
  window.addEventListener('resize', layout);
  window.addEventListener('orientationchange', () => setTimeout(layout, 200));

  function touchMode() { return state.touchMode || state.phoneTouchDefault || 'live'; }

  function refreshMenu() {
    document.querySelectorAll('.seg[data-setting="video"] button').forEach((b) => b.classList.toggle('on', b.dataset.value === state.videoPref));
    document.querySelectorAll('.seg[data-setting="touch"] button').forEach((b) => b.classList.toggle('on', b.dataset.value === touchMode()));
    $('statsBtn').textContent = state.showStats ? 'Hide stats' : 'Show stats';
  }

  // ------------------------------------------------------------------ connection
  function send(obj) {
    const ws = state.ws;
    if (ws && ws.readyState === 1) ws.send(JSON.stringify(obj));
  }

  function connect() {
    clearTimeout(state.retryTimer);
    teardownMedia();
    if (state.ws) { try { state.ws.onclose = null; state.ws.close(); } catch (_) {} }
    state.connected = false;
    state.bye = false;
    setPill('Connecting…');
    if (!state.gotFrame) showOverlay('Connecting to your phone…', "Make sure this iPad is connected to the phone's hotspot.", { spin: true });

    const url = (location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws' + (accessCode ? '?k=' + encodeURIComponent(accessCode) : '');
    let ws;
    try { ws = new WebSocket(url); } catch (_) { scheduleRetry(); return; }
    ws.binaryType = 'arraybuffer';
    state.ws = ws;

    ws.onopen = () => {
      state.connected = true;
      state.retryDelay = 1000;
      setPill('Connected', 'good');
    };
    ws.onmessage = (ev) => {
      if (typeof ev.data !== 'string') { onJpeg(ev.data); return; }
      let msg; try { msg = JSON.parse(ev.data); } catch (_) { return; }
      onMessage(msg);
    };
    ws.onclose = (ev) => {
      state.ws = null;
      state.connected = false;
      teardownMedia();
      updateBanner();
      if (ev.code === 4001) {
        setPill('Code needed', 'bad');
        showOverlay('Enter the access code', 'You can find the 6-digit code in the ScreenBridge app on your phone.', { code: true });
        setTimeout(() => codeInput.focus(), 50);
        return;
      }
      if (state.bye) {
        setPill('Stopped', 'bad');
        showOverlay('Streaming stopped', 'Streaming was stopped on the phone. Tap Start in the app – this page reconnects automatically.', { button: 'Reconnect now' });
      } else {
        setPill('Reconnecting…', 'bad');
        showOverlay('Connection lost', 'Trying to reconnect… Check that the iPad is still on the phone\'s hotspot and the phone screen is on.', { spin: true, button: 'Reconnect now' });
      }
      scheduleRetry();
    };
  }

  function scheduleRetry() {
    clearTimeout(state.retryTimer);
    state.retryTimer = setTimeout(connect, state.retryDelay);
    state.retryDelay = Math.min(state.retryDelay * 1.6, 5000);
  }

  function onMessage(msg) {
    switch (msg.t) {
      case 'hello':
        $('deviceName').textContent = msg.device || 'Android phone';
        document.title = (msg.device || 'Phone') + ' – ScreenBridge';
        state.screenW = msg.w; state.screenH = msg.h;
        state.inputAvailable = !!msg.input;
        state.phoneTouchDefault = msg.touch || 'live';
        refreshMenu();
        layout();
        updateBanner();
        startVideo(state.videoPref === 'jpeg' ? 'jpeg' : 'webrtc');
        break;
      case 'offer': onOffer(msg.sdp); break;
      case 'ice':
        if (state.pc && msg.candidate) {
          state.pc.addIceCandidate({ candidate: msg.candidate, sdpMid: msg.sdpMid, sdpMLineIndex: msg.sdpMLineIndex }).catch(() => {});
        }
        break;
      case 'rtc':
        if (msg.state === 'failed' && state.mode === 'webrtc') fallbackToJpeg('Smooth video could not connect');
        if (msg.state === 'disconnected' && state.mode === 'webrtc') setPill('Weak connection…', 'bad');
        if (msg.state === 'connected' && state.mode === 'webrtc') setPill('Connected', 'good');
        break;
      case 'screen':
        state.screenW = msg.w; state.screenH = msg.h; layout();
        break;
      case 'input':
        state.inputAvailable = !!msg.available; updateBanner();
        break;
      case 'bye':
        state.bye = true;
        break;
      case 'pong':
        break;
    }
  }

  // ------------------------------------------------------------------ video: WebRTC
  function startVideo(mode) {
    teardownMedia();
    state.gotFrame = false;
    if (mode === 'jpeg') {
      state.mode = 'jpeg';
      app.classList.add('jpeg');
      send({ t: 'start', mode: 'jpeg' });
      showOverlay('Starting compatibility video…', '', { spin: true });
      return;
    }
    state.mode = 'webrtc';
    app.classList.remove('jpeg');
    if (typeof RTCPeerConnection === 'undefined') { fallbackToJpeg('This browser has no WebRTC'); return; }
    send({ t: 'start', mode: 'webrtc' });
    showOverlay('Starting video…', '', { spin: true });
    clearTimeout(state.rtcTimer);
    state.rtcTimer = setTimeout(() => {
      if (state.mode === 'webrtc' && !state.gotFrame) {
        if (state.videoPref === 'auto') fallbackToJpeg('Smooth video took too long');
        else showOverlay('Waiting for video…', 'Smooth video is not connecting. Try “Compatible” in the ⋯ menu.', { spin: true, button: 'Use compatible mode' });
      }
    }, 7000);
  }

  async function onOffer(sdp) {
    if (state.mode !== 'webrtc') return;
    try {
      const pc = new RTCPeerConnection({ iceServers: [], bundlePolicy: 'max-bundle' });
      state.pc = pc;
      pc.ontrack = (e) => {
        const stream = (e.streams && e.streams[0]) || new MediaStream([e.track]);
        if (video.srcObject !== stream) video.srcObject = stream;
        video.play().catch(() => {});
        try {
          if ('playoutDelayHint' in e.receiver) e.receiver.playoutDelayHint = 0;
          if ('jitterBufferTarget' in e.receiver) e.receiver.jitterBufferTarget = 0;
        } catch (_) {}
      };
      pc.onicecandidate = (e) => {
        if (e.candidate && e.candidate.candidate) {
          send({ t: 'ice', candidate: e.candidate.candidate, sdpMid: e.candidate.sdpMid, sdpMLineIndex: e.candidate.sdpMLineIndex });
        }
      };
      pc.onconnectionstatechange = () => {
        if (pc !== state.pc) return;
        if (pc.connectionState === 'failed') fallbackToJpeg('Smooth video lost its connection');
      };
      await pc.setRemoteDescription({ type: 'offer', sdp });
      const answer = await pc.createAnswer();
      await pc.setLocalDescription(answer);
      send({ t: 'answer', sdp: pc.localDescription.sdp });
    } catch (err) {
      fallbackToJpeg('Smooth video is not supported here');
    }
  }

  video.addEventListener('playing', () => { if (state.mode === 'webrtc') onFirstFrame(); });
  video.addEventListener('resize', () => { if (video.videoWidth) { state.screenW = video.videoWidth; state.screenH = video.videoHeight; layout(); } });

  function onFirstFrame() {
    if (state.gotFrame) return;
    state.gotFrame = true;
    clearTimeout(state.rtcTimer);
    hideOverlay();
    setPill(state.mode === 'jpeg' ? 'Connected · compatible' : 'Connected', 'good');
  }

  function fallbackToJpeg(reason) {
    if (state.mode === 'jpeg') return;
    if (state.videoPref === 'webrtc') {
      showOverlay('Smooth video unavailable', reason + '. Switch to compatibility mode in the ⋯ menu.', { button: 'Use compatible mode' });
      return;
    }
    toast('Using compatibility mode');
    startVideo('jpeg');
  }

  // ------------------------------------------------------------------ video: JPEG fallback
  function onJpeg(buf) {
    if (state.mode !== 'jpeg') { send({ t: 'ack' }); return; }
    const url = URL.createObjectURL(new Blob([buf], { type: 'image/jpeg' }));
    img.onload = () => {
      if (state.lastJpegUrl) URL.revokeObjectURL(state.lastJpegUrl);
      state.lastJpegUrl = url;
      state.jpegFrames++;
      if (img.naturalWidth) { state.screenW = img.naturalWidth; state.screenH = img.naturalHeight; }
      onFirstFrame();
      send({ t: 'ack' });
    };
    img.onerror = () => { URL.revokeObjectURL(url); send({ t: 'ack' }); };
    img.src = url;
  }

  function teardownMedia() {
    clearTimeout(state.rtcTimer);
    if (state.pc) { try { state.pc.close(); } catch (_) {} state.pc = null; }
    if (video.srcObject) { try { video.srcObject = null; } catch (_) {} }
    state.mode = 'none';
  }

  // ------------------------------------------------------------------ touch → phone
  function contentRect() {
    const r = stage.getBoundingClientRect();
    const vw = (state.mode === 'jpeg' ? img.naturalWidth : video.videoWidth) || state.screenW || 9;
    const vh = (state.mode === 'jpeg' ? img.naturalHeight : video.videoHeight) || state.screenH || 19.5;
    const scale = Math.min(r.width / vw, r.height / vh);
    const w = vw * scale, h = vh * scale;
    return { left: r.left + (r.width - w) / 2, top: r.top + (r.height - h) / 2, width: w, height: h };
  }

  function norm(e, rect) {
    const x = (e.clientX - rect.left) / rect.width;
    const y = (e.clientY - rect.top) / rect.height;
    return { x: Math.min(1, Math.max(0, x)), y: Math.min(1, Math.max(0, y)), inside: x >= 0 && x <= 1 && y >= 0 && y <= 1 };
  }

  const g = { id: null, rect: null, pts: [], t0: 0, pendingMove: null, raf: 0 };

  function flushMove() {
    g.raf = 0;
    if (g.pendingMove) { send({ t: 'move', x: g.pendingMove.x, y: g.pendingMove.y }); g.pendingMove = null; }
  }

  touch.addEventListener('pointerdown', (e) => {
    if (g.id !== null || !state.gotFrame) return;
    if (e.pointerType === 'mouse' && e.button !== 0) return;
    const rect = contentRect();
    const p = norm(e, rect);
    if (!p.inside) return;
    e.preventDefault();
    closeMenu();
    g.id = e.pointerId; g.rect = rect; g.t0 = performance.now();
    try { touch.setPointerCapture(e.pointerId); } catch (_) {}
    if (touchMode() === 'live') send({ t: 'down', x: p.x, y: p.y });
    else g.pts = [[p.x, p.y, 0]];
  });

  touch.addEventListener('pointermove', (e) => {
    if (e.pointerId !== g.id) return;
    e.preventDefault();
    const p = norm(e, g.rect);
    if (touchMode() === 'live') {
      g.pendingMove = p;
      if (!g.raf) g.raf = requestAnimationFrame(flushMove);
    } else {
      const t = Math.round(performance.now() - g.t0);
      const last = g.pts[g.pts.length - 1];
      if (t - last[2] >= 12) g.pts.push([p.x, p.y, t]);
    }
  });

  function endPointer(e) {
    if (e.pointerId !== g.id) return;
    e.preventDefault();
    const p = norm(e, g.rect);
    if (touchMode() === 'live') {
      if (g.raf) { cancelAnimationFrame(g.raf); flushMove(); }
      send({ t: 'up', x: p.x, y: p.y });
    } else {
      const t = Math.round(performance.now() - g.t0);
      g.pts.push([p.x, p.y, Math.max(t, 1)]);
      let pts = g.pts;
      if (pts.length > 80) { const step = pts.length / 80; pts = Array.from({ length: 80 }, (_, i) => pts[Math.floor(i * step)]).concat([g.pts[g.pts.length - 1]]); }
      send({ t: 'gesture', pts });
    }
    g.id = null;
  }
  touch.addEventListener('pointerup', endPointer);
  touch.addEventListener('pointercancel', endPointer);

  // Trackpad / mouse wheel → swipe
  let wheelAcc = { dx: 0, dy: 0, timer: 0, x: 0.5, y: 0.5 };
  touch.addEventListener('wheel', (e) => {
    e.preventDefault();
    const rect = contentRect();
    const p = norm(e, rect);
    wheelAcc.x = p.x; wheelAcc.y = p.y;
    wheelAcc.dx += e.deltaX / rect.height; wheelAcc.dy += e.deltaY / rect.height;
    if (!wheelAcc.timer) {
      wheelAcc.timer = setTimeout(() => {
        send({ t: 'scroll', x: wheelAcc.x, y: wheelAcc.y, dx: clamp(wheelAcc.dx), dy: clamp(wheelAcc.dy) });
        wheelAcc = { dx: 0, dy: 0, timer: 0, x: wheelAcc.x, y: wheelAcc.y };
      }, 90);
    }
  }, { passive: false });
  const clamp = (v) => Math.max(-0.6, Math.min(0.6, v));

  // Stop Safari from scrolling / zooming the page.
  document.addEventListener('touchmove', (e) => { if (e.target === touch || e.target === stage) e.preventDefault(); }, { passive: false });
  document.addEventListener('gesturestart', (e) => e.preventDefault());
  document.addEventListener('dblclick', (e) => e.preventDefault());
  touch.addEventListener('contextmenu', (e) => e.preventDefault());

  // ------------------------------------------------------------------ Android buttons
  document.querySelectorAll('[data-nav]').forEach((b) => {
    b.addEventListener('click', () => {
      send({ t: 'nav', a: b.dataset.nav });
      if (b.closest('#menu')) closeMenu();
    });
  });

  // ------------------------------------------------------------------ keyboard
  // A hidden textarea receives typing; it always holds two placeholder characters so that
  // Backspace still produces an event when "empty".
  const FILL = '​​';
  function resetKbd() {
    kbd.value = FILL;
    try { kbd.setSelectionRange(FILL.length, FILL.length); } catch (_) {}
  }
  resetKbd();
  let composing = false;

  $('kbdBtn').addEventListener('click', () => {
    if (document.activeElement === kbd) { kbd.blur(); return; }
    resetKbd();
    kbd.focus();
  });
  kbd.addEventListener('focus', () => $('kbdBtn').classList.add('on'));
  kbd.addEventListener('blur', () => $('kbdBtn').classList.remove('on'));

  kbd.addEventListener('beforeinput', (e) => {
    if (composing || e.inputType === 'insertCompositionText') return;
    switch (e.inputType) {
      case 'insertText':
        if (e.data) send({ t: 'text', s: e.data });
        break;
      case 'insertReplacementText':
      case 'insertFromPaste':
      case 'insertFromDrop': {
        const s = (e.dataTransfer && e.dataTransfer.getData('text/plain')) || e.data;
        if (s) send({ t: 'text', s });
        break;
      }
      case 'insertLineBreak':
      case 'insertParagraph':
        send({ t: 'key', k: 'Enter' });
        break;
      case 'deleteContentBackward':
      case 'deleteWordBackward':
      case 'deleteSoftLineBackward':
        send({ t: 'key', k: 'Backspace' });
        break;
      case 'deleteContentForward':
        send({ t: 'key', k: 'Delete' });
        break;
      default:
        return;
    }
    e.preventDefault();
    resetKbd();
  });
  kbd.addEventListener('compositionstart', () => { composing = true; });
  kbd.addEventListener('compositionend', (e) => {
    composing = false;
    if (e.data) send({ t: 'text', s: e.data });
    resetKbd();
  });
  kbd.addEventListener('input', () => { if (!composing && kbd.value !== FILL) resetKbd(); });
  kbd.addEventListener('keydown', (e) => {
    const k = e.key;
    if (['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Tab', 'Escape', 'Home', 'End'].includes(k)) {
      e.preventDefault();
      send({ t: 'key', k });
    }
  });
  // Hardware keyboard shortcuts when not typing.
  document.addEventListener('keydown', (e) => {
    if (document.activeElement === kbd || document.activeElement === codeInput) return;
    if (e.key === 'Escape') { send({ t: 'nav', a: 'back' }); e.preventDefault(); }
  });

  // ------------------------------------------------------------------ toolbar & menu
  function isFullscreen() { return !!(document.fullscreenElement || document.webkitFullscreenElement); }
  $('fsBtn').addEventListener('click', () => {
    const el = document.documentElement;
    if (isFullscreen()) {
      (document.exitFullscreen || document.webkitExitFullscreen || (() => {})).call(document);
    } else if (el.requestFullscreen || el.webkitRequestFullscreen) {
      const p = (el.requestFullscreen || el.webkitRequestFullscreen).call(el);
      if (p && p.catch) p.catch(() => toast('Tip: Share → Add to Home Screen for full screen'));
    } else {
      toast('Tip: Share → Add to Home Screen for full screen');
    }
  });

  function closeMenu() { menu.hidden = true; $('menuBtn').classList.remove('on'); }
  $('menuBtn').addEventListener('click', (e) => {
    e.stopPropagation();
    menu.hidden = !menu.hidden;
    $('menuBtn').classList.toggle('on', !menu.hidden);
    refreshMenu();
  });
  document.addEventListener('pointerdown', (e) => {
    if (!menu.hidden && !menu.contains(e.target) && e.target !== $('menuBtn') && !$('menuBtn').contains(e.target)) closeMenu();
  });

  document.querySelectorAll('.seg button').forEach((b) => {
    b.addEventListener('click', () => {
      const setting = b.parentElement.dataset.setting, value = b.dataset.value;
      if (setting === 'video') {
        state.videoPref = value; store.set('video', value);
        if (state.connected) startVideo(value === 'jpeg' ? 'jpeg' : 'webrtc');
      } else if (setting === 'touch') {
        state.touchMode = value; store.set('touch', value);
      }
      refreshMenu();
    });
  });

  $('statsBtn').addEventListener('click', () => {
    state.showStats = !state.showStats;
    statsBox.hidden = !state.showStats;
    refreshMenu();
  });
  $('reconnectBtn').addEventListener('click', () => { closeMenu(); state.retryDelay = 1000; connect(); });
  pill.addEventListener('click', () => { state.showStats = !state.showStats; statsBox.hidden = !state.showStats; refreshMenu(); });

  ovBtn.addEventListener('click', () => {
    if (ovBtn.textContent === 'Use compatible mode') {
      state.videoPref = 'jpeg'; store.set('video', 'jpeg'); refreshMenu();
      startVideo('jpeg');
    } else {
      state.retryDelay = 1000; connect();
    }
  });

  codeForm.addEventListener('submit', (e) => {
    e.preventDefault();
    const c = codeInput.value.replace(/\D/g, '');
    if (c.length < 6) { codeInput.focus(); return; }
    accessCode = c; store.set('code', c);
    try { history.replaceState(null, '', location.pathname + '?k=' + c); } catch (_) {}
    codeInput.blur();
    connect();
  });

  // ------------------------------------------------------------------ stats
  let lastFrames = 0, lastBytes = 0, lastJpeg = 0;
  setInterval(async () => {
    if (state.ws && state.ws.readyState === 1) send({ t: 'ping', ts: Date.now() });
    if (!state.showStats) return;
    const lines = [];
    lines.push('mode   ' + (state.mode === 'jpeg' ? 'compatible (JPEG)' : state.mode === 'webrtc' ? 'smooth (WebRTC)' : '–'));
    if (state.mode === 'webrtc' && state.pc) {
      try {
        const report = await state.pc.getStats();
        report.forEach((s) => {
          if (s.type === 'inbound-rtp' && (s.kind === 'video' || s.mediaType === 'video')) {
            const frames = s.framesDecoded || 0, bytes = s.bytesReceived || 0;
            lines.push('video  ' + (s.frameWidth || video.videoWidth) + '×' + (s.frameHeight || video.videoHeight));
            lines.push('fps    ' + (frames - lastFrames));
            lines.push('rate   ' + ((bytes - lastBytes) * 8 / 1e6).toFixed(1) + ' Mbps');
            lastFrames = frames; lastBytes = bytes;
          }
          if (s.type === 'candidate-pair' && s.nominated && s.currentRoundTripTime !== undefined) {
            lines.push('rtt    ' + Math.round(s.currentRoundTripTime * 1000) + ' ms');
          }
        });
      } catch (_) {}
    } else if (state.mode === 'jpeg') {
      lines.push('video  ' + img.naturalWidth + '×' + img.naturalHeight);
      lines.push('fps    ' + (state.jpegFrames - lastJpeg));
      lastJpeg = state.jpegFrames;
    }
    lines.push('touch  ' + touchMode());
    statsBox.textContent = lines.join('\n');
  }, 1000);

  // When Safari comes back to the foreground, reconnect quickly if needed.
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible' && (!state.ws || state.ws.readyState > 1)) { state.retryDelay = 1000; connect(); }
  });

  layout();
  refreshMenu();
  connect();
})();
