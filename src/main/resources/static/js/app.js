// ============================================================================
// Основная логика приложения
// ============================================================================

const $ = (id) => document.getElementById(id);

// Глобальная страховка: если где-то падает необработанная ошибка/промис,
// показываем это пользователю тостом вместо того, чтобы кнопка молча "не работала".
window.addEventListener('unhandledrejection', (event) => {
  console.error('Unhandled promise rejection:', event.reason);
  const msg = (event.reason && event.reason.message) ? event.reason.message : String(event.reason);
  toast('⚠️ ' + msg);
});
window.addEventListener('error', (event) => {
  console.error('Unhandled error:', event.error || event.message);
});
const REACTION_EMOJIS = ['❤️', '🔥', '❤️‍🔥', '👍', '👎', '😂', '😮', '😢', '👏', '🎉'];

let myProfile = null;

const peopleCache = {};      // userId -> { nickname, avatarUrl }
let friendsCache = [];
let groupsCache = [];

let currentView = 'friends'; // 'friends' | 'chat' | 'empty'
let friendsSubtab = 'friends'; // 'friends' | 'incoming' | 'outgoing'

// currentChat: { type: 'direct'|'group', id, name, channels, channelId, members, roles, isOwner }
let currentChat = null;

let callSideWidth = parseInt(localStorage.getItem('callSideWidth') || '88', 10);

function cachePerson(p) {
  peopleCache[p.id] = { nickname: p.nickname || p.username, avatarUrl: p.avatarUrl || '', siteRole: p.siteRole || 'USER' };
}

// Админ — зелёный курсив, модератор — синий. Используется везде, где выводится ник.
function styledNameHtml(nickname, siteRole) {
  const escaped = escapeHtml(nickname);
  if (siteRole === 'ADMIN') return `<span class="site-role-admin">${escaped}</span>`;
  if (siteRole === 'MODERATOR') return `<span class="site-role-moderator">${escaped}</span>`;
  return escaped;
}

function defaultAvatar(name) {
  const letter = (name || '?').charAt(0).toUpperCase();
  return 'data:image/svg+xml;utf8,' + encodeURIComponent(
    `<svg xmlns="http://www.w3.org/2000/svg" width="64" height="64"><rect width="64" height="64" fill="#5865f2"/><text x="50%" y="50%" fill="white" font-size="28" text-anchor="middle" dy=".35em" font-family="sans-serif">${letter}</text></svg>`
  );
}

function escapeHtml(str) {
  const div = document.createElement('div');
  div.textContent = str || '';
  return div.innerHTML;
}

function applyTheme(theme) {
  document.documentElement.setAttribute('data-theme', theme === 'light' ? 'light' : 'dark');
}

// ============================================================================
// AUTH
// ============================================================================

function showAuthView(view) {
  $('authLoginView').classList.toggle('hidden', view !== 'login');
  $('authRegisterView').classList.toggle('hidden', view !== 'register');
}

$('goToRegisterLink').addEventListener('click', () => showAuthView('register'));
$('goToLoginLink').addEventListener('click', () => showAuthView('login'));

$('loginSubmitBtn').addEventListener('click', async () => {
  const usernameOrEmail = $('loginUsernameOrEmail').value.trim();
  const password = $('loginPassword').value;
  $('loginError').textContent = '';
  try {
    const data = await Api.post('/api/auth/login', { usernameOrEmail, password });
    Api.setToken(data.token);
    await onLoggedIn();
  } catch (e) {
    $('loginError').textContent = e.message;
  }
});

$('registerSubmitBtn').addEventListener('click', async () => {
  const username = $('regUsername').value.trim();
  const password = $('regPassword').value;
  $('registerError').textContent = '';
  try {
    const data = await Api.post('/api/auth/register', { username, password });
    Api.setToken(data.token);
    await onLoggedIn();
  } catch (e) {
    $('registerError').textContent = e.message;
  }
});

$('logoutBtn').addEventListener('click', () => {
  Voice.endCall(true);
  Api.setToken(null);
  location.reload();
});

async function onLoggedIn() {
  myProfile = await Api.get('/api/profile/me');
  await I18N.load(myProfile.language || 'en');
  applyTheme(myProfile.theme || 'dark');

  $('authScreen').classList.add('hidden');
  $('mainLayout').classList.remove('hidden');

  cachePerson(myProfile);
  renderMyProfileHeader();
  setupAdminTabVisibility();

  Voice.myNickname = myProfile.nickname;
  await Voice.loadIceServers();
  Voice.connectSignaling(myProfile.id, Api.token);
  Voice.onCallStateChange = onCallStateChange;
  Voice.onIncomingCall = onIncomingCall;
  Voice.onIncomingCallCancelled = onIncomingCallCancelled;
  Voice.onGroupPeersChange = renderCallParticipants;
  Voice.onAppEvent = onAppEvent;
  Voice.onForceMuted = () => toast(I18N.t('you_were_muted_notice'));
  Voice.onForceDeafened = () => toast(I18N.t('you_were_deafened_notice'));
  Voice.onSpeakingUpdate = updateSpeakingIndicators;

  await loadFriends();
  await loadGroups();
  renderRail();

  currentView = 'friends';
  renderMainContent();
}

function renderMyProfileHeader() {
  $('myAvatarSmall').src = myProfile.avatarUrl || defaultAvatar(myProfile.nickname || myProfile.username);
}

function toast(text) {
  // простое неблокирующее уведомление
  const el = document.createElement('div');
  el.textContent = text;
  el.style.cssText = 'position:fixed;bottom:20px;left:50%;transform:translateX(-50%);background:var(--bg-tertiary);color:var(--text);padding:10px 18px;border-radius:8px;z-index:900;box-shadow:0 4px 12px rgba(0,0,0,0.4);font-size:14px;';
  document.body.appendChild(el);
  setTimeout(() => el.remove(), 3500);
}

// ============================================================================
// REALTIME EVENTS
// ============================================================================

function onAppEvent(type, payload) {
  if (type === 'friend_request') {
    loadFriendsExtras();
  } else if (type === 'friend_accepted') {
    if (payload && payload.friend) cachePerson(payload.friend);
    loadFriends().then(renderRail);
    if (currentView === 'friends') renderFriendsPanel();
  } else if (type === 'added_to_group') {
    loadGroups().then(renderRail);
  } else if (type === 'kicked_from_group') {
    loadGroups().then(renderRail);
    if (currentChat && currentChat.type === 'group' && currentChat.id === payload.groupId) {
      toast(I18N.t('kicked_notice'));
      currentChat = null;
      currentView = 'friends';
      renderMainContent();
    }
  } else if (type === 'chat_mute_changed') {
    if (currentChat && currentChat.type === 'group' && currentChat.id === payload.groupId) {
      currentChat.myMutedInChat = payload.muted;
      renderChatMuteNotice();
    }
  } else if (type === 'new_direct_message') {
    if (currentChat && currentChat.type === 'direct' && currentChat.id === payload.senderId) {
      appendChatMessage(payload);
    }
  } else if (type === 'new_channel_message') {
    if (currentChat && currentChat.type === 'group' && currentChat.channelId === payload.channelId) {
      appendChatMessage(payload);
    }
  } else if (type === 'message_edited' || type === 'message_reaction_updated') {
    updateExistingMessage(payload);
  } else if (type === 'message_deleted') {
    removeExistingMessage(payload.id);
  }
}

// ============================================================================
// RAIL (друзья + группы вперемешку)
// ============================================================================

$('friendsTabBtn').addEventListener('click', () => {
  currentChat = null;
  currentView = 'friends';
  renderMainContent();
  highlightRail(null);
});

$('createGroupTabBtn').addEventListener('click', () => {
  $('createGroupNameInput').value = '';
  $('createGroupModal').classList.remove('hidden');
});
$('createGroupCloseBtn').addEventListener('click', () => $('createGroupModal').classList.add('hidden'));
$('createGroupConfirmBtn').addEventListener('click', async () => {
  const name = $('createGroupNameInput').value.trim();
  if (!name) return;
  try {
    await Api.post('/api/groups', { name });
    $('createGroupModal').classList.add('hidden');
    await loadGroups();
    renderRail();
  } catch (e) {
    alert(e.message);
  }
});

