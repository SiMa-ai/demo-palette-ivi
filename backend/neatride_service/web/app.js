const $ = id => document.getElementById(id);
let session = 'neatride', frameId = null, frameUrl = null, busy = false, recorder = null, media = null;
let requestId = null, recording = false, recordingTimer = null;
let frameLoad = 0, pendingFrameId = null;
function displayReply(text) {
  try { const value=JSON.parse(text); if (typeof value.reply === 'string') return value.reply; if (typeof value.command === 'string') return 'Command: ' + value.command; } catch (_) { /* Keep non-JSON responses as plain text. */ }
  const partial = /^\s*\{\s*"reply"\s*:\s*"((?:[^"\\]|\\.)*)/.exec(text || '');
  if (partial) {
    let value = partial[1];
    while (value) {
      try { return JSON.parse('"' + value + '"'); } catch (_) { value = value.slice(0, -1); }
    }
    return '';
  }
  return text || '';
}
function showTimings(metrics = {}, running = false) {
  const seconds = value => Number.isFinite(value) ? (value / 1000).toFixed(2) + ' s' : '—';
  $('timingFirst').textContent = seconds(metrics.first_response_ms);
  $('timingTtft').textContent = seconds(Number.isFinite(metrics.ttft) ? metrics.ttft * 1000 : undefined);
  $('timingTps').textContent = Number.isFinite(metrics.tps) ? metrics.tps.toFixed(1) : '—';
  $('timingTotal').textContent = Number.isFinite(metrics.total_ms) ? seconds(metrics.total_ms) + (running ? '…' : '') : (running ? '…' : '—');
}
function showQuestion(text) {
  $('userQuestion').textContent = text || '';
  $('userQuestion').hidden = !text;
  $('conversationEmpty').hidden = Boolean(text || $('answer').textContent);
}
function selectTask(mode) {
  $('mode').value = mode;
  document.querySelectorAll('[data-mode]').forEach(button => button.setAttribute('aria-pressed', String(button.dataset.mode === mode)));
  $('question').placeholder = {assistant:'Ask a question or give a command…', vision:'Ask about this scene…', learning:'Ask about math or homework…'}[mode];
}
const showError = error => { $('error').textContent = error.message || String(error); };
async function api(path, options = {}) {
  const headers = {'X-NeatRide-Session': session, ...options.headers};
  if (options.body && !(options.body instanceof FormData)) headers['Content-Type'] = 'application/json';
  const response = await fetch(path, {...options, headers});
  if (!response.ok) { const body = await response.json(); throw new Error(body.error || response.statusText); }
  return response;
}
async function showFrame(frame) {
  if (!frame || frame.frame_id === frameId || frame.frame_id === pendingFrameId) return;
  const load = ++frameLoad; pendingFrameId = frame.frame_id;
  try {
    const response = await api('/api/camera/frame?frame_id=' + encodeURIComponent(frame.frame_id));
    const blob = await response.blob();
    if (load !== frameLoad) return;
    if (frameUrl) URL.revokeObjectURL(frameUrl);
    frameUrl = URL.createObjectURL(blob); frameId = frame.frame_id;
    $('frame').src = frameUrl; $('frame').hidden = false; $('selectedFrame').hidden = false;
    $('selectedFrameInfo').textContent = `Received ${new Date(frame.received_at * 1000).toLocaleTimeString()} · selected for this conversation`;
  } finally { if (load === frameLoad) pendingFrameId = null; }
}
function clearFrame() { ++frameLoad; pendingFrameId = null; frameId = null; if (frameUrl) URL.revokeObjectURL(frameUrl); frameUrl = null; $('frame').hidden = true; $('selectedFrame').hidden = true; $('selectedFrameInfo').textContent = 'No frame selected'; }
async function refresh() {
  const state = await (await api('/api/state')).json();
  $('connection').textContent = 'Connected · ' + session;
  selectTask(state.mode);
  $('record').disabled = !state.capabilities.asr_enabled;
  $('speak').disabled = !state.capabilities.tts_enabled || busy;
  $('record').title = state.capabilities.asr_enabled ? 'Record a question' : 'Voice input unavailable; use the keyboard';
  $('voiceHint').textContent = state.capabilities.asr_enabled ? 'Record your question' : 'Voice input unavailable';
  $('adapter').textContent = state.lora.known ? (state.lora.enabled ? 'Adapter: ' + state.lora.name : 'Base model confirmed') : 'Adapter state unknown';
  monitorLivePreview(state.camera);
  const active = state.active_request;
  $('phase').textContent = active ? active.phase.replaceAll('_', ' ') : 'Ready';
  if (!busy) {
    const turn = active && active.session_id === session ? active : state.last_turn;
    if (turn) { $('answer').textContent = displayReply(turn.text); $('transcript').textContent = turn.transcript || ''; showQuestion(turn.question || turn.transcript || ''); if (turn.error) $('error').textContent = turn.error; }
    else { $('answer').textContent = ''; showQuestion(''); }
  }
  const timing = active && active.session_id === session ? {...active.metrics, total_ms: active.elapsed_ms} : state.last_turn?.metrics || {};
  showTimings(timing, Boolean(active && active.session_id === session));
  $('metrics').textContent = JSON.stringify(timing, null, 2);
  if (state.selected_frame) await showFrame(state.selected_frame);
  else if (frameId) clearFrame();
}
async function consume(response) {
  requestId = response.headers.get('X-Request-ID');
  const reader = response.body.getReader(), decoder = new TextDecoder(); let buffer = '', answerRaw = '';
  try {
    while (true) {
      const {value, done} = await reader.read(); if (done) break;
      buffer += decoder.decode(value, {stream: true});
      let boundary;
      while ((boundary = buffer.indexOf('\n\n')) >= 0) {
        const event = buffer.slice(0, boundary); buffer = buffer.slice(boundary + 2);
        const data = event.split('\n').filter(line => line.startsWith('data:')).map(line => line.slice(5).trimStart()).join('\n');
        if (!data) continue;
        const item = JSON.parse(data);
        if (item.type === 'response_delta') { answerRaw += item.text; $('answer').textContent = displayReply(answerRaw); }
        if (item.type === 'transcript_ready') { $('transcript').textContent = item.text; showQuestion(item.text); }
        if (item.type === 'frame_selected') void showFrame(item.frame).catch(showError);
        if (item.type === 'turn_failed') throw new Error(item.error);
        if (item.type === 'turn_cancelled') $('phase').textContent = 'Cancelled';
        if (item.metrics) { $('metrics').textContent = JSON.stringify(item.metrics, null, 2); showTimings(item.metrics, item.type !== 'turn_completed'); }
      }
    }
  } finally { await reader.cancel(); requestId = null; }
}
async function submit(audio = null) {
  if (busy) return;
  if (!audio && !$('question').value.trim()) { $('question').focus(); return; }
  showQuestion(audio ? '' : $('question').value.trim());
  stopSpeech();
  showTimings({}, true);
  busy = true; $('send').disabled = true; $('answer').textContent = ''; $('error').textContent = '';
  try {
    let response;
    if (audio) {
      const form = new FormData(); form.append('audio_data', audio, 'question.wav'); form.append('stream', 'true');
      form.append('use_camera', String($('useCamera').checked));
      if (frameId && !$('useCamera').checked) form.append('frame_id', frameId);
      response = await api('/upload', {method:'POST', body:form});
    } else {
      const data = {text:$('question').value, stream:true, use_camera:$('useCamera').checked};
      if (frameId && !data.use_camera) data.frame_id = frameId;
      response = await api('/api/turns', {method:'POST', body:JSON.stringify(data)});
    }
    await consume(response);
  } catch (error) { showError(error); }
  finally { busy = false; $('send').disabled = false; await refresh().catch(showError); }
}
$('chat').onsubmit = event => { event.preventDefault(); submit(); };
$('capture').onclick = () => api('/api/camera/snapshot', {method:'POST', body:'{}'}).then(r=>r.json()).then(showFrame).catch(showError);
$('release').onclick = () => api('/api/camera/frame', {method:'DELETE'}).then(clearFrame).catch(showError);
$('mode').onchange = () => api('/api/mode', {method:'POST', body:JSON.stringify({mode:$('mode').value})}).then(refresh).catch(error=>{showError(error);refresh().catch(showError);});
$('stop').onclick = () => { stopSpeech(); api('/api/stop', {method:'POST', body:JSON.stringify(requestId ? {request_id:requestId} : {})}).catch(showError); };
$('clear').onclick = () => api('/clear-history', {method:'POST'}).then(()=>{clearFrame();$('answer').textContent='';showQuestion('');$('question').value='';$('error').textContent='';}).catch(showError);
$('join').onclick = async () => { const previous=session; session=$('session').value.trim(); try { await refresh(); } catch(error) { session=previous; $('session').value=previous; showError(error); } };
$('newSession').onclick = async () => { try { const state=await (await api('/api/sessions',{method:'POST'})).json(); session=state.session_id; $('session').value=session; clearFrame(); await refresh(); } catch(error){showError(error);} };
function pcmWav(samples, rate) {
  const buffer = new ArrayBuffer(44 + samples.length * 2), view = new DataView(buffer);
  const write = (offset, text) => { for(let i=0;i<text.length;i++)view.setUint8(offset+i,text.charCodeAt(i)); };
  write(0,'RIFF'); view.setUint32(4,36+samples.length*2,true); write(8,'WAVE'); write(12,'fmt ');
  view.setUint32(16,16,true); view.setUint16(20,1,true); view.setUint16(22,1,true);
  view.setUint32(24,rate,true); view.setUint32(28,rate*2,true); view.setUint16(32,2,true); view.setUint16(34,16,true);
  write(36,'data'); view.setUint32(40,samples.length*2,true);
  for(let i=0;i<samples.length;i++){const sample=Math.max(-1,Math.min(1,samples[i])); view.setInt16(44+i*2,sample<0?sample*32768:sample*32767,true);}
  return new Blob([buffer],{type:'audio/wav'});
}
async function normalizeRecording(blob) {
  const context = new AudioContext();
  try {
    const decoded = await context.decodeAudioData(await blob.arrayBuffer());
    const offline = new OfflineAudioContext(1,Math.ceil(decoded.duration*16000),16000);
    const source = offline.createBufferSource(); source.buffer=decoded; source.connect(offline.destination); source.start();
    const mono = await offline.startRendering();
    return pcmWav(mono.getChannelData(0),16000);
  } finally { await context.close(); }
}
$('record').onclick = async () => {
  if (recording) { recorder.stop(); return; }
  try {
    if (busy) throw new Error('Stop or finish the current response first.');
    if (!navigator.mediaDevices) throw new Error('Microphone recording requires HTTPS or localhost.');
    media = await navigator.mediaDevices.getUserMedia({audio:true});
    recorder = new MediaRecorder(media); const chunks=[];
    recorder.ondataavailable = event => { if(event.data.size) chunks.push(event.data); };
    recorder.onstop = async () => { clearTimeout(recordingTimer); media.getTracks().forEach(track=>track.stop()); recording=false; $('record').textContent='Record question'; try { await submit(await normalizeRecording(new Blob(chunks,{type:recorder.mimeType}))); } catch(error){showError(error);} };
    recorder.start(); recording=true; $('record').textContent='Finish recording'; recordingTimer=setTimeout(()=>{if(recorder.state==='recording')recorder.stop();},60000);
  } catch(error) { if(media) media.getTracks().forEach(track=>track.stop()); showError(error); }
};
refresh().catch(showError);
setInterval(()=>{if(!recording)refresh().catch(error=>{$('connection').textContent=error.message;});},1500);

