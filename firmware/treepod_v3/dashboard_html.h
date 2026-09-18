// Auto-generated header containing embedded HTML5 dashboard
#ifndef DASHBOARD_HTML_H
#define DASHBOARD_HTML_H

static const char DASHBOARD_HTML[] PROGMEM = R"rawliteral(
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>Treepod V3 | Live Telemetry & Cloud Camera Dashboard</title>
  <style>
    :root {
      --bg: #070b14;
      --card-bg: rgba(15, 23, 42, 0.85);
      --card-border: rgba(56, 189, 248, 0.2);
      --text: #f8fafc;
      --text-muted: #94a3b8;
      --primary: #38bdf8;
      --accent: #10b981;
      --warn: #f59e0b;
      --danger: #ef4444;
      --pitch: #818cf8;
      --roll: #f472b6;
    }
    * { box-sizing: border-box; margin: 0; padding: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; }
    body {
      background: radial-gradient(circle at 50% 0%, #1e293b 0%, var(--bg) 80%);
      color: var(--text);
      min-height: 100vh;
      display: flex;
      flex-direction: column;
      align-items: center;
      padding: 16px;
    }
    .header {
      width: 100%;
      max-width: 960px;
      display: flex;
      justify-content: space-between;
      align-items: center;
      margin-bottom: 16px;
      padding: 12px 20px;
      background: var(--card-bg);
      backdrop-filter: blur(16px);
      border: 1px solid var(--card-border);
      border-radius: 16px;
      box-shadow: 0 10px 25px -5px rgba(0,0,0,0.5);
    }
    .logo-box { display: flex; align-items: center; gap: 12px; }
    .logo-icon {
      width: 38px; height: 38px; border-radius: 10px;
      background: linear-gradient(135deg, var(--primary), var(--accent));
      display: flex; align-items: center; justify-content: center;
      font-weight: 900; font-size: 19px; color: #000;
      box-shadow: 0 0 15px rgba(56, 189, 248, 0.4);
    }
    .title h1 { font-size: 18px; font-weight: 700; letter-spacing: 0.5px; }
    .title p { font-size: 11px; color: var(--text-muted); }
    .header-right { display: flex; align-items: center; gap: 10px; }
    .badge {
      display: flex; align-items: center; gap: 6px;
      padding: 5px 12px; border-radius: 9999px;
      font-size: 11px; font-weight: 700;
      background: rgba(16, 185, 129, 0.15); color: #34d399;
      border: 1px solid rgba(16, 185, 129, 0.3);
    }
    .badge.offline {
      background: rgba(239, 68, 68, 0.15); color: #f87171;
      border-color: rgba(239, 68, 68, 0.3);
    }
    .badge.http {
      background: rgba(56, 189, 248, 0.15); color: #38bdf8;
      border-color: rgba(56, 189, 248, 0.3);
    }
    .badge .dot {
      width: 8px; height: 8px; border-radius: 50%;
      background: currentColor; box-shadow: 0 0 10px currentColor;
    }
    .wifi-hint {
      width: 100%;
      max-width: 960px;
      background: rgba(30, 41, 59, 0.7);
      border: 1px solid rgba(148, 163, 184, 0.2);
      border-radius: 12px;
      padding: 10px 16px;
      margin-bottom: 16px;
      font-size: 12px;
      color: var(--text-muted);
      display: flex;
      justify-content: space-between;
      align-items: center;
    }
    .wifi-hint strong { color: var(--primary); }
    .grid {
      width: 100%;
      max-width: 960px;
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: 16px;
      margin-bottom: 16px;
    }
    @media (max-width: 768px) { .grid { grid-template-columns: 1fr; } }
    .card {
      background: var(--card-bg);
      backdrop-filter: blur(16px);
      border: 1px solid var(--card-border);
      border-radius: 20px;
      padding: 20px;
      box-shadow: 0 10px 30px -5px rgba(0,0,0,0.5);
      display: flex;
      flex-direction: column;
      position: relative;
      overflow: hidden;
    }
    .card-full {
      width: 100%;
      max-width: 960px;
      margin-bottom: 16px;
    }
    .card-title {
      font-size: 12px;
      font-weight: 700;
      letter-spacing: 1px;
      color: var(--text-muted);
      text-transform: uppercase;
      display: flex;
      justify-content: space-between;
      align-items: center;
      margin-bottom: 14px;
    }
    .hero-metric {
      display: flex;
      align-items: baseline;
      gap: 8px;
      margin: 8px 0;
    }
    .hero-val {
      font-size: 58px;
      font-weight: 800;
      letter-spacing: -1px;
      color: #fff;
      font-variant-numeric: tabular-nums;
      line-height: 1;
    }
    .hero-unit {
      font-size: 24px;
      font-weight: 600;
      color: var(--primary);
    }
    .metric-sub {
      font-size: 13px;
      color: var(--text-muted);
      margin-bottom: 16px;
      font-variant-numeric: tabular-nums;
    }
    .progress-bar-bg {
      width: 100%;
      height: 8px;
      background: rgba(255,255,255,0.08);
      border-radius: 9999px;
      overflow: hidden;
      margin-bottom: 12px;
    }
    .progress-bar-fill {
      height: 100%;
      width: 0%;
      background: linear-gradient(90deg, #0284c7, #38bdf8);
      border-radius: 9999px;
      transition: width 0.1s ease-out;
      box-shadow: 0 0 12px rgba(56, 189, 248, 0.5);
    }
    .stats-row {
      display: flex;
      justify-content: space-between;
      font-size: 12px;
      color: var(--text-muted);
    }
    .stats-row span strong { color: var(--text); }

    /* Horizon Visualizer */
    .horizon-container {
      width: 100%;
      height: 160px;
      border-radius: 14px;
      overflow: hidden;
      position: relative;
      background: #0284c7;
      border: 1px solid rgba(255,255,255,0.1);
      box-shadow: inset 0 0 20px rgba(0,0,0,0.6);
    }
    .horizon-sky {
      position: absolute;
      width: 200%;
      height: 200%;
      top: -50%;
      left: -50%;
      background: linear-gradient(180deg, #0369a1 0%, #38bdf8 50%, #854d0e 50%, #713f12 100%);
      transform-origin: center center;
      transition: transform 0.05s linear;
    }
    .horizon-reticle {
      position: absolute;
      top: 50%;
      left: 50%;
      width: 50px;
      height: 50px;
      transform: translate(-50%, -50%);
      border: 2px solid rgba(255,255,255,0.9);
      border-radius: 50%;
      box-shadow: 0 0 10px rgba(0,0,0,0.6);
      pointer-events: none;
    }
    .horizon-reticle::before, .horizon-reticle::after {
      content: '';
      position: absolute;
      background: rgba(255,255,255,0.9);
      box-shadow: 0 0 8px rgba(0,0,0,0.6);
    }
    .horizon-reticle::before { width: 18px; height: 2px; top: 23px; left: -18px; }
    .horizon-reticle::after { width: 18px; height: 2px; top: 23px; right: -18px; }
    .angle-row {
      display: grid;
      grid-template-columns: 1fr 1fr 1fr;
      gap: 10px;
      margin-top: 14px;
    }
    .angle-card {
      background: rgba(255,255,255,0.04);
      border: 1px solid rgba(255,255,255,0.06);
      border-radius: 12px;
      padding: 10px 14px;
    }
    .angle-label { font-size: 11px; font-weight: 600; color: var(--text-muted); }
    .angle-val { font-size: 24px; font-weight: 700; color: #fff; margin-top: 2px; font-variant-numeric: tabular-nums; }
    .angle-val.pitch { color: #818cf8; }
    .angle-val.roll { color: #f472b6; }
    .accel-row {
      width: 100%;
      display: flex;
      justify-content: space-between;
      font-size: 11px;
      color: var(--text-muted);
      margin-top: 10px;
    }
    .accel-val { color: #e2e8f0; font-weight: 600; font-variant-numeric: tabular-nums; }

    /* Camera Stream Card */
    .cam-frame {
      position: relative;
      width: 100%;
      height: 380px;
      background: #020617;
      border-radius: 16px;
      overflow: hidden;
      display: flex;
      align-items: center;
      justify-content: center;
      border: 1px solid rgba(255,255,255,0.1);
      box-shadow: inset 0 0 30px rgba(0,0,0,0.8);
    }
    .cam-img {
      width: 100%;
      height: 100%;
      object-fit: contain;
      transition: opacity 0.2s ease;
    }
    .cam-placeholder {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: 12px;
      color: var(--text-muted);
      font-size: 13px;
    }
    .cam-placeholder .cam-icon {
      font-size: 42px;
      opacity: 0.6;
    }
    .cam-hud-overlay {
      position: absolute;
      bottom: 12px;
      left: 12px;
      right: 12px;
      background: rgba(15, 23, 42, 0.85);
      backdrop-filter: blur(10px);
      border: 1px solid rgba(255,255,255,0.1);
      border-radius: 12px;
      padding: 8px 14px;
      display: flex;
      justify-content: space-between;
      align-items: center;
      font-size: 12px;
    }
    .cam-hud-badge {
      display: flex;
      align-items: center;
      gap: 8px;
    }
    .cam-top-badge {
      position: absolute;
      top: 12px;
      left: 12px;
      background: rgba(0,0,0,0.7);
      backdrop-filter: blur(8px);
      border: 1px solid rgba(255,255,255,0.15);
      padding: 4px 10px;
      border-radius: 9999px;
      font-size: 11px;
      font-weight: 700;
      color: #38bdf8;
      display: flex;
      align-items: center;
      gap: 6px;
    }
    .pulse-dot {
      width: 7px;
      height: 7px;
      border-radius: 50%;
      background: #38bdf8;
      animation: pulse 1.5s infinite;
    }
    @keyframes pulse {
      0% { transform: scale(0.9); opacity: 0.7; }
      50% { transform: scale(1.3); opacity: 1; box-shadow: 0 0 10px #38bdf8; }
      100% { transform: scale(0.9); opacity: 0.7; }
    }
    .timer-ring {
      position: absolute;
      top: 12px;
      right: 12px;
      background: rgba(0,0,0,0.7);
      backdrop-filter: blur(8px);
      border: 1px solid rgba(255,255,255,0.15);
      padding: 4px 12px;
      border-radius: 9999px;
      font-size: 11px;
      font-weight: 700;
      color: #34d399;
    }

    .controls {
      width: 100%;
      max-width: 960px;
      display: flex;
      gap: 12px;
      margin-bottom: 16px;
    }
    .btn {
      flex: 1;
      padding: 14px;
      border-radius: 14px;
      font-size: 13px;
      font-weight: 700;
      cursor: pointer;
      border: 1px solid var(--card-border);
      background: var(--card-bg);
      color: var(--text);
      display: flex;
      align-items: center;
      justify-content: center;
      gap: 8px;
      transition: all 0.2s ease;
      box-shadow: 0 4px 15px rgba(0,0,0,0.3);
    }
    .btn:hover { background: rgba(56, 189, 248, 0.15); border-color: var(--primary); transform: translateY(-1px); }
    .btn:active { transform: translateY(0); }
    .btn-primary {
      background: linear-gradient(135deg, #0284c7, #2563eb);
      border-color: #38bdf8;
      color: #fff;
    }
    .btn-primary:hover { background: linear-gradient(135deg, #0369a1, #1d4ed8); }
    .btn-accent {
      background: linear-gradient(135deg, #059669, #10b981);
      border-color: #34d399;
      color: #fff;
    }
    .btn-accent:hover { background: linear-gradient(135deg, #047857, #059669); }
    .toast {
      position: fixed;
      bottom: 24px;
      left: 50%;
      transform: translateX(-50%) translateY(120px);
      background: #1e293b;
      color: #fff;
      padding: 12px 24px;
      border-radius: 9999px;
      font-size: 13px;
      font-weight: 600;
      border: 1px solid var(--card-border);
      box-shadow: 0 10px 25px rgba(0,0,0,0.6);
      transition: transform 0.3s cubic-bezier(0.175, 0.885, 0.32, 1.275);
      z-index: 100;
    }
    .toast.show { transform: translateX(-50%) translateY(0); }
  </style>
</head>
<body>
  <div class="header">
    <div class="logo-box">
      <div class="logo-icon">T3</div>
      <div class="title">
        <h1>Treepod V3 Telemetry & Cloud</h1>
        <p>PONO TSD20 ToF LiDAR + MPU6886 IMU + ESP32-S3 Camera</p>
      </div>
    </div>
    <div class="header-right">
      <div class="badge" id="connBadge">
        <div class="dot"></div>
        <span id="connText">CONNECTING</span>
      </div>
    </div>
  </div>

  <div class="wifi-hint">
    <span>Wi-Fi SoftAP: <strong>Treepod_V3</strong> (Password: <strong>treepod2026</strong>)</span>
    <span id="rateLabel">0 pkts/s</span>
  </div>

  <!-- Card 3: Cloud Camera Stream (Auto 10s Capture) -->
  <div class="card card-full">
    <div class="card-title">
      <span>☁️ Cloud Survey Camera Stream (Auto 10s Snapshot)</span>
      <span id="cloudStatus" style="color: var(--accent);">SYNC ACTIVE</span>
    </div>
    <div class="cam-frame">
      <img id="camImg" class="cam-img" src="/capture.jpg" alt="Tree Survey Snapshot" onload="onImageLoaded()" onerror="onImageError()" style="display:none;" />
      <div id="camPlaceholder" class="cam-placeholder">
        <div class="cam-icon">📷</div>
        <div id="placeholderText">Initializing Camera Stream (Auto-Snapping every 10s)...</div>
      </div>
      <div class="cam-top-badge">
        <div class="pulse-dot"></div>
        <span id="snapIdLabel">CLOUD PHOTO #0</span>
      </div>
      <div class="timer-ring">
        <span>⏱️ Next snap in <strong id="countdownVal">10</strong>s</span>
      </div>
      <div class="cam-hud-overlay">
        <div class="cam-hud-badge">
          <span>🎯 Dist: <strong id="camHudDist" style="color:var(--primary);">--- m</strong></span>
          <span style="opacity:0.4;">|</span>
          <span>📐 Angle: <strong id="camHudAngle" style="color:var(--pitch);">P: 0.0° R: 0.0°</strong></span>
        </div>
        <div style="color:var(--text-muted); font-size:11px;" id="camHudTime">Waiting for first snapshot...</div>
      </div>
    </div>
    <div style="display:flex; justify-content:space-between; align-items:center; margin-top:12px;">
      <div style="font-size:12px; color:var(--text-muted);">
        Cloud Mode: <strong>Automatic TreeGrid Survey Capture</strong> (Resolution: 640x480 JPEG)
      </div>
      <div style="display:flex; gap:8px;">
        <button class="btn btn-accent" style="padding:8px 16px; font-size:12px;" onclick="triggerSnapshot()">
          <span>⚡ Snap Now</span>
        </button>
        <button class="btn" style="padding:8px 16px; font-size:12px;" onclick="downloadPhoto()">
          <span>📥 Download JPEG</span>
        </button>
      </div>
    </div>
  </div>

  <div class="grid">
    <!-- Card 1: ToF Distance Hero Metric -->
    <div class="card">
      <div class="card-title">
        <span>ToF LiDAR Distance</span>
        <span id="targetState" style="color: var(--accent);">WAITING</span>
      </div>
      <div class="hero-metric">
        <span class="hero-val" id="distM">---</span>
        <span class="hero-unit">m</span>
      </div>
      <div class="metric-sub" id="distMm">Searching for target...</div>
      <div class="progress-bar-bg">
        <div class="progress-bar-fill" id="distBar"></div>
      </div>
      <div class="stats-row">
        <span>Signal: <strong id="rangeQuality">--</strong></span>
        <span>Sensor: <strong>TSD20 (UART2)</strong></span>
      </div>
    </div>

    <!-- Card 2: 3D Artificial Horizon & Angles -->
    <div class="card">
      <div class="card-title">
        <span>Orientation & Attitude</span>
        <span style="color: var(--primary);">MPU6886</span>
      </div>
      <div class="horizon-container">
        <div class="horizon-sky" id="horizonSky"></div>
        <div class="horizon-reticle"></div>
      </div>
      <div class="angle-row">
        <div class="angle-card">
          <div class="angle-label">PITCH ANGLE</div>
          <div class="angle-val pitch" id="pitchVal">0.0°</div>
        </div>
        <div class="angle-card">
          <div class="angle-label">ROLL ANGLE</div>
          <div class="angle-val roll" id="rollVal">0.0°</div>
        </div>
        <div class="angle-card">
          <div class="angle-label">YAW HEADING</div>
          <div class="angle-val" id="yawVal" style="color:var(--primary);">0.0°</div>
        </div>
      </div>
      <div class="accel-row">
        <span>G-Force Vector:</span>
        <span class="accel-val" id="accelVal">[0.00, 0.00, 1.00]g</span>
      </div>
    </div>
  </div>

  <div class="controls">
    <button class="btn btn-primary" onclick="calibrateIMU()">
      <span>🧙‍♂️ 6-Axis Motion Wizard</span>
    </button>
    <button class="btn" style="border-color:rgba(56,189,248,0.4);" onclick="zeroYaw()">
      <span>🎯 Zero Yaw (0.0°)</span>
    </button>
    <button class="btn" style="border-color:rgba(34,197,94,0.4);" onclick="zeroLevel()">
      <span>🎯 Zero Level (Pitch/Roll)</span>
    </button>
    <button class="btn" onclick="saveSnapshot()">
      <span>📋 Copy Snapshot Data</span>
    </button>
  </div>

  <div class="toast" id="toast">Notification</div>

  <script>
    const wsHost = window.location.hostname || '192.168.4.1';
    let ws = null;
    let pollInterval = null;
    let packetCount = 0;
    let lastSecPackets = 0;
    let countdownSecs = 10;
    let currentDistM = 0;
    let currentPitch = 0;
    let currentRoll = 0;
    let lastPhotoId = 0;

    // Rate counter
    setInterval(() => {
      const pps = packetCount - lastSecPackets;
      lastSecPackets = packetCount;
      const lbl = document.getElementById('rateLabel');
      if (lbl) lbl.innerText = pps + ' pkts/s';
    }, 1000);

    // 10-second Countdown Timer
    setInterval(() => {
      countdownSecs--;
      if (countdownSecs <= 0) {
        countdownSecs = 10;
        refreshCameraImage();
      }
      const c = document.getElementById('countdownVal');
      if (c) c.innerText = countdownSecs;
    }, 1000);

    function showToast(msg) {
      const t = document.getElementById('toast');
      t.innerText = msg;
      t.classList.add('show');
      setTimeout(() => t.classList.remove('show'), 2500);
    }

    function refreshCameraImage(id) {
      const img = document.getElementById('camImg');
      const timestamp = new Date().getTime();
      img.src = '/capture.jpg?t=' + timestamp;
    }

    function onImageLoaded() {
      document.getElementById('camImg').style.display = 'block';
      document.getElementById('camPlaceholder').style.display = 'none';
      document.getElementById('camHudDist').innerText = (currentDistM > 0.04 ? currentDistM.toFixed(3) + ' m' : '--- m');
      document.getElementById('camHudAngle').innerText = `P: ${currentPitch.toFixed(1)}° R: ${currentRoll.toFixed(1)}°`;
      document.getElementById('camHudTime').innerText = 'Captured: ' + new Date().toLocaleTimeString();
    }

    function onImageError() {
      // If image not ready yet
      document.getElementById('camPlaceholder').style.display = 'flex';
    }

    function triggerSnapshot() {
      showToast("Snapping photo on Treepod...");
      fetch('/snap', { method: 'POST' })
        .then(r => r.json())
        .then(d => {
          showToast("Photo #" + d.photo_id + " captured!");
          countdownSecs = 10;
          setTimeout(refreshCameraImage, 200);
        })
        .catch(e => {
          refreshCameraImage();
        });
    }

    function downloadPhoto() {
      const a = document.createElement('a');
      a.href = '/capture.jpg?t=' + Date.now();
      a.download = 'treepod_photo_' + Date.now() + '.jpg';
      a.click();
      showToast("Downloading survey JPEG...");
    }

    function zeroYaw() {
      if (ws && ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify({ cmd: "zero_yaw" }));
      } else {
        fetch('/zero_yaw', { method: 'POST' });
      }
      showToast("Yaw Heading reset to 0.0° (Tared)");
    }

    function zeroLevel() {
      if (ws && ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify({ cmd: "zero_level" }));
      } else {
        fetch('/zero_level', { method: 'POST' });
      }
      showToast("Laser Horizon Zeroed (Pitch/Roll Tared)");
    }

    function updateDashboard(d) {
      packetCount++;
      const distM = (d.range_m !== undefined && !isNaN(d.range_m)) ? d.range_m : (d.dist_m || 0);
      const distMm = d.dist_mm || Math.round(distM * 1000);
      const isValid = (d.valid !== undefined) ? d.valid : (d.range_quality > 0 && distM > 0.04);
      const pitch = d.pitch_deg !== undefined ? d.pitch_deg : (d.pitch || 0);
      const roll = d.roll_deg !== undefined ? d.roll_deg : (d.roll || 0);
      const yaw = d.yaw_deg !== undefined ? d.yaw_deg : (d.yaw || 0);

      currentDistM = distM;
      currentPitch = pitch;
      currentRoll = roll;
      currentYaw = yaw;

      // Distance UI
      const distElem = document.getElementById('distM');
      const distSub = document.getElementById('distMm');
      const distBar = document.getElementById('distBar');
      const targetState = document.getElementById('targetState');
      const rangeQuality = document.getElementById('rangeQuality');

      if (isValid && distM > 0.04 && distM < 25.0) {
        distElem.innerText = distM.toFixed(3);
        distSub.innerText = 'Raw Distance: ' + distMm + ' mm (' + distM.toFixed(3) + ' m)';
        const pct = Math.min(100, Math.max(0, (distM / 10.0) * 100));
        distBar.style.width = pct + '%';
        rangeQuality.innerText = 'Strong Signal';
        targetState.innerText = 'LOCKED';
        targetState.style.color = 'var(--accent)';
      } else {
        distElem.innerText = '---';
        distSub.innerText = 'Out of range (>20m or <0.05m)';
        distBar.style.width = '0%';
        rangeQuality.innerText = 'Searching';
        targetState.innerText = 'NO TARGET';
        targetState.style.color = 'var(--warn)';
      }

      // Orientation UI: Pitch, Roll, Yaw
      document.getElementById('pitchVal').innerText = (pitch >= 0 ? '+' : '') + pitch.toFixed(1) + '°';
      document.getElementById('rollVal').innerText = (roll >= 0 ? '+' : '') + roll.toFixed(1) + '°';
      const yawElem = document.getElementById('yawVal');
      if (yawElem) yawElem.innerText = (yaw >= 0 ? '+' : '') + yaw.toFixed(1) + '°';

      // 3D Horizon Visualizer
      const sky = document.getElementById('horizonSky');
      if (sky) {
        const pitchPx = Math.max(-50, Math.min(50, pitch * 1.5));
        sky.style.transform = `translateY(${pitchPx}px) rotate(${-roll}deg)`;
      }

      // Accel
      if (d.ax !== undefined) {
        document.getElementById('accelVal').innerText = `[${d.ax.toFixed(2)}, ${d.ay.toFixed(2)}, ${d.az.toFixed(2)}]g`;
      }
    }

    // Connect WebSocket on port 8080
    function connectWS() {
      try {
        ws = new WebSocket('ws://' + wsHost + ':8080/');

        ws.onopen = () => {
          document.getElementById('connBadge').className = 'badge';
          document.getElementById('connText').innerText = 'LIVE (WS:8080)';
          showToast('Connected to Treepod V3 Cloud Stream!');
          if (pollInterval) { clearInterval(pollInterval); pollInterval = null; }
          refreshCameraImage();
        };

        ws.onclose = () => {
          document.getElementById('connBadge').className = 'badge offline';
          document.getElementById('connText').innerText = 'RECONNECTING';
          startPolling();
          setTimeout(connectWS, 2000);
        };

        ws.onerror = () => {
          if (ws) ws.close();
        };

        ws.onmessage = (event) => {
          try {
            const data = JSON.parse(event.data);
            if (data.type === 'photo') {
              lastPhotoId = data.id;
              document.getElementById('snapIdLabel').innerText = 'CLOUD PHOTO #' + data.id;
              countdownSecs = 10;
              refreshCameraImage(data.id);
            } else {
              updateDashboard(data);
            }
          } catch (e) {
            console.error(e);
          }
        };
      } catch (err) {
        startPolling();
      }
    }

    // HTTP Polling Fallback
    function startPolling() {
      if (pollInterval) return;
      pollInterval = setInterval(() => {
        fetch('/telemetry')
          .then(res => res.json())
          .then(data => {
            document.getElementById('connBadge').className = 'badge http';
            document.getElementById('connText').innerText = 'LIVE (HTTP)';
            updateDashboard(data);
          })
          .catch(() => {
            document.getElementById('connBadge').className = 'badge offline';
            document.getElementById('connText').innerText = 'DISCONNECTED';
          });
      }, 100);
    }

    function calibrateIMU() {
      fetch('/calibrate/wizard')
        .then(r => r.json())
        .then(() => showToast("🧙‍♂️ Wizard Started! Follow OLED screen: Flat -> Up -> Down -> Right -> Left -> Rotate 360"))
        .catch(() => {
          if (ws && ws.readyState === WebSocket.OPEN) {
            ws.send('calibrate');
            showToast("Wizard triggered via WebSocket! Follow OLED screen");
          }
        });
    }

    function saveSnapshot() {
      const d = document.getElementById('distM').innerText;
      const p = document.getElementById('pitchVal').innerText;
      const r = document.getElementById('rollVal').innerText;
      const text = `Treepod V3 Snapshot: Dist=${d}m | Pitch=${p} | Roll=${r} | Photo=#${lastPhotoId}`;
      navigator.clipboard.writeText(text);
      showToast("Copied to clipboard: " + text);
    }

    window.onload = () => {
      connectWS();
      setTimeout(() => {
        if (!ws || ws.readyState !== WebSocket.OPEN) startPolling();
      }, 1000);
      refreshCameraImage();
    };
  </script>
</body>
</html>

)rawliteral";

#endif // DASHBOARD_HTML_H