function renderRail() {
  const container = $('railList');
  container.innerHTML = '';

  const items = [
    ...friendsCache.map(f => ({ kind: 'direct', id: f.id, name: f.nickname, avatarUrl: f.avatarUrl, online: f.online })),
    ...groupsCache.map(g => ({ kind: 'group', id: g.id, name: g.name, online: g.onlineCount, total: g.memberCount }))
  ].sort((a, b) => a.name.localeCompare(b.name));

  items.forEach(item => {
    const el = document.createElement('div');
    el.className = 'rail-item';
    if (currentChat && currentChat.type === item.kind.replace('direct', 'direct') && currentChat.id === item.id) {
      el.classList.add('active');
    }
    const isGroup = item.kind === 'group';
    const avatarSrc = isGroup ? defaultAvatar(item.name) : (item.avatarUrl || defaultAvatar(item.name));
    el.innerHTML = `<img src="${avatarSrc}">` +
      (isGroup ? `<span class="group-badge">${item.online}/${item.total}</span>`
               : (item.online ? '<span class="online-badge"></span>' : ''));

    el.addEventListener('click', () => {
      openChat(isGroup ? 'group' : 'direct', item.id, item.name);
    });
    el.addEventListener('mouseenter', (e) => showRailTooltip(e, item, isGroup));
    el.addEventListener('mouseleave', hideRailTooltip);

    container.appendChild(el);
  });
}

function highlightRail(activeKey) {
  document.querySelectorAll('.rail-item').forEach(el => el.classList.remove('active'));
}

let railTooltipEl = null;
function showRailTooltip(e, item, isGroup) {
  hideRailTooltip();
  const tip = document.createElement('div');
  tip.className = 'rail-tooltip';
  tip.textContent = isGroup ? `${item.name} — ${item.online}/${item.total} ${I18N.t('online')}` : item.name;
  document.body.appendChild(tip);
  const rect = e.currentTarget.getBoundingClientRect();
  tip.style.left = (rect.right + 10) + 'px';
  tip.style.top = (rect.top + rect.height / 2 - tip.offsetHeight / 2) + 'px';
  railTooltipEl = tip;
}
function hideRailTooltip() {
  if (railTooltipEl) { railTooltipEl.remove(); railTooltipEl = null; }
}

// ============================================================================
// MAIN CONTENT DISPATCH
// ============================================================================

function renderMainContent() {
  if (currentView === 'friends') {
    renderFriendsPanel();
  } else if (currentView === 'chat' && currentChat) {
    renderChatView();
  } else {
    $('mainContent').innerHTML = `<div style="height:100%;display:flex;align-items:center;justify-content:center;color:var(--text-muted);text-align:center;padding:40px;">${I18N.t('empty_state_hint')}</div>`;
  }
}

// ============================================================================
// FRIENDS PANEL
// ============================================================================

async function loadFriends() {
  friendsCache = await Api.get('/api/friends');
  friendsCache.forEach(cachePerson);
}

async function loadFriendsExtras() {
  if (currentView === 'friends') renderFriendsPanel();
}

function renderFriendsPanel() {
  const container = $('mainContent');
  container.innerHTML = `
    <h2 data-i18n="friends_title">${I18N.t('friends_title')}</h2>
    <div class="row-input">
      <input type="text" id="addFriendInput" placeholder="${I18N.t('add_friend_placeholder')}">
      <button id="addFriendBtn">${I18N.t('send_request')}</button>
    </div>
    <div class="subtabs">
      <div class="subtab ${friendsSubtab === 'friends' ? 'active' : ''}" data-tab="friends">${I18N.t('friends_title')}</div>
      <div class="subtab ${friendsSubtab === 'incoming' ? 'active' : ''}" data-tab="incoming">${I18N.t('incoming_requests')}</div>
      <div class="subtab ${friendsSubtab === 'outgoing' ? 'active' : ''}" data-tab="outgoing">${I18N.t('outgoing_requests')}</div>
    </div>
    <div id="friendsSubtabContent"></div>
  `;

  $('addFriendBtn').addEventListener('click', async () => {
    const username = $('addFriendInput').value.trim();
    if (!username) return;
    try {
      await Api.post(`/api/friends/request/${encodeURIComponent(username)}`);
      $('addFriendInput').value = '';
      if (friendsSubtab === 'outgoing') renderFriendsSubtabContent();
    } catch (e) { alert(e.message); }
  });

  container.querySelectorAll('.subtab').forEach(tab => {
    tab.addEventListener('click', () => {
      friendsSubtab = tab.dataset.tab;
      container.querySelectorAll('.subtab').forEach(t => t.classList.remove('active'));
      tab.classList.add('active');
      renderFriendsSubtabContent();
    });
  });

  renderFriendsSubtabContent();
}

async function renderFriendsSubtabContent() {
  const el = $('friendsSubtabContent');
  if (!el) return;
  el.innerHTML = '';

  if (friendsSubtab === 'friends') {
    await loadFriends();
    if (friendsCache.length === 0) {
      el.innerHTML = `<div style="color:var(--text-muted)">${I18N.t('no_friends')}</div>`;
      return;
    }
    friendsCache.forEach(f => {
      const row = document.createElement('div');
      row.className = 'list-card';
      row.innerHTML = `
        <img class="avatar-small" src="${f.avatarUrl || defaultAvatar(f.nickname)}">
        <div class="name">${styledNameHtml(f.nickname, f.siteRole)}${f.online ? '<span class="online-dot"></span>' : ''}</div>
        <button class="btn-call" data-a="chat">💬</button>
        <button class="btn-call" data-a="call">${I18N.t('call')}</button>
        <button class="btn-remove" data-a="remove">${I18N.t('remove_friend')}</button>
      `;
      row.querySelector('[data-a="chat"]').addEventListener('click', () => openChat('direct', f.id, f.nickname));
      row.querySelector('[data-a="call"]').addEventListener('click', async () => {
        try { await Voice.startCall(f.id, f.nickname); }
        catch (e) { toast('Не удалось начать звонок: ' + e.message); }
      });
      row.querySelector('[data-a="remove"]').addEventListener('click', async () => {
        await Api.del(`/api/friends/${f.id}`);
        await loadFriends(); renderRail(); renderFriendsSubtabContent();
      });
      el.appendChild(row);
    });
  } else if (friendsSubtab === 'incoming') {
    const requests = await Api.get('/api/friends/requests');
    if (requests.length === 0) {
      el.innerHTML = `<div style="color:var(--text-muted)">${I18N.t('no_requests')}</div>`;
      return;
    }
    requests.forEach(r => {
      const row = document.createElement('div');
      row.className = 'list-card';
      row.innerHTML = `
        <img class="avatar-small" src="${r.avatarUrl || defaultAvatar(r.nickname)}">
        <div class="name">${escapeHtml(r.nickname)}</div>
        <button class="btn-accept" data-a="accept">${I18N.t('accept')}</button>
        <button class="btn-decline" data-a="decline">${I18N.t('decline')}</button>
      `;
      row.querySelector('[data-a="accept"]').addEventListener('click', async () => {
        await Api.post(`/api/friends/accept/${r.requestId}`);
        await loadFriends(); renderRail(); renderFriendsSubtabContent();
      });
      row.querySelector('[data-a="decline"]').addEventListener('click', async () => {
        await Api.post(`/api/friends/decline/${r.requestId}`);
        renderFriendsSubtabContent();
      });
      el.appendChild(row);
    });
  } else if (friendsSubtab === 'outgoing') {
    const requests = await Api.get('/api/friends/requests/outgoing');
    if (requests.length === 0) {
      el.innerHTML = `<div style="color:var(--text-muted)">${I18N.t('no_outgoing')}</div>`;
      return;
    }
    requests.forEach(r => {
      const row = document.createElement('div');
      row.className = 'list-card';
      row.innerHTML = `
        <img class="avatar-small" src="${r.avatarUrl || defaultAvatar(r.nickname)}">
        <div class="name">${escapeHtml(r.nickname)}</div>
        <button class="btn-decline" data-a="cancel">${I18N.t('cancel_request')}</button>
      `;
      row.querySelector('[data-a="cancel"]').addEventListener('click', async () => {
        await Api.del(`/api/friends/requests/${r.requestId}`);
        renderFriendsSubtabContent();
      });
      el.appendChild(row);
    });
  }
}

// ============================================================================
// GROUPS
// ============================================================================

