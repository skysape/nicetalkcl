// Модуль голосовых звонков на WebRTC: 1-на-1 и групповые (mesh, привязаны к голосовому каналу).
// Единый WebSocket /ws/voice используется и для сигналинга, и для push-уведомлений.

const SPEAKING_THRESHOLD = 14; // порог среднего уровня сигнала (0-255) для индикатора "говорит"

const Voice = {
  ws: null,
  myUserId: null,
  myNickname: null,
  iceServers: [{ urls: 'stun:stun.l.google.com:19302' }],

  callType: null,      // null | 'direct' | 'group'
  callId: null,        // direct: userId собеседника; group: channelId голосового канала
  callName: null,

  peers: new Map(),    // userId -> { pc, name, audioEl, gainNode, analyser }

  audioCtx: null,
  rawMicStream: null,     // необработанный поток с микрофона (для анализа речи)
  processedMicStream: null, // поток после GainNode (то, что реально отправляется собеседникам)
  micGainNode: null,
  localAnalyser: null,

  incomingOffer: null,   // { fromId, fromName, sdp }

  isMuted: false,
  isDeafened: false,

  micVolume: parseFloat(localStorage.getItem('micVolume') || '1'),
  micDeviceId: localStorage.getItem('micDeviceId') || '',

  volumes: JSON.parse(localStorage.getItem('friendVolumes') || '{}'),

  onCallStateChange: null,
  onIncomingCall: null,
  onIncomingCallCancelled: null,
  onGroupPeersChange: null,
  onAppEvent: null,
  onForceMuted: null,
  onForceDeafened: null,
  onSpeakingUpdate: null, // (Set of speaking ids, 'self' included)

  async loadIceServers() {
    try {
      const servers = await Api.get('/api/config/ice-servers');
      if (Array.isArray(servers) && servers.length > 0) this.iceServers = servers;
    } catch (e) { /* используем STUN по умолчанию */ }
  },

  connectSignaling(userId, token) {
    this.myUserId = userId;
    const proto = location.protocol === 'https:' ? 'wss' : 'ws';
    this.ws = new WebSocket(`${proto}://${location.host}/ws/voice?token=${encodeURIComponent(token)}`);

    this.ws.onmessage = (event) => {
      const msg = JSON.parse(event.data);
      const callSignalTypes = ['offer', 'answer', 'candidate', 'end'];
      const groupCallTypes = ['group_call_joined', 'group_call_peer_joined', 'group_call_peer_left'];

      if (callSignalTypes.includes(msg.type)) {
        this.handleSignal(msg);
      } else if (groupCallTypes.includes(msg.type)) {
        this.handleGroupCallEvent(msg.type, msg.payload);
      } else if (msg.type === 'you_were_muted') {
        this.forceMute();
        if (this.onForceMuted) this.onForceMuted(msg.payload);
      } else if (msg.type === 'you_were_deafened') {
        this.forceDeafen();
        if (this.onForceDeafened) this.onForceDeafened(msg.payload);
      } else if (this.onAppEvent) {
        this.onAppEvent(msg.type, msg.payload);
      }
    };

    this.ws.onclose = () => {
      setTimeout(() => {
        if (Api.token) this.connectSignaling(this.myUserId, Api.token);
      }, 3000);
    };
  },

  sendRaw(obj) {
    if (this.ws && this.ws.readyState === WebSocket.OPEN) this.ws.send(JSON.stringify(obj));
  },

  sendSignal(type, to, channelId, payload) {
    this.sendRaw({ type, to, channelId: channelId || null, payload: payload || {} });
  },

  sendForceMute(channelId, targetUserId) {
    this.sendRaw({ type: 'force_mute', channelId, targetUserId });
  },
  sendForceDeafen(channelId, targetUserId) {
    this.sendRaw({ type: 'force_deafen', channelId, targetUserId });
  },

  // ---------- Микрофон: устройства и обработка ----------

  async listMicDevices() {
    try {
      // запрашиваем доступ, чтобы labels у устройств не были пустыми
      await navigator.mediaDevices.getUserMedia({ audio: true }).then(s => s.getTracks().forEach(t => t.stop()));
    } catch (e) { /* пользователь может отказать - список всё равно попробуем получить */ }
    const devices = await navigator.mediaDevices.enumerateDevices();
    return devices.filter(d => d.kind === 'audioinput');
  },

  setMicDevice(deviceId) {
    this.micDeviceId = deviceId || '';
    localStorage.setItem('micDeviceId', this.micDeviceId);
    if (this.callType) this.rebuildMicStream();
  },

  setMicVolume(value /* 0..2 */) {
    this.micVolume = value;
    localStorage.setItem('micVolume', String(value));
    if (this.micGainNode) this.micGainNode.gain.value = value;
  },

  async buildMicStream() {
    const constraints = { audio: this.micDeviceId ? { deviceId: { exact: this.micDeviceId } } : true };
    let rawStream;
    try {
      rawStream = await navigator.mediaDevices.getUserMedia(constraints);
    } catch (e) {
      // сохранённое устройство могло отключиться/пропасть — пробуем с настройками по умолчанию,
      // прежде чем окончательно сдаться (иначе звонок молча не начинался бы вовсе)
      if (this.micDeviceId) {
        rawStream = await navigator.mediaDevices.getUserMedia({ audio: true });
      } else {
        throw e;
      }
    }
    if (!this.audioCtx) this.audioCtx = new (window.AudioContext || window.webkitAudioContext)();

    const source = this.audioCtx.createMediaStreamSource(rawStream);

    const gainNode = this.audioCtx.createGain();
    gainNode.gain.value = this.micVolume;
    source.connect(gainNode);

    const analyser = this.audioCtx.createAnalyser();
    analyser.fftSize = 512;
    source.connect(analyser);

    const dest = this.audioCtx.createMediaStreamDestination();
    gainNode.connect(dest);

    this.rawMicStream = rawStream;
    this.processedMicStream = dest.stream;
    this.micGainNode = gainNode;
    this.localAnalyser = analyser;

    const track = this.processedMicStream.getAudioTracks()[0];
    if (track) track.enabled = !this.isMuted && !this.isDeafened;
  },

  async rebuildMicStream() {
    const oldRaw = this.rawMicStream;
    await this.buildMicStream();
    const newTrack = this.processedMicStream.getAudioTracks()[0];
    for (const [, entry] of this.peers) {
      const sender = entry.pc.getSenders().find(s => s.track && s.track.kind === 'audio');
      if (sender && newTrack) sender.replaceTrack(newTrack);
    }
    if (oldRaw) oldRaw.getTracks().forEach(t => t.stop());
  },

  stopMicStream() {
    if (this.rawMicStream) { this.rawMicStream.getTracks().forEach(t => t.stop()); this.rawMicStream = null; }
    if (this.processedMicStream) { this.processedMicStream.getTracks().forEach(t => t.stop()); this.processedMicStream = null; }
    this.micGainNode = null;
    this.localAnalyser = null;
  },

  // ---------- Обработка сигналов WebRTC ----------

  async handleSignal(msg) {
    const { type, from, channelId, payload } = msg;

    if (type === 'offer') {
      if (channelId) {
        if (this.callType === 'group' && this.callId === channelId) {
          await this.acceptGroupPeerOffer(from, payload.sdp);
        }
        return;
      }
      if (this.callType) {
        this.sendSignal('end', from, null, {});
        return;
      }
      this.incomingOffer = { fromId: from, fromName: payload.callerName || ('#' + from), sdp: payload.sdp };
      if (this.onIncomingCall) this.onIncomingCall(from, this.incomingOffer.fromName);
      return;
    }

    if (type === 'answer') {
      const entry = this.peers.get(from);
      if (entry) {
        await entry.pc.setRemoteDescription(new RTCSessionDescription(payload.sdp));
        if (this.callType === 'direct' && this.onCallStateChange) this.onCallStateChange('connected');
      }
      return;
    }

    if (type === 'candidate') {
      const entry = this.peers.get(from);
      if (entry) {
        try { await entry.pc.addIceCandidate(new RTCIceCandidate(payload.candidate)); } catch (e) { /* игнор гонок */ }
      }
      return;
    }

    if (type === 'end') {
      if (this.callType === 'direct' && this.callId === from) {
        this.endCall(false);
      } else if (this.incomingOffer && this.incomingOffer.fromId === from) {
        this.incomingOffer = null;
        if (this.onIncomingCallCancelled) this.onIncomingCallCancelled();
      }
      return;
    }
  },

  handleGroupCallEvent(type, payload) {
    if (type === 'group_call_joined') {
      if (this.callType === 'group' && this.callId === payload.channelId) {
        if (this.onCallStateChange) this.onCallStateChange('connected');
      }
    } else if (type === 'group_call_peer_joined') {
      if (this.callType === 'group' && this.callId === payload.channelId) {
        this.createGroupOfferTo(payload.userId);
      }
    } else if (type === 'group_call_peer_left') {
      if (this.callType === 'group' && this.callId === payload.channelId) {
        this.removePeer(payload.userId);
        if (this.onGroupPeersChange) this.onGroupPeersChange();
      }
    }
  },

  // ---------- Peer connection helpers ----------

  createPeerConnectionFor(peerId) {
    const pc = new RTCPeerConnection({ iceServers: this.iceServers });

    pc.onicecandidate = (event) => {
      if (event.candidate) {
        const cid = this.callType === 'group' ? this.callId : null;
        this.sendSignal('candidate', peerId, cid, { candidate: event.candidate });
      }
    };

    pc.ontrack = (event) => this.attachRemoteStream(peerId, event.streams[0]);

    pc.onconnectionstatechange = () => {
      if (['disconnected', 'failed', 'closed'].includes(pc.connectionState)) {
        if (this.callType === 'direct' && this.callId === peerId) {
          this.endCall(false);
        } else if (this.callType === 'group') {
          this.removePeer(peerId);
          if (this.onGroupPeersChange) this.onGroupPeersChange();
        }
      }
    };

    return pc;
  },

  attachRemoteStream(peerId, stream) {
    if (!this.audioCtx) this.audioCtx = new (window.AudioContext || window.webkitAudioContext)();
    const source = this.audioCtx.createMediaStreamSource(stream);

    const gainNode = this.audioCtx.createGain();
    gainNode.gain.value = this.isDeafened ? 0 : this.getVolumeForPeer(peerId);
    source.connect(gainNode);

    const analyser = this.audioCtx.createAnalyser();
    analyser.fftSize = 512;
    source.connect(analyser);

    const dest = this.audioCtx.createMediaStreamDestination();
    gainNode.connect(dest);

    const audioEl = document.createElement('audio');
    audioEl.autoplay = true;
    audioEl.srcObject = dest.stream;
    document.body.appendChild(audioEl);

    const entry = this.peers.get(peerId);
    if (entry) {
      entry.gainNode = gainNode;
      entry.audioEl = audioEl;
      entry.analyser = analyser;
    }
    if (this.onGroupPeersChange) this.onGroupPeersChange();
  },

  removePeer(peerId) {
    const entry = this.peers.get(peerId);
    if (entry) {
      entry.pc.close();
      if (entry.audioEl) entry.audioEl.remove();
      this.peers.delete(peerId);
    }
  },

  // ---------- 1-на-1 звонок ----------

  async startCall(peerId, peerName) {
    if (this.callType) return;
    this.callType = 'direct';
    this.callId = peerId;
    this.callName = peerName;
    this.peers = new Map();

    if (this.onCallStateChange) this.onCallStateChange('connecting');

    await this.buildMicStream();
    this.startSpeakingLoop();

    const pc = this.createPeerConnectionFor(peerId);
    this.peers.set(peerId, { pc, name: peerName });
    this.processedMicStream.getTracks().forEach(track => pc.addTrack(track, this.processedMicStream));

    const offer = await pc.createOffer();
    await pc.setLocalDescription(offer);
    this.sendSignal('offer', peerId, null, { sdp: offer, callerName: this.myNickname || '' });
  },

  async acceptIncomingCall() {
    if (!this.incomingOffer) return;
    const { fromId, fromName, sdp } = this.incomingOffer;

    this.callType = 'direct';
    this.callId = fromId;
    this.callName = fromName;
    this.peers = new Map();

    if (this.onCallStateChange) this.onCallStateChange('connecting');

    await this.buildMicStream();
    this.startSpeakingLoop();

    const pc = this.createPeerConnectionFor(fromId);
    this.peers.set(fromId, { pc, name: fromName });
    this.processedMicStream.getTracks().forEach(track => pc.addTrack(track, this.processedMicStream));

    await pc.setRemoteDescription(new RTCSessionDescription(sdp));
    const answer = await pc.createAnswer();
    await pc.setLocalDescription(answer);
    this.sendSignal('answer', fromId, null, { sdp: answer });

    this.incomingOffer = null;
    if (this.onCallStateChange) this.onCallStateChange('connected');
  },

  declineIncomingCall() {
    if (!this.incomingOffer) return;
    this.sendSignal('end', this.incomingOffer.fromId, null, {});
    this.incomingOffer = null;
  },

  // ---------- Групповой звонок (привязан к голосовому каналу) ----------

  async joinGroupCall(channelId, channelName) {
    if (this.callType) return;
    this.callType = 'group';
    this.callId = channelId;
    this.callName = channelName;
    this.peers = new Map();

    if (this.onCallStateChange) this.onCallStateChange('connecting-group');

    await this.buildMicStream();
    this.startSpeakingLoop();

    this.sendRaw({ type: 'join_group_call', channelId });
  },

  async createGroupOfferTo(userId) {
    const pc = this.createPeerConnectionFor(userId);
    this.peers.set(userId, { pc, name: null });
    this.processedMicStream.getTracks().forEach(track => pc.addTrack(track, this.processedMicStream));

    const offer = await pc.createOffer();
    await pc.setLocalDescription(offer);
    this.sendSignal('offer', userId, this.callId, { sdp: offer });
    if (this.onGroupPeersChange) this.onGroupPeersChange();
  },

  async acceptGroupPeerOffer(fromId, sdp) {
    let entry = this.peers.get(fromId);
    if (!entry) {
      const pc = this.createPeerConnectionFor(fromId);
      entry = { pc, name: null };
      this.peers.set(fromId, entry);
      this.processedMicStream.getTracks().forEach(track => pc.addTrack(track, this.processedMicStream));
    }
    await entry.pc.setRemoteDescription(new RTCSessionDescription(sdp));
    const answer = await entry.pc.createAnswer();
    await entry.pc.setLocalDescription(answer);
    this.sendSignal('answer', fromId, this.callId, { sdp: answer });
    if (this.onGroupPeersChange) this.onGroupPeersChange();
  },

  // ---------- Громкость / mute / deafen ----------

  setVolumeForPeer(peerId, value /* 0..2 */) {
    this.volumes[peerId] = value;
    localStorage.setItem('friendVolumes', JSON.stringify(this.volumes));
    const entry = this.peers.get(peerId);
    if (entry && entry.gainNode && !this.isDeafened) {
      entry.gainNode.gain.value = value;
    }
  },

  getVolumeForPeer(peerId) {
    return this.volumes[peerId] !== undefined ? this.volumes[peerId] : 1.0;
  },

  toggleMute() {
    this.isMuted = !this.isMuted;
    this.applyMuteState();
    return this.isMuted;
  },

  toggleDeafen() {
    this.isDeafened = !this.isDeafened;
    for (const [peerId, entry] of this.peers) {
      if (entry.gainNode) entry.gainNode.gain.value = this.isDeafened ? 0 : this.getVolumeForPeer(peerId);
    }
    this.applyMuteState();
    return this.isDeafened;
  },

  forceMute() {
    this.isMuted = true;
    this.applyMuteState();
  },

  forceDeafen() {
    this.isDeafened = true;
    for (const [peerId, entry] of this.peers) {
      if (entry.gainNode) entry.gainNode.gain.value = 0;
    }
    this.applyMuteState();
  },

  applyMuteState() {
    if (this.processedMicStream) {
      const track = this.processedMicStream.getAudioTracks()[0];
      if (track) track.enabled = !this.isMuted && !this.isDeafened;
    }
  },

  // ---------- Индикатор "говорит" (жёлтое кольцо вокруг аватарки) ----------

  startSpeakingLoop() {
    if (this._speakingLoopRunning) return;
    this._speakingLoopRunning = true;
    const tick = () => {
      if (!this.callType) { this._speakingLoopRunning = false; return; }
      const speaking = new Set();

      if (this.localAnalyser && !this.isMuted && !this.isDeafened) {
        if (this.getAnalyserLevel(this.localAnalyser) > SPEAKING_THRESHOLD) speaking.add('self');
      }
      for (const [peerId, entry] of this.peers) {
        if (entry.analyser && this.getAnalyserLevel(entry.analyser) > SPEAKING_THRESHOLD) {
          speaking.add(peerId);
        }
      }
      if (this.onSpeakingUpdate) this.onSpeakingUpdate(speaking);
      requestAnimationFrame(tick);
    };
    requestAnimationFrame(tick);
  },

  getAnalyserLevel(analyser) {
    const data = new Uint8Array(analyser.frequencyBinCount);
    analyser.getByteFrequencyData(data);
    let sum = 0;
    for (let i = 0; i < data.length; i++) sum += data[i];
    return sum / data.length;
  },

  // ---------- Завершение звонка ----------

  endCall(notifyPeer = true) {
    if (notifyPeer) {
      if (this.callType === 'direct' && this.callId) {
        this.sendSignal('end', this.callId, null, {});
      } else if (this.callType === 'group' && this.callId) {
        this.sendRaw({ type: 'leave_group_call', channelId: this.callId });
      }
    }
    for (const [, entry] of this.peers) {
      entry.pc.close();
      if (entry.audioEl) entry.audioEl.remove();
    }
    this.peers.clear();

    this.stopMicStream();

    this.callType = null;
    this.callId = null;
    this.callName = null;
    this.isMuted = false;
    this.isDeafened = false;

    if (this.onCallStateChange) this.onCallStateChange('ended');
  }
};
