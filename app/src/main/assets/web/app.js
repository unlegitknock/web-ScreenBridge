/* ScreenBridge for iPad – served by the phone itself. Home menu → player. */
(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const home = $('home'), player = $('player'), grid = $('playerGrid');
  const stage = $('stage'), video = $('video'), img = $('jpeg'), touch = $('touch');
  const overlay = $('overlay'), ovTitle = $('ovTitle'), ovText = $('ovText'), ovBtn = $('ovBtn'), spinner = $('spinner');
  const banner = $('banner'), statsBox = $('stats'), toastEl = $('toast'), kbd = $('kbd');
  const codeInput = $('codeInput'), codeTiles = $('codeTiles');

  // ================================================================== settings
  const store = {
    get(k, d) { try { const v = localStorage.getItem('sb.' + k); return v === null ? d : JSON.parse(v); } catch (_) { return d; } },
    set(k, v) { try { localStorage.setItem('sb.' + k, JSON.stringify(v)); } catch (_) { /* private browsing */ } },
  };

  // Each setting: shown on the home screen and in the in-player sheet.
  // `lock` names the phone-side limit that can fix the value.
  const SCHEMA = [
    {
      title: 'Display',
      footer: 'Rotating the phone needs “Modify system settings” allowed in the ScreenBridge app.',
      items: [
        { key: 'orient', type: 'seg', label: 'Phone rotation', lock: 'orient', def: 'auto',
          options: [['auto', 'Follow phone'], ['portrait', 'Always portrait'], ['landscape', 'Always landscape']] },
        { key: 'nav', type: 'toggle', label: 'Show navigation buttons', hint: 'Back, Home, Recents and page up/down in the control bar', def: true },
        { key: 'fsOnConnect', type: 'toggle', label: 'Full screen on connect', def: true },
        { key: 'autoReconnect', type: 'toggle', label: 'Auto-reconnect', hint: 'Keeps trying if the connection drops', def: true },
      ],
    },
    {
      title: 'Video',
      footer: 'Values the phone has fixed are locked here. Change them in the ScreenBridge app.',
      items: [
        { key: 'res', type: 'seg', label: 'Resolution', lock: 'res', def: 1080, options: [[480, '480p'], [720, '720p'], [1080, '1080p']] },
        { key: 'fps', type: 'seg', label: 'Frame rate', lock: 'fps', def: 60, options: [[30, '30 fps'], [60, '60 fps']] },
        { key: 'mbps', type: 'seg', label: 'Maximum data rate', lock: 'mbps', def: 8, options: [[4, '4 Mbps'], [8, '8 Mbps'], [12, '12 Mbps'], [20, '20 Mbps']] },
        { key: 'priority', type: 'seg', label: 'When the connection is busy', lock: 'priority', def: 'smooth',
          options: [['smooth', 'Keep it smooth'], ['sharp', 'Keep it sharp']] },
        { key: 'buffer', type: 'seg', label: 'Smoothness buffer', hint: 'A small delay that absorbs Wi-Fi hiccups so the frame rate stays steady. Sound follows the picture.', def: 'balanced',
          options: [['low', 'Lowest delay'], ['balanced', 'Balanced'], ['smooth', 'Smoothest']] },
        { key: 'catchUp', type: 'toggle', label: 'Catch up after long stalls', hint: 'Skips ahead if the picture ever falls far behind', def: true },
        { key: 'video', type: 'seg', label: 'Video mode', hint: 'Compatible works everywhere but is less smooth', def: 'auto',
          options: [['auto', 'Automatic'], ['webrtc', 'Smooth'], ['jpeg', 'Compatible']] },
      ],
    },
    {
      title: 'Sound',
      footer: 'Plays the sound apps make on the phone. Turn up the iPad volume; the phone keeps playing sound too.',
      items: [
        { key: 'audio', type: 'toggle', label: 'Play phone audio', lock: 'audio', def: true },
      ],
    },
    {
      title: 'Touch',
      items: [
        { key: 'touch', type: 'seg', label: 'Touch mode', hint: 'Compatible sends each gesture when you lift your finger', def: 'live',
          options: [['live', 'Live'], ['compat', 'Compatible']] },
        { key: 'stats', type: 'toggle', label: 'Show stream stats', def: false },
      ],
    },
  ];
  const DEFAULTS = {};
  SCHEMA.forEach((s) => s.items.forEach((i) => { DEFAULTS[i.key] = i.def; }));
  const S = {};
  Object.keys(DEFAULTS).forEach((k) => { S[k] = store.get('s.' + k, DEFAULTS[k]); });

  let limits = store.get('limits', null);  // last limits the phone reported

  function lockText(item) {
    if (!limits || !item.lock) return null;
    if (item.lock === 'audio') {
      if (state.audioStatus === 'off') return 'Turned off in the phone app';
      if (state.audioStatus === 'permission') return 'Allow audio capture in the phone app';
      return null;
    }
    if (item.lock === 'orient') {
      if (limits.orient === 'portrait') return 'Set to portrait on phone';
      if (limits.orient === 'landscape') return 'Set to landscape on phone';
      if (limits.orient === 'none') return 'Rotation is off on phone';
      if (limits.canRotate === false) return 'Allow “Modify system settings” on phone';
      return null;
    }
    const v = limits[item.lock];
    if (v === null || v === undefined) return null;
    const opt = item.options.find((o) => o[0] === v);
    return 'Set on phone: ' + (opt ? opt[1] : v);
  }

  const LOCK_SVG = '<svg viewBox="0 0 24 24"><path d="M7.5 11V8a4.5 4.5 0 0 1 9 0v3M6.5 11h11a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1h-11a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1z"/></svg>';

  function renderSettings(container) {
    container.innerHTML = '';
    SCHEMA.forEach((section) => {
      const wrap = document.createElement('div');
      wrap.className = 'group-wrap';
      wrap.innerHTML = '<div class="group-header"></div><div class="group"></div>';
      wrap.querySelector('.group-header').textContent = section.title;
      const group = wrap.querySelector('.group');
      section.items.forEach((item) => {
        const row = document.createElement('div');
        const locked = lockText(item);
        if (item.type === 'toggle') {
          row.className = 'row';
          row.innerHTML = '<div class="row-title"></div><label class="switch"><input type="checkbox"><span></span></label>';
          row.querySelector('.row-title').textContent = item.label;
          if (item.hint) { const sm = document.createElement('small'); sm.textContent = item.hint; row.querySelector('.row-title').appendChild(sm); }
          const input = row.querySelector('input');
          if (locked) {
            row.classList.add('locked');
            const note = document.createElement('small');
            note.className = 'lock-note';
            note.innerHTML = LOCK_SVG;
            note.appendChild(document.createTextNode(locked));
            row.querySelector('.row-title').appendChild(note);
            input.disabled = true;
          }
          input.checked = !!S[item.key] && !locked;
          input.setAttribute('aria-label', item.label);
          input.addEventListener('change', () => setSetting(item.key, input.checked));
        } else {
          row.className = 'row stack' + (locked ? ' locked' : '');
          row.innerHTML = '<div class="row-title"></div><div class="seg" role="radiogroup"></div>';
          const title = row.querySelector('.row-title');
          title.textContent = item.label;
          if (locked) {
            const note = document.createElement('small');
            note.className = 'lock-note';
            note.innerHTML = LOCK_SVG;
            note.appendChild(document.createTextNode(locked));
            title.appendChild(note);
          } else if (item.hint) {
            const sm = document.createElement('small'); sm.textContent = item.hint; title.appendChild(sm);
          }
          const seg = row.querySelector('.seg');
          if (locked) seg.classList.add('disabled');
          const current = locked && limits && item.lock !== 'orient' && limits[item.lock] !== null ? limits[item.lock] : S[item.key];
          item.options.forEach(([value, label]) => {
            const b = document.createElement('button');
            b.type = 'button';
            b.textContent = label;
            b.setAttribute('role', 'radio');
            b.setAttribute('aria-checked', String(value === current));
            if (value === current) b.classList.add('on');
            b.addEventListener('click', () => setSetting(item.key, value));
            seg.appendChild(b);
          });
        }
        group.appendChild(row);
      });
      wrap.appendChild(group);
      if (section.footer) {
        const f = document.createElement('p'); f.className = 'footnote'; f.style.padding = '0 16px'; f.textContent = section.footer;
        wrap.appendChild(f);
      }
      container.appendChild(wrap);
    });
  }

  function renderAllSettings() {
    renderSettings($('homeSettings'));
    if (!$('sheetBackdrop').hidden) renderSettings($('sheetSettings'));
  }

  function setSetting(key, value) {
    S[key] = value;
    store.set('s.' + key, value);
    renderAllSettings();
    if (['res', 'fps', 'mbps', 'priority'].includes(key)) sendQuality();
    if (key === 'orient') sendOrient(value);
    if ((key === 'video' || key === 'buffer') && state.connected) startVideo(S.video === 'jpeg' ? 'jpeg' : 'webrtc', key === 'buffer');
    if (key === 'nav') layout();
    if (key === 'stats') statsBox.hidden = !value;
    if (key === 'audio') { if (value) audioUnlock(); send({ t: 'audio', on: !!value }); updateAudioButton(); }
  }

  // ================================================================== state
  const params = new URLSearchParams(location.search);
  let accessCode = params.get('k') || store.get('code', '');
  if (params.get('k')) store.set('code', params.get('k'));

  const state = {
    ws: null, pc: null, mode: 'none', inPlayer: false, connected: false, gotFrame: false, bye: false,
    retryTimer: null, retryDelay: 1000, rtcTimer: null, lastJpegUrl: null, jpegFrames: 0,
    inputAvailable: true, screenW: 0, screenH: 0, codeRequired: true, quality: null, audioStatus: 'ok',
  };

  // ================================================================== home screen
  function renderCode() {
    const spans = codeTiles.querySelectorAll('span');
    spans.forEach((s, i) => {
      s.textContent = accessCode[i] || '';
      s.classList.toggle('active', document.activeElement === codeInput && i === Math.min(accessCode.length, 5));
    });
  }
  codeInput.value = accessCode;
  codeInput.addEventListener('input', () => {
    accessCode = codeInput.value.replace(/\D/g, '').slice(0, 6);
    codeInput.value = accessCode;
    $('codeError').hidden = true;
    renderCode();
    if (accessCode.length === 6) codeInput.blur();
  });
  codeInput.addEventListener('focus', renderCode);
  codeInput.addEventListener('blur', renderCode);
  renderCode();

  let infoTimer = null;
  async function pollInfo() {
    clearTimeout(infoTimer);
    if (state.inPlayer) return;
    try {
      const r = await fetch('/info.json', { cache: 'no-store' });
      const info = await r.json();
      $('homeDevice').textContent = info.device || 'Your phone';
      state.codeRequired = info.codeRequired !== false;
      $('codeBlock').hidden = !state.codeRequired;
      setHomeStatus(info.streaming ? 'Ready to connect' : 'Not streaming – tap Start in the app', info.streaming ? 'ok' : '');
    } catch (_) {
      setHomeStatus("Can't reach the phone – check the hotspot and that streaming is on", 'bad');
    }
    infoTimer = setTimeout(pollInfo, 3000);
  }
  function setHomeStatus(text, cls) {
    $('homeStatusText').textContent = text;
    const dot = document.querySelector('#homeStatus .dot');
    dot.className = 'dot' + (cls ? ' ' + cls : '');
  }
  function homeMessage(text) {
    const m = $('homeMessage');
    m.textContent = text || '';
    m.hidden = !text;
  }

  $('connectBtn').addEventListener('click', () => {
    if (state.codeRequired && accessCode.length !== 6) {
      codeTiles.classList.remove('shake'); void codeTiles.offsetWidth; codeTiles.classList.add('shake');
      codeInput.focus();
      return;
    }
    store.set('code', accessCode);
    try { history.replaceState(null, '', location.pathname + (accessCode ? '?k=' + accessCode : '')); } catch (_) {}
    if (S.fsOnConnect) enterFullscreen();
    if (S.audio) audioUnlock();   // iOS only starts audio from a tap
    openPlayer();
  });

  function showHome(message) {
    state.inPlayer = false;
    disconnect();
    exitFullscreen();
    player.hidden = true;
    home.hidden = false;
    homeMessage(message);
    renderAllSettings();
    pollInfo();
  }

  function openPlayer() {
    homeMessage('');
    state.inPlayer = true;
    state.gotFrame = false;
    home.hidden = true;
    player.hidden = false;
    statsBox.hidden = !S.stats;
    layout();
    connect();
  }

  // ================================================================== fullscreen
  function isFullscreen() { return !!(document.fullscreenElement || document.webkitFullscreenElement); }
  function enterFullscreen() {
    const el = document.documentElement;
    const fn = el.requestFullscreen || el.webkitRequestFullscreen;
    if (!fn) return false;
    try { const p = fn.call(el); if (p && p.catch) p.catch(() => {}); } catch (_) { return false; }
    return true;
  }
  function exitFullscreen() {
    if (!isFullscreen()) return;
    const fn = document.exitFullscreen || document.webkitExitFullscreen;
    try { const p = fn && fn.call(document); if (p && p.catch) p.catch(() => {}); } catch (_) {}
  }

  // ================================================================== player helpers
  function showOverlay(title, text, opts = {}) {
    ovTitle.textContent = title;
    ovText.textContent = text || '';
    ovText.hidden = !text;
    spinner.classList.toggle('off', !opts.spin);
    ovBtn.hidden = !opts.button;
    if (opts.button) ovBtn.textContent = opts.button;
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
      banner.textContent = 'View only – switch on Remote Control in the ScreenBridge app to use touch and keyboard.';
      banner.hidden = false;
    } else {
      banner.hidden = true;
    }
  }

  // The control bar sits beside the picture – on the side or at the bottom, whichever leaves
  // the phone picture biggest – so it never covers the screen or catches touches.
  function layout() {
    const vw = state.screenW || 9, vh = state.screenH || 19.5;
    const W = window.innerWidth, H = window.innerHeight, T = 62;
    const side = Math.min((W - T) / vw, H / vh);
    const bottom = Math.min(W / vw, (H - T) / vh);
    const useSide = side >= bottom;
    grid.classList.toggle('nav-side', useSide);
    grid.classList.toggle('nav-bottom', !useSide);
    grid.classList.toggle('hide-nav', !S.nav);
  }
  window.addEventListener('resize', layout);

  // ================================================================== audio
  // 20 ms chunks of 48 kHz stereo PCM, scheduled back-to-back with a ~60 ms cushion.
  const audio = { ctx: null, next: 0, chunks: 0, dropped: 0 };
  // How far behind live the picture is shown, so sound can be played exactly that late (1:1).
  // Video delay = Safari's measured buffer + ~25 ms to decode and draw the frame.
  function audioTarget() {
    if (state.mode !== 'webrtc') return 0.06;
    const v = (lat.smooth || (BUFFER_MAX[S.buffer] || 250) / 2) + 25;
    return Math.min(0.6, Math.max(0.04, v / 1000));
  }
  function audioUnlock() {
    try {
      if (!audio.ctx) {
        const AC = window.AudioContext || window.webkitAudioContext;
        if (!AC) return;
        try { audio.ctx = new AC({ latencyHint: 'interactive', sampleRate: 48000 }); } catch (_) { audio.ctx = new AC(); }
        // iOS 16.4+: play even when the ring/silent switch is on silent.
        try { if (navigator.audioSession) navigator.audioSession.type = 'playback'; } catch (_) {}
      }
      if (audio.ctx.state !== 'running') audio.ctx.resume().catch(() => {});
    } catch (_) {}
  }
  function onAudio(buf) {
    if (!S.audio || !audio.ctx || audio.ctx.state !== 'running') return;
    const pcm = new Int16Array(buf, 4);
    const frames = pcm.length >> 1;
    if (!frames) return;
    const ab = audio.ctx.createBuffer(2, frames, 48000);
    const l = ab.getChannelData(0), r = ab.getChannelData(1);
    for (let i = 0, j = 0; i < frames; i++, j += 2) { l[i] = pcm[j] / 32768; r[i] = pcm[j + 1] / 32768; }
    const src = audio.ctx.createBufferSource();
    src.buffer = ab;
    src.connect(audio.ctx.destination);
    const now = audio.ctx.currentTime;
    const target = audioTarget();
    const queued = audio.next - now;
    if (queued < 0.005) {
      // Nothing queued (start, or after silence): start exactly one picture-delay from now.
      audio.next = now + target;
    } else if (queued > target + 0.04) {
      // Sound has drifted >40 ms behind the picture: skip this 20 ms chunk to catch up.
      audio.dropped++;
      return;
    } else if (queued < target - 0.04) {
      // Sound is >40 ms ahead of the picture: wait a little before this chunk.
      audio.next = now + target;
    }
    src.start(audio.next);
    audio.next += ab.duration;
    audio.chunks++;
  }
  function updateAudioButton() {
    const b = $('rkAudio');
    const on = S.audio && state.audioStatus === 'ok';
    b.classList.toggle('muted', !on);
    b.setAttribute('aria-pressed', String(on));
    b.title = on ? 'Mute phone audio' : 'Play phone audio';
  }
  $('rkAudio').addEventListener('click', () => {
    if (state.audioStatus === 'off') { toast('Audio sharing is turned off in the phone app'); return; }
    if (state.audioStatus === 'permission') { toast('Allow audio capture for ScreenBridge on the phone'); return; }
    setSetting('audio', !S.audio);
    toast(S.audio ? 'Phone audio on' : 'Phone audio off');
  });

  // ================================================================== connection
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
    if (!state.gotFrame) showOverlay('Connecting…', '', { spin: true });

    const url = (location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws' + (accessCode ? '?k=' + encodeURIComponent(accessCode) : '');
    let ws;
    try { ws = new WebSocket(url); } catch (_) { onDropped(); return; }
    ws.binaryType = 'arraybuffer';
    state.ws = ws;

    ws.onopen = () => { state.connected = true; state.retryDelay = 1000; };
    ws.onmessage = (ev) => {
      if (typeof ev.data !== 'string') {
        if (new Uint8Array(ev.data, 0, 1)[0] === 1) onAudio(ev.data); else onJpeg(ev.data);
        return;
      }
      let msg; try { msg = JSON.parse(ev.data); } catch (_) { return; }
      onMessage(msg);
    };
    ws.onclose = (ev) => {
      state.ws = null;
      state.connected = false;
      teardownMedia();
      updateBanner();
      if (!state.inPlayer) return;
      if (ev.code === 4001) {
        store.set('code', '');
        showHome('');
        $('codeError').hidden = false;
        codeTiles.classList.remove('shake'); void codeTiles.offsetWidth; codeTiles.classList.add('shake');
        return;
      }
      onDropped();
    };
  }

  function onDropped() {
    if (!state.inPlayer) return;
    if (!S.autoReconnect) {
      showHome(state.bye ? 'Streaming was stopped on the phone.' : 'The connection to the phone was lost.');
      return;
    }
    if (state.bye) showOverlay('Streaming stopped', 'Tap Start in the ScreenBridge app – this page reconnects automatically.', { button: 'Try Again' });
    else showOverlay('Reconnecting…', "Check that the iPad is still on the phone's hotspot.", { spin: true, button: 'Try Again' });
    clearTimeout(state.retryTimer);
    state.retryTimer = setTimeout(connect, state.retryDelay);
    state.retryDelay = Math.min(state.retryDelay * 1.6, 5000);
  }

  function disconnect() {
    clearTimeout(state.retryTimer);
    teardownMedia();
    if (state.ws) { try { state.ws.onclose = null; state.ws.close(); } catch (_) {} state.ws = null; }
    state.connected = false;
  }

  function sendQuality() {
    send({ t: 'quality', res: S.res, fps: S.fps, mbps: S.mbps, priority: S.priority });
  }
  function sendOrient(mode) { send({ t: 'orient', mode }); }

  function onMessage(msg) {
    switch (msg.t) {
      case 'hello':
        document.title = (msg.device || 'Phone') + ' – ScreenBridge';
        $('homeDevice').textContent = msg.device || 'Your phone';
        state.screenW = msg.w; state.screenH = msg.h;
        state.inputAvailable = !!msg.input;
        if (msg.limits) { limits = msg.limits; store.set('limits', limits); renderAllSettings(); }
        state.quality = msg.quality || null;
        layout();
        updateBanner();
        state.audioStatus = msg.audio || 'off';
        renderAllSettings();
        updateAudioButton();
        if (S.audio && state.audioStatus === 'ok') send({ t: 'audio', on: true });
        sendQuality();
        if (!limits || limits.orient === 'ipad') sendOrient(S.orient);
        startVideo(S.video === 'jpeg' ? 'jpeg' : 'webrtc');
        break;
      case 'offer': onOffer(msg.sdp); break;
      case 'ice':
        if (state.pc && msg.candidate) {
          state.pc.addIceCandidate({ candidate: msg.candidate, sdpMid: msg.sdpMid, sdpMLineIndex: msg.sdpMLineIndex }).catch(() => {});
        }
        break;
      case 'rtc':
        if (msg.state === 'failed' && state.mode === 'webrtc') fallbackToJpeg('Smooth video could not connect');
        break;
      case 'quality': state.quality = msg.quality; break;
      case 'audio':
        state.audioStatus = msg.status === 'unavailable' ? 'ok' : msg.status;
        if (msg.status === 'permission') toast('Allow audio capture for ScreenBridge on the phone');
        if (msg.status === 'unavailable') toast("The phone couldn't start audio capture");
        updateAudioButton(); renderAllSettings();
        break;
      case 'orient':
        if (msg.ok === false && msg.reason === 'permission') toast('Allow “Modify system settings” for ScreenBridge on the phone to rotate it');
        else if (msg.ok === false && msg.reason === 'fixed') toast('Rotation is set in the phone app');
        break;
      case 'screen': state.screenW = msg.w; state.screenH = msg.h; layout(); break;
      case 'input': state.inputAvailable = !!msg.available; updateBanner(); break;
      case 'bye': state.bye = true; break;
      case 'shutdown': {
        // The phone says what it will actually do (hotspot/lock need Remote Control on).
        const wanted = state.stopping || {};
        let m = 'Streaming stopped.';
        if (msg.hotspot && msg.lock) m = 'Streaming stopped. The phone is turning off its hotspot and locking – this iPad will disconnect.';
        else if (msg.lock) m = 'Streaming stopped and the phone is locking.';
        if ((wanted.hotspot && !msg.hotspot) || (wanted.lock && !msg.lock)) m += ' Turn on Remote Control in the phone app to also switch off the hotspot and lock it from here.';
        state.stopping = null;
        showHome(m);
        break;
      }
    }
  }

  // ================================================================== video: WebRTC
  function startVideo(mode, quiet) {
    teardownMedia(quiet);
    state.gotFrame = false;
    if (mode === 'jpeg') {
      state.mode = 'jpeg';
      player.classList.add('jpeg');
      send({ t: 'start', mode: 'jpeg' });
      showOverlay('Starting video…', '', { spin: true });
      return;
    }
    state.mode = 'webrtc';
    player.classList.remove('jpeg');
    if (typeof RTCPeerConnection === 'undefined') { fallbackToJpeg('This browser has no WebRTC'); return; }
    send({ t: 'start', mode: 'webrtc', buffer: S.buffer });
    if (!quiet) showOverlay('Starting video…', '', { spin: true });
    clearTimeout(state.rtcTimer);
    state.rtcTimer = setTimeout(() => {
      if (state.mode === 'webrtc' && !state.gotFrame) {
        if (S.video === 'auto') fallbackToJpeg('Smooth video took too long');
        else showOverlay('Waiting for video…', 'Smooth video is not connecting. Try Video mode › Compatible in Settings.', { spin: true });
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
        if (pc === state.pc && pc.connectionState === 'failed') fallbackToJpeg('Smooth video lost its connection');
      };
      await pc.setRemoteDescription({ type: 'offer', sdp });
      await pc.setLocalDescription(await pc.createAnswer());
      send({ t: 'answer', sdp: pc.localDescription.sdp });
    } catch (_) {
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
  }

  function fallbackToJpeg(reason) {
    if (state.mode === 'jpeg') return;
    if (S.video === 'webrtc') {
      showOverlay('Smooth video unavailable', reason + '. Switch Video mode to Compatible in Settings.', {});
      return;
    }
    toast('Using compatible video');
    startVideo('jpeg');
  }

  // ================================================================== video: JPEG fallback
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

  function teardownMedia(keepPicture) {
    clearTimeout(state.rtcTimer);
    if (state.pc) { try { state.pc.close(); } catch (_) {} state.pc = null; }
    // keepPicture: leave the last frame on screen while a catch-up reconnects (no black flash).
    if (video.srcObject && !keepPicture) { try { video.srcObject = null; } catch (_) {} }
    state.mode = 'none';
  }

  // ================================================================== touch → phone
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
    g.id = e.pointerId; g.rect = rect; g.t0 = performance.now();
    try { touch.setPointerCapture(e.pointerId); } catch (_) {}
    if (S.touch === 'live') send({ t: 'down', x: p.x, y: p.y });
    else g.pts = [[p.x, p.y, 0]];
  });
  touch.addEventListener('pointermove', (e) => {
    if (e.pointerId !== g.id) return;
    e.preventDefault();
    const p = norm(e, g.rect);
    if (S.touch === 'live') {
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
    if (S.touch === 'live') {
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

  const clamp = (v) => Math.max(-0.6, Math.min(0.6, v));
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

  document.addEventListener('touchmove', (e) => { if (e.target === touch || e.target === stage) e.preventDefault(); }, { passive: false });
  document.addEventListener('gesturestart', (e) => e.preventDefault());
  document.addEventListener('dblclick', (e) => e.preventDefault());
  touch.addEventListener('contextmenu', (e) => e.preventDefault());

  // ================================================================== buttons
  document.querySelectorAll('[data-nav]').forEach((b) => b.addEventListener('click', () => send({ t: 'nav', a: b.dataset.nav })));

  $('rkRotate').addEventListener('click', () => {
    if (limits && limits.orient !== 'ipad') { toast(limits.orient === 'none' ? 'Rotation is off in the phone app' : 'Rotation is set in the phone app'); return; }
    const landscapeNow = state.screenW > state.screenH;
    sendOrient(landscapeNow ? 'portrait' : 'landscape');
  });
  $('rkFullscreen').addEventListener('click', () => {
    if (isFullscreen()) exitFullscreen();
    else if (!enterFullscreen()) toast('Tip: Share › Add to Home Screen opens ScreenBridge full screen');
  });
  $('rkExit').addEventListener('click', () => showHome(''));

  // Stop / hotspot off / lock
  const stopBackdrop = $('stopBackdrop');
  $('rkPower').addEventListener('click', () => { stopBackdrop.hidden = false; });
  $('stopCancel').addEventListener('click', () => { stopBackdrop.hidden = true; });
  stopBackdrop.addEventListener('click', (e) => { if (e.target === stopBackdrop) stopBackdrop.hidden = true; });
  function requestStop(hotspot, lock) {
    stopBackdrop.hidden = true;
    state.stopping = { hotspot, lock };
    send({ t: 'shutdown', hotspot, lock });
    showOverlay('Stopping…', '', { spin: true });
  }
  $('stopAll').addEventListener('click', () => requestStop(true, true));
  $('stopLock').addEventListener('click', () => requestStop(false, true));
  $('stopOnly').addEventListener('click', () => requestStop(false, false));
  $('ovHome').addEventListener('click', () => showHome(''));
  ovBtn.addEventListener('click', () => { state.retryDelay = 1000; connect(); });

  // Settings sheet
  $('rkSettings').addEventListener('click', () => {
    renderSettings($('sheetSettings'));
    $('sheetBackdrop').hidden = false;
  });
  function closeSheet() { $('sheetBackdrop').hidden = true; }
  $('sheetDone').addEventListener('click', closeSheet);
  $('sheetBackdrop').addEventListener('click', (e) => { if (e.target === $('sheetBackdrop')) closeSheet(); });

  // ================================================================== keyboard
  const FILL = '​​';
  function resetKbd() { kbd.value = FILL; try { kbd.setSelectionRange(FILL.length, FILL.length); } catch (_) {} }
  resetKbd();
  let composing = false;
  $('rkKeyboard').addEventListener('click', () => {
    if (document.activeElement === kbd) { kbd.blur(); return; }
    resetKbd();
    kbd.focus();
  });
  kbd.addEventListener('focus', () => $('rkKeyboard').classList.add('on'));
  kbd.addEventListener('blur', () => $('rkKeyboard').classList.remove('on'));
  kbd.addEventListener('beforeinput', (e) => {
    if (composing || e.inputType === 'insertCompositionText') return;
    switch (e.inputType) {
      case 'insertText': if (e.data) send({ t: 'text', s: e.data }); break;
      case 'insertReplacementText': case 'insertFromPaste': case 'insertFromDrop': {
        const s = (e.dataTransfer && e.dataTransfer.getData('text/plain')) || e.data;
        if (s) send({ t: 'text', s });
        break;
      }
      case 'insertLineBreak': case 'insertParagraph': send({ t: 'key', k: 'Enter' }); break;
      case 'deleteContentBackward': case 'deleteWordBackward': case 'deleteSoftLineBackward': send({ t: 'key', k: 'Backspace' }); break;
      case 'deleteContentForward': send({ t: 'key', k: 'Delete' }); break;
      default: return;
    }
    e.preventDefault();
    resetKbd();
  });
  kbd.addEventListener('compositionstart', () => { composing = true; });
  kbd.addEventListener('compositionend', (e) => { composing = false; if (e.data) send({ t: 'text', s: e.data }); resetKbd(); });
  kbd.addEventListener('input', () => { if (!composing && kbd.value !== FILL) resetKbd(); });
  kbd.addEventListener('keydown', (e) => {
    if (['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Tab', 'Escape', 'Home', 'End', 'PageUp', 'PageDown'].includes(e.key)) {
      e.preventDefault();
      send({ t: 'key', k: e.key });
    }
  });
  document.addEventListener('keydown', (e) => {
    if (!state.inPlayer || document.activeElement === kbd) return;
    if (e.key === 'Escape') { send({ t: 'nav', a: 'back' }); e.preventDefault(); }
    if (e.key === 'PageDown' || e.key === 'PageUp') { send({ t: 'nav', a: e.key === 'PageDown' ? 'pagedown' : 'pageup' }); e.preventDefault(); }
  });

  // ================================================================== latency watch & stats
  // Safari grows its video buffer after a Wi-Fi hiccup and is slow to shrink it again, which
  // feels like "lag that never goes away". We measure how long frames wait in that buffer and,
  // if it stays high, restart the video connection, which starts again from live.
  const BUFFER_MAX = { low: 120, balanced: 250, smooth: 450 };
  const lat = { delay: 0, d0: 0, n0: 0, high: 0, lastReset: 0, frames0: 0, bytes0: 0, fps: 0, mbps: 0, rtt: 0, w: 0, h: 0 };
  let lastJpeg = 0;

  setInterval(async () => {
    if (state.ws && state.ws.readyState === 1) send({ t: 'ping', ts: Date.now() });
    if (!state.inPlayer) return;
    if (state.mode === 'webrtc' && state.pc && state.gotFrame) {
      try {
        const report = await state.pc.getStats();
        report.forEach((s) => {
          if (s.type === 'inbound-rtp' && (s.kind === 'video' || s.mediaType === 'video')) {
            const frames = s.framesDecoded || 0, bytes = s.bytesReceived || 0;
            lat.fps = Math.max(0, frames - lat.frames0); lat.mbps = Math.max(0, (bytes - lat.bytes0) * 8 / 1e6);
            lat.frames0 = frames; lat.bytes0 = bytes;
            lat.w = s.frameWidth || video.videoWidth; lat.h = s.frameHeight || video.videoHeight;
            if (s.jitterBufferDelay !== undefined && s.jitterBufferEmittedCount) {
              const dn = s.jitterBufferEmittedCount - lat.n0;
              if (dn > 0 && lat.n0 > 0) {
                lat.delay = Math.round((s.jitterBufferDelay - lat.d0) / dn * 1000);
                // Smoothed copy for audio, so sound doesn't jump around with every measurement.
                lat.smooth = lat.smooth ? lat.smooth * 0.7 + lat.delay * 0.3 : lat.delay;
              }
              lat.d0 = s.jitterBufferDelay; lat.n0 = s.jitterBufferEmittedCount;
            }
          }
          if (s.type === 'candidate-pair' && s.nominated && s.currentRoundTripTime !== undefined) lat.rtt = Math.round(s.currentRoundTripTime * 1000);
        });
      } catch (_) {}
      // The phone caps the buffer (see BUFFER_MAX); only a delay well past that cap is a stall.
      lat.high = lat.delay > (BUFFER_MAX[S.buffer] || 250) + 250 ? lat.high + 1 : 0;
      const now = Date.now();
      if (S.catchUp && lat.high >= 3 && now - lat.lastReset > 20000) {
        lat.lastReset = now; lat.high = 0; lat.d0 = 0; lat.n0 = 0; lat.delay = 0; lat.smooth = 0;
        toast('Catching up');
        startVideo('webrtc', true);
      }
    }
    if (!S.stats) return;
    const lines = ['mode   ' + (state.mode === 'jpeg' ? 'compatible (slower)' : state.mode === 'webrtc' ? 'smooth (WebRTC)' : '–')];
    if (state.mode === 'webrtc') {
      lines.push('video  ' + lat.w + '×' + lat.h);
      lines.push('fps    ' + lat.fps);
      lines.push('rate   ' + lat.mbps.toFixed(1) + ' Mbps');
      lines.push('buffer ' + lat.delay + ' ms');
      lines.push('wifi   ' + lat.rtt + ' ms round trip');
    } else if (state.mode === 'jpeg') {
      lines.push('video  ' + img.naturalWidth + '×' + img.naturalHeight);
      lines.push('fps    ' + (state.jpegFrames - lastJpeg));
      lastJpeg = state.jpegFrames;
    }
    if (S.audio) lines.push('audio  ' + (audio.ctx ? audio.ctx.state : 'off') + ', ' + Math.round(audioTarget() * 1000) + ' ms behind (matches video), ' + audio.chunks + ' chunks');
    if (state.quality) lines.push('target ' + state.quality.res + 'p ' + state.quality.fps + 'fps ' + state.quality.mbps + 'Mbps');
    statsBox.textContent = lines.join('\n');
  }, 1000);

  // Tiny keep-alive every 100 ms while watching: stops the iPad's and phone's Wi-Fi radios from
  // dozing between frames, which otherwise adds 50–200 ms to the first frame/touch after a pause.
  setInterval(() => {
    if (state.inPlayer && state.ws && state.ws.readyState === 1 && document.visibilityState === 'visible') state.ws.send('{"t":"k"}');
  }, 100);

  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible' && state.inPlayer && S.autoReconnect && (!state.ws || state.ws.readyState > 1)) {
      state.retryDelay = 1000; connect();
    }
  });

  renderAllSettings();
  pollInfo();
})();