async function loadGroups() {
  groupsCache = await Api.get('/api/groups');
}

// ============================================================================
// CHAT VIEW (fullscreen внутри контентной области)
// ============================================================================

async function openChat(type, id, name) {
  currentChat = { type, id, name, channels: [], channelId: null, members: [], roles: [], isOwner: false, myMutedInChat: false };
  currentView = 'chat';

  if (type === 'group') {
    const group = groupsCache.find(g => g.id === id);
    currentChat.isOwner = !!(group && group.ownerId === myProfile.id);
    const [channels, members, roles] = await Promise.all([
      Api.get(`/api/groups/${id}/channels`),
      Api.get(`/api/groups/${id}/members`),
      Api.get(`/api/groups/${id}/roles`)
    ]);
    members.forEach(cachePerson);
    currentChat.channels = channels;
    currentChat.members = members;
    currentChat.roles = roles;
    const myMember = members.find(m => m.id === myProfile.id);
    currentChat.myMutedInChat = myMember ? myMember.mutedInChat : false;
    const firstText = channels.find(c => c.type === 'TEXT');
    currentChat.channelId = firstText ? firstText.id : null;
  }

  renderMainContent();
}

function hasGroupPermission(permKey) {
  if (!currentChat || currentChat.type !== 'group') return false;
  if (currentChat.isOwner) return true;
  const myMember = currentChat.members.find(m => m.id === myProfile.id);
  if (!myMember || !myMember.roleId) return false;
  const role = currentChat.roles.find(r => r.id === myMember.roleId);
  return role ? !!role[permKey] : false;
}

function renderChatView() {
  const container = $('mainContent');
  container.style.padding = '0';
  const isGroup = currentChat.type === 'group';

  container.innerHTML = `
    <div class="chat-fullscreen">
      <div class="chat-header">
        <button class="chat-back-btn" id="chatBackBtn">←</button>
        <div class="chat-header-info">
          <div class="chat-header-name">${escapeHtml(currentChat.name)}</div>
          <div class="chat-header-sub">${isGroup ? (currentChat.members.length + ' ' + I18N.t('group_members').toLowerCase()) : ''}</div>
        </div>
        <div class="chat-header-actions">
          ${isGroup ? `
            <button id="chatAddMembersBtn">${I18N.t('add_members')}</button>
            <button id="chatMembersBtn">${I18N.t('group_members')}</button>
            ${currentChat.isOwner ? `<button id="chatRolesBtn">${I18N.t('group_roles')}</button>` : ''}
          ` : `<button id="chatCallBtn">📞 ${I18N.t('call')}</button>`}
        </div>
      </div>
      <div class="chat-body">
        ${isGroup ? '<div class="channels-col" id="channelsCol"></div>' : ''}
        <div class="chat-messages-col">
          <div class="chat-messages" id="chatMessages"></div>
          <div id="chatMutedNotice" class="chat-muted-notice hidden"></div>
          <div class="chat-input-row">
            <input type="text" id="chatInput" placeholder="${I18N.t('type_message')}">
            <button id="chatSendBtn">${I18N.t('send')}</button>
          </div>
        </div>
      </div>
    </div>
  `;

  $('chatBackBtn').addEventListener('click', () => {
    currentChat = null;
    currentView = 'friends';
    $('mainContent').style.padding = '';
    renderMainContent();
  });

  if (isGroup) {
    renderChannelsCol();
    $('chatAddMembersBtn').addEventListener('click', openAddMembersModal);
    $('chatMembersBtn').addEventListener('click', openMembersModal);
    if (currentChat.isOwner) $('chatRolesBtn').addEventListener('click', openRolesModal);
    if (currentChat.channelId) loadChannelMessages(currentChat.channelId);
    renderChatMuteNotice();
  } else {
    $('chatCallBtn').addEventListener('click', () => Voice.startCall(currentChat.id, currentChat.name));
    loadDirectMessages();
  }

  $('chatSendBtn').addEventListener('click', sendChatMessage);
  $('chatInput').addEventListener('keydown', (e) => { if (e.key === 'Enter') sendChatMessage(); });
}

function renderChatMuteNotice() {
  const notice = $('chatMutedNotice');
  const input = $('chatInput');
  const sendBtn = $('chatSendBtn');
  if (!notice) return;
  if (currentChat.myMutedInChat) {
    notice.textContent = I18N.t('you_are_muted_in_chat');
    notice.classList.remove('hidden');
    if (input) input.disabled = true;
    if (sendBtn) sendBtn.disabled = true;
  } else {
    notice.classList.add('hidden');
    if (input) input.disabled = false;
    if (sendBtn) sendBtn.disabled = false;
  }
}

function renderChannelsCol() {
  const col = $('channelsCol');
  const textChannels = currentChat.channels.filter(c => c.type === 'TEXT');
  const voiceChannels = currentChat.channels.filter(c => c.type === 'VOICE');

  col.innerHTML = `
    <div class="section-title">${I18N.t('text_channels')}
      ${currentChat.isOwner && textChannels.length < 5 ? `<span class="channel-add-btn" id="addTextChannelBtn">＋</span>` : ''}
    </div>
    <div id="textChannelsList"></div>
    <div class="section-title">${I18N.t('voice_channels')}
      ${currentChat.isOwner && voiceChannels.length < 5 ? `<span class="channel-add-btn" id="addVoiceChannelBtn">＋</span>` : ''}
    </div>
    <div id="voiceChannelsList"></div>
  `;

  const textList = $('textChannelsList');
  textChannels.forEach(c => {
    const item = document.createElement('div');
    item.className = 'channel-item' + (c.id === currentChat.channelId ? ' active' : '');
    item.textContent = '# ' + c.name;
    item.title = c.description || '';
    item.addEventListener('click', () => {
      currentChat.channelId = c.id;
      renderChannelsCol();
      loadChannelMessages(c.id);
    });
    textList.appendChild(item);
  });

  const voiceList = $('voiceChannelsList');
  voiceChannels.forEach(c => {
    const item = document.createElement('div');
    item.className = 'channel-item';
    item.textContent = '🔊 ' + c.name;
    item.title = c.description || '';
    item.addEventListener('click', async () => {
      try { await Voice.joinGroupCall(c.id, c.name); }
      catch (e) { toast('Не удалось подключиться к каналу: ' + e.message); }
    });
    voiceList.appendChild(item);
  });

  const addTextBtn = $('addTextChannelBtn');
  if (addTextBtn) addTextBtn.addEventListener('click', () => openCreateChannelModal('TEXT'));
  const addVoiceBtn = $('addVoiceChannelBtn');
  if (addVoiceBtn) addVoiceBtn.addEventListener('click', () => openCreateChannelModal('VOICE'));
}

// ---------- сообщения ----------

async function loadDirectMessages() {
  try {
    const messages = await Api.get(`/api/messages/direct/${currentChat.id}`);
    renderMessageList(messages);
  } catch (e) { alert(e.message); }
}

async function loadChannelMessages(channelId) {
  try {
    const messages = await Api.get(`/api/messages/channel/${channelId}`);
    renderMessageList(messages);
  } catch (e) { alert(e.message); }
}

function renderMessageList(messages) {
  const container = $('chatMessages');
  if (!container) return;
  container.innerHTML = '';
  if (messages.length === 0) {
    container.innerHTML = `<div style="color:var(--text-muted); text-align:center;">${I18N.t('no_messages')}</div>`;
    return;
  }
  messages.forEach(m => appendChatMessage(m));
}