document.querySelectorAll('[data-mode]').forEach(button => {
  button.onclick = () => { if (busy) return; $('mode').value=button.dataset.mode; $('mode').onchange(); };
});
$('settings').onclick = () => { $('presenter').open = !$('presenter').open; if ($('presenter').open) { $('presenter').scrollIntoView({block:'nearest'}); $('presenter').querySelector('summary').focus(); } };

// One browser-native MJPEG connection; captures remain independent of this view.
let previewEnabled = true, previewUrl = null, previewTimer = null, previewStarted = 0;
function stopLivePreview() {
  clearTimeout(previewTimer); previewTimer = null;
  previewUrl = null;
  $('liveFrame').removeAttribute('src'); $('liveFrame').hidden = true;
}
function startLivePreview() {
  if (!previewEnabled || document.hidden || previewUrl) return;
  clearTimeout(previewTimer); previewTimer = null;
  previewStarted = Date.now();
  previewUrl = '/api/camera/stream?v=' + previewStarted;
  $('cameraStatus').textContent = 'Connecting to live camera…';
  $('liveFrame').src = previewUrl;
}
function retryLivePreview(message) {
  stopLivePreview();
  if (!previewEnabled || document.hidden) return;
  $('empty').hidden = false;
  $('empty').querySelector('p').textContent = 'Waiting for camera';
  $('cameraStatus').textContent = message || 'Camera disconnected · reconnecting…';
  previewTimer = setTimeout(startLivePreview, 1500);
}
function monitorLivePreview(camera) {
  if (!previewEnabled) { $('cameraStatus').textContent = 'Preview paused · captured frames remain selected'; return; }
  if (document.hidden) return;
  const fresh = camera.connected && camera.frame && camera.frame.age_ms <= 2000;
  if (previewUrl && fresh && $('liveFrame').naturalWidth > 0) {
    $('liveFrame').hidden = false; $('empty').hidden = true;
    $('cameraStatus').textContent = 'Live preview · capture a frame to select it for a question';
  } else if (previewUrl && Date.now() - previewStarted > 5000 && (!fresh || !$('liveFrame').naturalWidth)) {
    retryLivePreview(camera.error ? 'Live preview unavailable · ' + camera.error : 'Camera stream stalled · reconnecting…');
  }
}
$('liveFrame').onload = () => {
  if (previewEnabled && previewUrl && !document.hidden) {
    $('liveFrame').hidden = false; $('empty').hidden = true;
    $('cameraStatus').textContent = 'Live preview · capture a frame to select it for a question';
  }
};
$('liveFrame').onerror = () => { if (previewUrl) retryLivePreview(); };
$('togglePreview').onclick = () => {
  previewEnabled = !previewEnabled;
  $('togglePreview').textContent = previewEnabled ? 'Pause preview' : 'Resume preview';
  $('togglePreview').setAttribute('aria-pressed', String(previewEnabled));
  if (previewEnabled) startLivePreview();
  else {
    stopLivePreview(); $('empty').hidden = false;
    $('empty').querySelector('p').textContent = 'Preview paused';
    $('cameraStatus').textContent = 'Preview paused · captured frames remain selected';
  }
};
document.addEventListener('visibilitychange', () => { if (document.hidden) stopLivePreview(); else startLivePreview(); });
window.addEventListener('pagehide', stopLivePreview);
window.addEventListener('pageshow', event => { if (event.persisted) startLivePreview(); });
startLivePreview();

// Playback stays on the client; synthesis runs on the local Modalix service.
let speechUrl = null, speechAbort = null;
function stopSpeech() {
  if (speechAbort) speechAbort.abort();
  speechAbort = null;
  $('speechAudio').pause(); $('speechAudio').removeAttribute('src');
  $('speechAudio').hidden = true;
  if (speechUrl) URL.revokeObjectURL(speechUrl);
  speechUrl = null;
}
$('speak').onclick = async () => {
  stopSpeech();
  const text = displayReply($('answer').textContent).trim();
  if (!text) return;
  const controller = new AbortController(); speechAbort = controller;
  try {
    const response = await api('/v1/audio/speech', {method:'POST', signal:controller.signal,
      body:JSON.stringify({model:'piper', input:text, response_format:'wav'})});
    const audio = await response.blob();
    if (controller.signal.aborted) return;
    speechUrl = URL.createObjectURL(audio);
    $('speechAudio').src = speechUrl; $('speechAudio').hidden = false;
    await $('speechAudio').play();
  } catch(error) { if (error.name !== 'AbortError') showError(error); }
  finally { if (speechAbort === controller) speechAbort = null; }
};
window.addEventListener('pagehide', stopSpeech);