function appendChatMessage(m) {
  const container = $('chatMessages');
  if (!container) return;
  const placeholder = container.querySelector('div[style*="text-align:center"]');
  if (placeholder) container.innerHTML = '';

  const mine = m.senderId === myProfile.id;
  const person = peopleCache[m.senderId] || { nickname: '#' + m.senderId, avatarUrl: '' };
  const time = new Date(m.createdAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });

  const row = document.createElement('div');
  row.className = 'chat-message-row' + (mine ? ' mine' : '');
  row.dataset.messageId = m.id;

  const canEdit = mine || hasGroupPermission('canEditOthersMessages');
  const canDelete = mine || hasGroupPermission('canDeleteOthersMessages');

  row.innerHTML = `
    <img class="msg-avatar" src="${person.avatarUrl || defaultAvatar(person.nickname)}">
    <div>
      <div class="chat-message">
        <div class="msg-actions">
          <button data-a="react">➕</button>
          ${canEdit ? '<button data-a="edit">✏️</button>' : ''}
          ${canDelete ? '<button data-a="delete">🗑️</button>' : ''}
        </div>
        <div class="meta">${!mine ? styledNameHtml(person.nickname, person.siteRole) + ' · ' : ''}${time}${m.edited ? '<span class="edited-tag">' + I18N.t('edited') + '</span>' : ''}</div>
        <div class="msg-content">${escapeHtml(m.content)}</div>
      </div>
      <div class="reactions-row" id="reactions-${m.id}"></div>
    </div>
  `;

  renderReactions(m.id, m.reactions || []);

  row.querySelector('[data-a="react"]').addEventListener('click', (e) => openReactionPicker(e, m.id));
  const editBtn = row.querySelector('[data-a="edit"]');
  if (editBtn) editBtn.addEventListener('click', () => editMessage(m.id, m.content));
  const delBtn = row.querySelector('[data-a="delete"]');
  if (delBtn) delBtn.addEventListener('click', () => deleteMessage(m.id));

  container.appendChild(row);
  container.scrollTop = container.scrollHeight;
}

function renderReactions(messageId, reactions) {
  const el = $('reactions-' + messageId);
  if (!el) return;
  el.innerHTML = '';
  reactions.forEach(r => {
    const pill = document.createElement('div');
    pill.className = 'reaction-pill' + (r.reactedByMe ? ' reacted' : '');
    pill.innerHTML = `<span>${r.emoji}</span><span>${r.count}</span>`;
    pill.addEventListener('click', () => toggleReaction(messageId, r.emoji));
    el.appendChild(pill);
  });
}

function openReactionPicker(e, messageId) {
  e.stopPropagation();
  const picker = $('reactionPicker');
  picker.innerHTML = '';
  REACTION_EMOJIS.forEach(emoji => {
    const span = document.createElement('span');
    span.textContent = emoji;
    span.addEventListener('click', () => {
      toggleReaction(messageId, emoji);
      picker.classList.add('hidden');
    });
    picker.appendChild(span);
  });
  const rect = e.currentTarget.getBoundingClientRect();
  picker.style.left = rect.left + 'px';
  picker.style.top = (rect.top - 50) + 'px';
  picker.classList.remove('hidden');
}

document.addEventListener('click', (e) => {
  const picker = $('reactionPicker');
  if (picker && !picker.contains(e.target)) picker.classList.add('hidden');
});

async function toggleReaction(messageId, emoji) {
  try {
    const updated = await Api.post(`/api/messages/${messageId}/reactions`, { emoji });
    renderReactions(messageId, updated.reactions || []);
  } catch (e) { alert(e.message); }
}

async function editMessage(messageId, oldContent) {
  const newContent = prompt(I18N.t('edit_message') + ':', oldContent);
  if (newContent === null || !newContent.trim() || newContent === oldContent) return;
  try {
    const updated = await Api.put(`/api/messages/${messageId}`, { content: newContent.trim() });
    updateExistingMessage(updated);
  } catch (e) { alert(e.message); }
}

async function deleteMessage(messageId) {
  if (!confirm(I18N.t('delete_message') + '?')) return;
  try {
    await Api.del(`/api/messages/${messageId}`);
    removeExistingMessage(messageId);
  } catch (e) { alert(e.message); }
}

function updateExistingMessage(m) {
  const row = document.querySelector(`.chat-message-row[data-message-id="${m.id}"]`);
  if (!row) return;
  const contentEl = row.querySelector('.msg-content');
  if (contentEl) contentEl.textContent = m.content;
  const metaEl = row.querySelector('.meta');
  if (metaEl && m.edited && !metaEl.querySelector('.edited-tag')) {
    const tag = document.createElement('span');
    tag.className = 'edited-tag';
    tag.textContent = I18N.t('edited');
    metaEl.appendChild(tag);
  }
  renderReactions(m.id, m.reactions || []);
}

function removeExistingMessage(messageId) {
  const row = document.querySelector(`.chat-message-row[data-message-id="${messageId}"]`);
  if (row) row.remove();
}

async function sendChatMessage() {
  if (!currentChat) return;
  const input = $('chatInput');
  const content = input.value.trim();
  if (!content) return;
  try {
    let saved;
    if (currentChat.type === 'direct') {
      saved = await Api.post(`/api/messages/direct/${currentChat.id}`, { content });
    } else {
      if (!currentChat.channelId) return;
      saved = await Api.post(`/api/messages/channel/${currentChat.channelId}`, { content });
    }
    appendChatMessage(saved);
    input.value = '';
  } catch (e) {
    alert(e.message);
  }
}

// ============================================================================
// ADD MEMBERS
// ============================================================================

async function openAddMembersModal() {
  const friends = await Api.get(`/api/groups/${currentChat.id}/addable-friends`);
  const container = $('addMembersList');
  container.innerHTML = '';
  if (friends.length === 0) {
    container.innerHTML = `<div style="color:var(--text-muted)">${I18N.t('no_addable_friends')}</div>`;
  } else {
    friends.forEach(f => {
      const row = document.createElement('label');
      row.className = 'pickable-row';
      row.innerHTML = `
        <img src="${f.avatarUrl || defaultAvatar(f.nickname)}">
        <span>${escapeHtml(f.nickname)}</span>
        <input type="checkbox" value="${escapeHtml(f.username)}">
      `;
      container.appendChild(row);
    });
  }
  $('addMembersModal').classList.remove('hidden');
}
$('addMembersCloseBtn').addEventListener('click', () => $('addMembersModal').classList.add('hidden'));
$('addMembersConfirmBtn').addEventListener('click', async () => {
  const checked = Array.from(document.querySelectorAll('#addMembersList input[type=checkbox]:checked')).map(cb => cb.value);
  for (const username of checked) {
    try { await Api.post(`/api/groups/${currentChat.id}/members/${encodeURIComponent(username)}`); } catch (e) { /* skip */ }
  }
  $('addMembersModal').classList.add('hidden');
  await openChat('group', currentChat.id, currentChat.name);
});

// ============================================================================
// MEMBERS / MODERATION
// ============================================================================

async function openMembersModal() {
  const members = await Api.get(`/api/groups/${currentChat.id}/members`);
  members.forEach(cachePerson);
  currentChat.members = members;

  const container = $('membersList');
  container.innerHTML = '';
  members.forEach(m => {
    const row = document.createElement('div');
    row.className = 'list-card';
    const canKick = hasGroupPermission('canKickMembers') && m.id !== myProfile.id;
    const canMuteChat = hasGroupPermission('canMuteInChat') && m.id !== myProfile.id;
    row.innerHTML = `
      <img class="avatar-small" src="${m.avatarUrl || defaultAvatar(m.nickname)}">
      <div class="member-row-extra" style="flex:1">
        <span class="name" style="flex:none">${styledNameHtml(m.nickname, m.siteRole)}${m.online ? '<span class="online-dot"></span>' : ''}</span>
        ${m.roleName ? `<span class="role-badge">${escapeHtml(m.roleName)}</span>` : ''}
      </div>
      ${currentChat.isOwner ? `<select data-a="role"></select>` : ''}
      ${canMuteChat ? `<button data-a="mutechat">${m.mutedInChat ? I18N.t('unmute_in_chat') : I18N.t('mute_in_chat')}</button>` : ''}
      ${canKick ? `<button class="btn-remove" data-a="kick">${I18N.t('kick_member')}</button>` : ''}
    `;

    if (currentChat.isOwner) {
      const select = row.querySelector('[data-a="role"]');
      currentChat.roles.forEach(r => {
        const opt = document.createElement('option');
        opt.value = r.id; opt.textContent = r.name;
        if (r.id === m.roleId) opt.selected = true;
        select.appendChild(opt);
      });
      select.addEventListener('change', async () => {
        try {
          await Api.post(`/api/groups/${currentChat.id}/roles/${select.value}/assign/${m.id}`);
          toast(I18N.t('assign_role') + ' ✓');
        } catch (e) { alert(e.message); }
      });
    }

    const muteBtn = row.querySelector('[data-a="mutechat"]');
    if (muteBtn) muteBtn.addEventListener('click', async () => {
      try {
        await Api.put(`/api/groups/${currentChat.id}/members/${m.id}/mute-chat`, { muted: !m.mutedInChat });
        openMembersModal();
      } catch (e) { alert(e.message); }
    });

    const kickBtn = row.querySelector('[data-a="kick"]');
    if (kickBtn) kickBtn.addEventListener('click', async () => {
      try {
        await Api.post(`/api/groups/${currentChat.id}/members/${m.id}/kick`);
        openMembersModal();
      } catch (e) { alert(e.message); }
    });

    container.appendChild(row);
  });

  $('membersModal').classList.remove('hidden');
}
$('membersCloseBtn').addEventListener('click', () => $('membersModal').classList.add('hidden'));

// ============================================================================
// CHANNELS
// ============================================================================

let pendingChannelType = 'TEXT';
function openCreateChannelModal(type) {
  pendingChannelType = type;
  $('newChannelType').value = type;
  $('newChannelName').value = '';
  $('newChannelDescription').value = '';
  $('createChannelError').textContent = '';
  $('createChannelModal').classList.remove('hidden');
}
$('createChannelCloseBtn').addEventListener('click', () => $('createChannelModal').classList.add('hidden'));
$('newChannelType').addEventListener('change', (e) => { pendingChannelType = e.target.value; });
$('createChannelConfirmBtn').addEventListener('click', async () => {
  const name = $('newChannelName').value.trim();
  const description = $('newChannelDescription').value.trim();
  if (!name) return;
  try {
    await Api.post(`/api/groups/${currentChat.id}/channels`, { type: $('newChannelType').value, name, description });
    $('createChannelModal').classList.add('hidden');
    const channels = await Api.get(`/api/groups/${currentChat.id}/channels`);
    currentChat.channels = channels;
    renderChannelsCol();
  } catch (e) {
    $('createChannelError').textContent = e.message;
  }
});

// ============================================================================
// ROLES
// ============================================================================

async function openRolesModal() {
  const roles = await Api.get(`/api/groups/${currentChat.id}/roles`);
  currentChat.roles = roles;
  const container = $('rolesList');
  container.innerHTML = '';
  roles.forEach(r => container.appendChild(buildRoleCard(r)));
  $('rolesModal').classList.remove('hidden');
}
$('rolesCloseBtn').addEventListener('click', () => $('rolesModal').classList.add('hidden'));

function buildRoleCard(role) {
  const card = document.createElement('div');
  card.className = 'role-card';
  const perms = [
    ['canEditOthersMessages', 'permission_edit_messages'],
    ['canDeleteOthersMessages', 'permission_delete_messages'],
    ['canKickMembers', 'permission_kick'],
    ['canAddMembers', 'permission_add_members'],
    ['canMuteMembers', 'permission_mute'],
    ['canDeafenMembers', 'permission_deafen'],
    ['canMuteInChat', 'permission_mute_chat'],
  ];
  card.innerHTML = `
    <div class="role-card-header">
      <input type="text" value="${escapeHtml(role.name)}" data-f="name" style="background:var(--bg-secondary);border:1px solid var(--border);color:var(--text);border-radius:4px;padding:4px 8px;">
      ${!role.builtIn ? `<button class="danger-btn" data-a="delete">${I18N.t('delete_role')}</button>` : ''}
    </div>
    <div class="role-perm-grid">
      ${perms.map(([key, labelKey]) => `<label><input type="checkbox" data-f="${key}" ${role[key] ? 'checked' : ''}> ${I18N.t(labelKey)}</label>`).join('')}
    </div>
    <div class="role-slowmode">
      <span>${I18N.t('slow_mode_seconds')}</span>
      <input type="number" min="0" max="60" data-f="slowModeSeconds" value="${role.slowModeSeconds}">
      <button class="primary-btn" data-a="save" style="margin-left:auto;padding:6px 12px;">${I18N.t('save_role')}</button>
    </div>
  `;

  card.querySelector('[data-a="save"]').addEventListener('click', async () => {
    const body = { name: card.querySelector('[data-f="name"]').value.trim(), slowModeSeconds: parseInt(card.querySelector('[data-f="slowModeSeconds"]').value || '0', 10) };
    perms.forEach(([key]) => { body[key] = card.querySelector(`[data-f="${key}"]`).checked; });
    try {
      if (role.id) {
        await Api.put(`/api/groups/${currentChat.id}/roles/${role.id}`, body);
      } else {
        await Api.post(`/api/groups/${currentChat.id}/roles`, body);
      }
      openRolesModal();
    } catch (e) { alert(e.message); }
  });

  const delBtn = card.querySelector('[data-a="delete"]');
  if (delBtn) delBtn.addEventListener('click', async () => {
    if (!confirm(I18N.t('delete_role') + '?')) return;
    try {
      await Api.del(`/api/groups/${currentChat.id}/roles/${role.id}`);
      openRolesModal();
    } catch (e) { alert(e.message); }
  });

  return card;
}

$('addRoleBtn').addEventListener('click', () => {
  const container = $('rolesList');
  container.appendChild(buildRoleCard({
    name: 'New role', builtIn: false, slowModeSeconds: 0,
    canEditOthersMessages: false, canDeleteOthersMessages: false, canKickMembers: false,
    canAddMembers: false, canMuteMembers: false, canDeafenMembers: false, canMuteInChat: false
  }));
});

// ============================================================================
// SETTINGS
// ============================================================================

$('settingsBtn').addEventListener('click', async () => {
  try {
    await openSettingsModal();
  } catch (e) {
    console.error(e);
    toast('Не удалось открыть настройки: ' + e.message);
  }
});
$('settingsCloseBtn').addEventListener('click', () => $('settingsModal').classList.add('hidden'));

document.querySelectorAll('.settings-tab').forEach(tab => {
  tab.addEventListener('click', () => {
    document.querySelectorAll('.settings-tab').forEach(t => t.classList.remove('active'));
    tab.classList.add('active');
    document.querySelectorAll('.settings-pane').forEach(p => p.classList.add('hidden'));
    $('settingsPane' + tab.dataset.pane.charAt(0).toUpperCase() + tab.dataset.pane.slice(1)).classList.remove('hidden');
  });
});

async function openSettingsModal() {
  // Модалку открываем сразу — если какая-то вкладка не подгрузится (ошибка сети и т.п.),
  // это не должно мешать открытию настроек целиком.
  $('settingsModal').classList.remove('hidden');
  try {
    await renderAccountPane();
  } catch (e) {
    console.error(e);
    $('settingsPaneAccount').innerHTML = `<div class="error-text">${e.message}</div>`;
  }
  try {
    renderVoicePane();
  } catch (e) { console.error(e); }
  renderAppearancePane();
  renderLanguagePane();
}

async function renderAccountPane() {
  const cooldowns = await Api.get('/api/account/cooldowns');
  const pane = $('settingsPaneAccount');
  pane.innerHTML = `
    <div class="settings-field" style="display:flex;align-items:center;gap:16px;">
      <img id="settingsAvatarPreview" src="${myProfile.avatarUrl || defaultAvatar(myProfile.nickname)}" style="width:64px;height:64px;border-radius:50%;object-fit:cover;background:var(--accent);">
      <div>
        <input type="file" id="settingsAvatarInput" accept="image/*" class="hidden">
        <button class="primary-btn" id="settingsChooseAvatarBtn">${I18N.t('choose_avatar')}</button>
      </div>
    </div>
    <div class="settings-field">
      <label>${I18N.t('nickname_label')}</label>
      <input type="text" id="setNickname" value="${escapeHtml(myProfile.nickname || '')}">
      <button class="primary-btn" id="saveNicknameBtn" style="margin-top:8px;">${I18N.t('change_nickname')}</button>
      ${!cooldowns.nickname ? `<div class="cooldown-note">⏳</div>` : ''}
    </div>
    <div class="settings-field">
      <label>${I18N.t('username')}</label>
      <input type="text" id="setUsername" value="${escapeHtml(myProfile.username || '')}">
      <button class="primary-btn" id="saveUsernameBtn" style="margin-top:8px;">${I18N.t('change_username')}</button>
      ${!cooldowns.username ? `<div class="cooldown-note">⏳</div>` : ''}
    </div>
    <div class="settings-field">
      <label>${I18N.t('current_password')} / ${I18N.t('new_password')}</label>
      <input type="password" id="setOldPassword" placeholder="${I18N.t('current_password')}">
      <input type="password" id="setNewPassword" placeholder="${I18N.t('new_password')}" style="margin-top:6px;">
      <div class="hint-text">${I18N.t('password_hint')}</div>
      <button class="primary-btn" id="savePasswordBtn">${I18N.t('change_password')}</button>
      ${!cooldowns.password ? `<div class="cooldown-note">⏳</div>` : ''}
    </div>
    <div class="settings-field">
      <label>${I18N.t('current_email')}: ${escapeHtml(myProfile.email || '—')}</label>
      <input type="email" id="setNewEmail" placeholder="${I18N.t('new_email')}">
      <input type="password" id="setEmailPassword" placeholder="${I18N.t('current_password')}" style="margin-top:6px;">
      <button class="primary-btn" id="requestEmailChangeBtn">${I18N.t('change_email')}</button>
      ${!cooldowns.email ? `<div class="cooldown-note">⏳</div>` : ''}
      <div class="hidden" id="emailCodeRow" style="margin-top:8px;">
        <input type="text" id="setEmailCode" placeholder="${I18N.t('code')}">
        <button class="primary-btn" id="confirmEmailChangeBtn" style="margin-top:6px;">${I18N.t('confirm')}</button>
      </div>
    </div>
    <div class="error-text" id="accountSettingsError"></div>
  `;

  $('saveNicknameBtn').addEventListener('click', async () => {
    try {
      const res = await Api.put('/api/account/nickname', { nickname: $('setNickname').value.trim() });
      myProfile.nickname = res.nickname;
      cachePerson(myProfile);
      renderRail();
    } catch (e) { $('accountSettingsError').textContent = e.message; }
  });

  $('saveUsernameBtn').addEventListener('click', async () => {
    try {
      const res = await Api.put('/api/account/username', { username: $('setUsername').value.trim() });
      myProfile.username = res.username;
    } catch (e) { $('accountSettingsError').textContent = e.message; }
  });

  $('savePasswordBtn').addEventListener('click', async () => {
    try {
      await Api.put('/api/account/password', { oldPassword: $('setOldPassword').value, newPassword: $('setNewPassword').value });
      $('setOldPassword').value = ''; $('setNewPassword').value = '';
      toast('✓');
    } catch (e) { $('accountSettingsError').textContent = e.message; }
  });

  $('requestEmailChangeBtn').addEventListener('click', async () => {
    try {
      await Api.post('/api/account/email/request-change', { newEmail: $('setNewEmail').value.trim(), password: $('setEmailPassword').value });
      $('emailCodeRow').classList.remove('hidden');
    } catch (e) { $('accountSettingsError').textContent = e.message; }
  });

  $('confirmEmailChangeBtn').addEventListener('click', async () => {
    try {
      const res = await Api.post('/api/account/email/confirm-change', { code: $('setEmailCode').value.trim() });
      myProfile.email = res.email;
      $('emailCodeRow').classList.add('hidden');
      toast('✓');
    } catch (e) { $('accountSettingsError').textContent = e.message; }
  });

  $('settingsChooseAvatarBtn').addEventListener('click', () => $('settingsAvatarInput').click());
  $('settingsAvatarInput').addEventListener('change', async (e) => {
    const file = e.target.files[0];
    if (!file) return;
    const formData = new FormData();
    formData.append('file', file);
    try {
      const res = await Api.postForm('/api/profile/avatar', formData);
      myProfile.avatarUrl = res.avatarUrl;
      cachePerson(myProfile);
      $('settingsAvatarPreview').src = res.avatarUrl;
      renderMyProfileHeader();
      renderRail();
    } catch (e2) {
      $('accountSettingsError').textContent = e2.message;
    }
  });
}

async function renderVoicePane() {
  const pane = $('settingsPaneVoice');
  pane.innerHTML = `
    <div class="settings-field">
      <label>${I18N.t('mic_device')}</label>
      <select id="setMicDevice"></select>
    </div>
    <div class="settings-field">
      <label>${I18N.t('mic_volume')}: <span id="micVolumeLabel">${Math.round(Voice.micVolume * 100)}%</span></label>
      <input type="range" min="0" max="200" value="${Math.round(Voice.micVolume * 100)}" id="setMicVolume">
    </div>
  `;
  const devices = await Voice.listMicDevices();
  const select = $('setMicDevice');
  select.innerHTML = '';
  devices.forEach((d, i) => {
    const opt = document.createElement('option');
    opt.value = d.deviceId;
    opt.textContent = d.label || ('Microphone ' + (i + 1));
    if (d.deviceId === Voice.micDeviceId) opt.selected = true;
    select.appendChild(opt);
  });
  select.addEventListener('change', () => Voice.setMicDevice(select.value));

  $('setMicVolume').addEventListener('input', (e) => {
    const value = e.target.value / 100;
    $('micVolumeLabel').textContent = e.target.value + '%';
    Voice.setMicVolume(value);
  });
}

function renderAppearancePane() {
  const pane = $('settingsPaneAppearance');
  const current = myProfile.theme || 'dark';
  pane.innerHTML = `
    <div class="settings-field">
      <label>${I18N.t('theme_label')}</label>
      <div class="theme-toggle-row">
        <div class="theme-option ${current === 'dark' ? 'active' : ''}" data-theme="dark">🌙 ${I18N.t('theme_dark')}</div>
        <div class="theme-option ${current === 'light' ? 'active' : ''}" data-theme="light">☀️ ${I18N.t('theme_light')}</div>
      </div>
    </div>
  `;
  pane.querySelectorAll('.theme-option').forEach(opt => {
    opt.addEventListener('click', async () => {
      const theme = opt.dataset.theme;
      applyTheme(theme);
      myProfile.theme = theme;
      pane.querySelectorAll('.theme-option').forEach(o => o.classList.remove('active'));
      opt.classList.add('active');
      try { await Api.put('/api/account/theme', { theme }); } catch (e) { /* не критично */ }
    });
  });
}

function renderLanguagePane() {
  const pane = $('settingsPaneLanguage');
  pane.innerHTML = `
    <div class="settings-field">
      <label>${I18N.t('settings_language')}</label>
      <select id="setLanguage">
        <option value="en">English</option>
        <option value="ru">Русский</option>
        <option value="be">Беларуская</option>
        <option value="pl">Polski</option>
      </select>
    </div>
  `;
  $('setLanguage').value = myProfile.language || 'en';
  $('setLanguage').addEventListener('change', async (e) => {
    const lang = e.target.value;
    try {
      await Api.put('/api/profile/language', { language: lang });
      myProfile.language = lang;
      await I18N.load(lang);
      renderRail();
      renderMainContent();
      openSettingsModal();
    } catch (err) { alert(err.message); }
  });
}

// ============================================================================
// АДМИН / МОДЕРАТОР ПАНЕЛЬ
// ============================================================================

function setupAdminTabVisibility() {
  const isStaff = myProfile.siteRole === 'ADMIN' || myProfile.siteRole === 'MODERATOR';
  $('adminTabBtn').classList.toggle('hidden', !isStaff);
}

$('adminTabBtn').addEventListener('click', async () => {
  try {
    $('adminModal').classList.remove('hidden');
    $('adminSelectedUser').innerHTML = '';
    $('adminSearchResults').innerHTML = '';
    $('adminSearchInput').value = '';
  } catch (e) { toast(e.message); }
});
$('adminCloseBtn').addEventListener('click', () => $('adminModal').classList.add('hidden'));

document.querySelectorAll('#adminModal .settings-tab').forEach(tab => {
  tab.addEventListener('click', () => {
    document.querySelectorAll('#adminModal .settings-tab').forEach(t => t.classList.remove('active'));
    tab.classList.add('active');
    const pane = tab.dataset.adminPane;
    $('adminPaneModerate').classList.toggle('hidden', pane !== 'moderate');
    $('adminPaneLog').classList.toggle('hidden', pane !== 'log');
    if (pane === 'log') loadAdminLog();
  });
});

$('adminSearchBtn').addEventListener('click', async () => {
  const q = $('adminSearchInput').value.trim();
  if (!q) return;
  try {
    const results = await Api.get(`/api/admin/users/search?q=${encodeURIComponent(q)}`);
    const container = $('adminSearchResults');
    container.innerHTML = '';
    results.forEach(u => {
      const row = document.createElement('div');
      row.className = 'list-card';
      row.style.cursor = 'pointer';
      row.innerHTML = `
        <img class="avatar-small" src="${u.avatarUrl || defaultAvatar(u.nickname)}">
        <div class="name">${styledNameHtml(u.nickname, u.siteRole)} <span style="color:var(--text-muted);font-weight:400;">@${escapeHtml(u.username)}</span></div>
      `;
      row.addEventListener('click', () => renderAdminSelectedUser(u));
      container.appendChild(row);
    });
    if (results.length === 0) container.innerHTML = `<div style="color:var(--text-muted)">∅</div>`;
  } catch (e) { toast(e.message); }
});
$('adminSearchInput').addEventListener('keydown', (e) => { if (e.key === 'Enter') $('adminSearchBtn').click(); });

function renderAdminSelectedUser(u) {
  const isAdmin = myProfile.siteRole === 'ADMIN';
  const isMuted = u.mutedUntil && u.mutedUntil > Date.now();
  const container = $('adminSelectedUser');

  container.innerHTML = `
    <div class="list-card" style="margin-top:16px;">
      <img class="avatar-small" src="${u.avatarUrl || defaultAvatar(u.nickname)}">
      <div style="flex:1">
        <div class="name">${styledNameHtml(u.nickname, u.siteRole)} <span style="color:var(--text-muted);font-weight:400;">@${escapeHtml(u.username)}</span></div>
        ${isAdmin ? `<div style="font-size:12px;color:var(--text-muted);margin-top:4px;">
          ${u.email ? escapeHtml(u.email) + ' · ' : ''}IP: ${escapeHtml(u.lastKnownIp || '—')} ·
          ${I18N.t('admin_registered')}: ${u.createdAt ? new Date(u.createdAt).toLocaleDateString() : '—'}
        </div>` : ''}
        ${isMuted ? `<div style="font-size:12px;color:var(--danger);margin-top:4px;">${I18N.t('admin_muted_until')} ${new Date(u.mutedUntil).toLocaleString()}${u.muteReason ? ' — ' + escapeHtml(u.muteReason) : ''}</div>` : ''}
      </div>
    </div>

    ${u.siteRole !== 'USER' ? `<div class="hint-text">${I18N.t('admin_cannot_act_on_staff')}</div>` : `
    <div class="role-card">
      <div class="role-card-header"><b>${I18N.t('admin_ban_title')}</b></div>
      <div class="settings-field">
        <label>${I18N.t('admin_hours_label')}</label>
        <input type="number" min="1" max="9999" value="24" id="adminBanHours">
      </div>
      <div class="settings-field">
        <label>${I18N.t('admin_reason_label')}</label>
        <input type="text" id="adminBanReason">
      </div>
      <button class="danger-btn" id="adminBanBtn">${I18N.t('admin_ban_action')}</button>
    </div>

    <div class="role-card">
      <div class="role-card-header"><b>${I18N.t('admin_mute_title')}</b></div>
      <div class="settings-field">
        <label>${I18N.t('admin_hours_label')}</label>
        <input type="number" min="1" max="9999" value="24" id="adminMuteHours">
      </div>
      <div class="settings-field">
        <label>${I18N.t('admin_reason_label')}</label>
        <input type="text" id="adminMuteReason">
      </div>
      <button class="danger-btn" id="adminMuteBtn">${I18N.t('admin_mute_action')}</button>
      ${isMuted ? `<button class="primary-btn" id="adminUnmuteBtn" style="margin-left:6px;">${I18N.t('admin_unmute_action')}</button>` : ''}
    </div>

    ${isAdmin ? `
    <div class="role-card">
      <div class="role-card-header"><b>${I18N.t('admin_moderator_title')}</b></div>
      <button class="primary-btn" id="adminGrantModBtn">${I18N.t('admin_grant_moderator')}</button>
    </div>` : ''}
    `}

    ${isAdmin && u.siteRole === 'MODERATOR' ? `
    <div class="role-card">
      <button class="danger-btn" id="adminRevokeModBtn">${I18N.t('admin_revoke_moderator')}</button>
    </div>` : ''}
  `;

  const banBtn = $('adminBanBtn');
  if (banBtn) banBtn.addEventListener('click', async () => {
    try {
      await Api.post('/api/admin/ban', {
        targetUserId: u.id,
        hours: parseInt($('adminBanHours').value || '0', 10),
        reason: $('adminBanReason').value.trim()
      });
      toast('✓ ' + I18N.t('admin_ban_action'));
    } catch (e) { toast(e.message); }
  });

  const muteBtn = $('adminMuteBtn');
  if (muteBtn) muteBtn.addEventListener('click', async () => {
    try {
      const res = await Api.post('/api/admin/mute', {
        targetUserId: u.id,
        hours: parseInt($('adminMuteHours').value || '0', 10),
        reason: $('adminMuteReason').value.trim()
      });
      u.mutedUntil = res.expiresAt;
      u.muteReason = $('adminMuteReason').value.trim();
      renderAdminSelectedUser(u);
      toast('✓ ' + I18N.t('admin_mute_action'));
    } catch (e) { toast(e.message); }
  });

  const unmuteBtn = $('adminUnmuteBtn');
  if (unmuteBtn) unmuteBtn.addEventListener('click', async () => {
    try {
      await Api.post(`/api/admin/unmute/${u.id}`);
      u.mutedUntil = 0;
      renderAdminSelectedUser(u);
      toast('✓');
    } catch (e) { toast(e.message); }
  });

  const grantBtn = $('adminGrantModBtn');
  if (grantBtn) grantBtn.addEventListener('click', async () => {
    try {
      await Api.post(`/api/admin/grant-moderator/${u.id}`);
      u.siteRole = 'MODERATOR';
      renderAdminSelectedUser(u);
      toast('✓ ' + I18N.t('admin_grant_moderator'));
    } catch (e) { toast(e.message); }
  });

  const revokeBtn = $('adminRevokeModBtn');
  if (revokeBtn) revokeBtn.addEventListener('click', async () => {
    try {
      await Api.post(`/api/admin/revoke-moderator/${u.id}`);
      u.siteRole = 'USER';
      renderAdminSelectedUser(u);
      toast('✓ ' + I18N.t('admin_revoke_moderator'));
    } catch (e) { toast(e.message); }
  });
}

async function loadAdminLog() {
  try {
    const entries = await Api.get('/api/admin/log');
    const container = $('adminLogList');
    container.innerHTML = '';
    if (entries.length === 0) {
      container.innerHTML = `<div style="color:var(--text-muted)">∅</div>`;
      return;
    }
    const actionLabels = {
      BAN: '🚫 ' + I18N.t('admin_ban_action'),
      UNBAN: '✅ ' + I18N.t('admin_unban_action'),
      MUTE: '🔇 ' + I18N.t('admin_mute_action'),
      UNMUTE: '🔊 ' + I18N.t('admin_unmute_action'),
      GRANT_MODERATOR: '🛡️ ' + I18N.t('admin_grant_moderator'),
      REVOKE_MODERATOR: '➖ ' + I18N.t('admin_revoke_moderator')
    };
    entries.forEach(e => {
      const row = document.createElement('div');
      row.className = 'list-card';
      row.style.flexDirection = 'column';
      row.style.alignItems = 'flex-start';
      const time = new Date(e.createdAt).toLocaleString();
      row.innerHTML = `
        <div><b>${actionLabels[e.actionType] || e.actionType}</b> — ${escapeHtml(e.actorNickname)} → ${escapeHtml(e.targetNickname)}</div>
        <div style="font-size:12px;color:var(--text-muted);">
          ${e.reason ? escapeHtml(e.reason) + ' · ' : ''}${e.durationHours ? e.durationHours + 'ч · ' : ''}${time}
        </div>
      `;
      container.appendChild(row);
    });
  } catch (e) { toast(e.message); }
}

// ============================================================================
// ПРАВЫЙ ПАНЕЛЬ ЗВОНКА (никогда fullscreen, resizable)
// ============================================================================

function showCallSidePanel() {
  const panel = $('callSidePanel');
  panel.classList.remove('hidden');
  panel.style.width = callSideWidth + 'px';
  panel.classList.toggle('wide', callSideWidth > 160);
}
function hideCallSidePanel() {
  $('callSidePanel').classList.add('hidden');
  $('callSideIncoming').classList.add('hidden');
  $('callSideControls').classList.add('hidden');
}

function onCallStateChange(state) {
  if (state === 'connecting' || state === 'connecting-group') {
    showCallSidePanel();
    $('callSideTitle').textContent = Voice.callName || '';
    $('callSideStatus').textContent = I18N.t('connecting');
    $('callSideIncoming').classList.add('hidden');
    $('callSideControls').classList.add('hidden');
    renderCallParticipants();
  } else if (state === 'connected') {
    showCallSidePanel();
    $('callSideTitle').textContent = Voice.callName || '';
    $('callSideStatus').textContent = I18N.t('in_call');
    $('callSideIncoming').classList.add('hidden');
    $('callSideControls').classList.remove('hidden');
    renderCallParticipants();
  } else if (state === 'ended') {
    hideCallSidePanel();
  }
}

function onIncomingCall(fromId, fromName) {
  showCallSidePanel();
  $('callSideTitle').textContent = fromName;
  $('callSideStatus').textContent = I18N.t('incoming_call');
  $('callSideIncoming').classList.remove('hidden');
  $('callSideControls').classList.add('hidden');
  $('callSideParticipants').innerHTML = '';
  const info = peopleCache[fromId] || { nickname: fromName, avatarUrl: '' };
  $('callSideParticipants').appendChild(buildParticipantEl(fromId, info));
}

function onIncomingCallCancelled() {
  if (!$('callSideIncoming').classList.contains('hidden')) hideCallSidePanel();
}

function buildParticipantEl(id, info) {
  const div = document.createElement('div');
  div.className = 'call-participant';
  div.dataset.peerId = id;
  div.innerHTML = `<img src="${info.avatarUrl || defaultAvatar(info.nickname)}"><div class="cp-name">${styledNameHtml(info.nickname, info.siteRole)}</div>`;
  if (id !== 'self' && id !== myProfile.id) {
    div.addEventListener('contextmenu', (e) => {
      e.preventDefault();
      openVolumeMenu(e.pageX, e.pageY, id, info.nickname);
    });
  }
  return div;
}

function renderCallParticipants() {
  const container = $('callSideParticipants');
  if (!container) return;
  container.innerHTML = '';

  const selfInfo = peopleCache[myProfile.id] || { nickname: myProfile.nickname, avatarUrl: myProfile.avatarUrl };
  container.appendChild(buildParticipantEl('self', selfInfo));

  for (const [peerId] of Voice.peers) {
    const info = peopleCache[peerId] || { nickname: '#' + peerId, avatarUrl: '' };
    container.appendChild(buildParticipantEl(peerId, info));
  }
}

function updateSpeakingIndicators(speakingSet) {
  document.querySelectorAll('.call-participant').forEach(el => {
    const id = el.dataset.peerId;
    const key = id === 'self' ? 'self' : parseInt(id, 10);
    el.classList.toggle('speaking', speakingSet.has(key) || speakingSet.has(id));
  });
}

$('callAcceptBtn').addEventListener('click', async () => {
  try {
    await Voice.acceptIncomingCall();
  } catch (e) {
    console.error(e);
    toast('Не удалось ответить на звонок (проверьте доступ к микрофону): ' + e.message);
    Voice.declineIncomingCall();
    hideCallSidePanel();
  }
});
$('callDeclineBtn').addEventListener('click', () => { Voice.declineIncomingCall(); hideCallSidePanel(); });

$('callMuteBtn').addEventListener('click', () => {
  const muted = Voice.toggleMute();
  $('callMuteBtn').classList.toggle('active', muted);
  $('callMuteBtn').textContent = muted ? '🔇' : '🎤';
  updateQuickButtons();
});
$('callDeafenBtn').addEventListener('click', () => {
  const deafened = Voice.toggleDeafen();
  $('callDeafenBtn').classList.toggle('active', deafened);
  $('callDeafenBtn').textContent = deafened ? '🔇' : '🔊';
  $('callMuteBtn').classList.toggle('active', deafened || Voice.isMuted);
  updateQuickButtons();
});
$('callEndBtn').addEventListener('click', () => Voice.endCall(true));

$('quickMuteBtn').addEventListener('click', () => {
  const muted = Voice.toggleMute();
  updateQuickButtons();
  $('callMuteBtn').textContent = muted ? '🔇' : '🎤';
  $('callMuteBtn').classList.toggle('active', muted);
});
$('quickDeafenBtn').addEventListener('click', () => {
  const deafened = Voice.toggleDeafen();
  updateQuickButtons();
  $('callDeafenBtn').textContent = deafened ? '🔇' : '🔊';
  $('callDeafenBtn').classList.toggle('active', deafened);
});
function updateQuickButtons() {
  $('quickMuteBtn').textContent = Voice.isMuted ? '🔇' : '🎤';
  $('quickDeafenBtn').textContent = Voice.isDeafened ? '🔇' : '🔊';
}

// resizing the right call panel
let resizing = false;
$('callSideResizer').addEventListener('mousedown', (e) => { resizing = true; e.preventDefault(); });
document.addEventListener('mousemove', (e) => {
  if (!resizing) return;
  const newWidth = Math.min(320, Math.max(72, window.innerWidth - e.clientX));
  callSideWidth = newWidth;
  const panel = $('callSidePanel');
  panel.style.width = newWidth + 'px';
  panel.classList.toggle('wide', newWidth > 160);
});
document.addEventListener('mouseup', () => {
  if (resizing) { resizing = false; localStorage.setItem('callSideWidth', String(callSideWidth)); }
});

// ---------- Volume context menu ----------

function getCallGroupPermissionContext() {
  if (Voice.callType !== 'group' || !currentChat || currentChat.type !== 'group') return null;
  const channel = currentChat.channels.find(c => c.id === Voice.callId);
  if (!channel) return null;
  return currentChat;
}

function openVolumeMenu(x, y, peerId, name) {
  const menu = $('volumeContextMenu');
  $('volumeMenuName').textContent = name;
  const current = Voice.getVolumeForPeer(peerId);
  $('volumeSlider').value = Math.round(current * 100);
  $('volumeValueLabel').textContent = Math.round(current * 100);
  menu.style.left = Math.min(x, window.innerWidth - 220) + 'px';
  menu.style.top = Math.min(y, window.innerHeight - 160) + 'px';
  menu.classList.remove('hidden');

  const slider = $('volumeSlider');
  slider.oninput = () => {
    const value = slider.value / 100;
    $('volumeValueLabel').textContent = slider.value;
    Voice.setVolumeForPeer(peerId, value);
  };

  const oldMod = menu.querySelector('.vcm-moderation');
  if (oldMod) oldMod.remove();

  const ctx = getCallGroupPermissionContext();
  if (ctx && peerId !== 'self') {
    const modContainer = document.createElement('div');
    modContainer.className = 'vcm-moderation';
    modContainer.style.cssText = 'display:flex;gap:6px;margin-top:10px;';
    if (hasGroupPermission('canMuteMembers')) {
      const btn = document.createElement('button');
      btn.textContent = '🔇 ' + I18N.t('mute');
      btn.className = 'danger-btn';
      btn.style.flex = '1'; btn.style.fontSize = '11px';
      btn.addEventListener('click', () => { Voice.sendForceMute(Voice.callId, peerId); menu.classList.add('hidden'); });
      modContainer.appendChild(btn);
    }
    if (hasGroupPermission('canDeafenMembers')) {
      const btn = document.createElement('button');
      btn.textContent = '🔈 ' + I18N.t('deafen');
      btn.className = 'danger-btn';
      btn.style.flex = '1'; btn.style.fontSize = '11px';
      btn.addEventListener('click', () => { Voice.sendForceDeafen(Voice.callId, peerId); menu.classList.add('hidden'); });
      modContainer.appendChild(btn);
    }
    if (modContainer.children.length > 0) menu.appendChild(modContainer);
  }
}
document.addEventListener('click', (e) => {
  const menu = $('volumeContextMenu');
  if (menu && !menu.contains(e.target)) menu.classList.add('hidden');
});

// ============================================================================
// INIT
// ============================================================================

(async function init() {
  await I18N.load(localStorage.getItem('uiLanguageBeforeLogin') || 'en');
  if (Api.token) {
    try { await onLoggedIn(); } catch (e) { Api.setToken(null); }
  }
})();
