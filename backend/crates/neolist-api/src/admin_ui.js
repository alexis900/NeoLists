'use strict';

const API_BASE = new URL('./api', window.location.href).pathname;
const state = { users: [], workspaces: [], stats: null, toastTimer: null };

const $ = (id) => document.getElementById(id);

function h(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attrs)) {
    if (value === null || value === undefined) continue;
    if (key === 'class') node.className = value;
    else if (key === 'text') node.textContent = value;
    else if (key.startsWith('on')) node.addEventListener(key.slice(2), value);
    else node.setAttribute(key, value);
  }
  for (const child of [].concat(children)) {
    if (child === null || child === undefined) continue;
    node.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return node;
}

function toast(message, isError = false) {
  const node = $('toast');
  node.textContent = message;
  node.className = isError ? 'toast error' : 'toast';
  node.hidden = false;
  clearTimeout(state.toastTimer);
  state.toastTimer = setTimeout(() => { node.hidden = true; }, 4200);
}

function fmtDate(value) {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? '—' : date.toLocaleString('es-ES');
}

function fmtBytes(bytes) {
  if (!bytes && bytes !== 0) return '—';
  const units = ['B', 'KB', 'MB', 'GB', 'TB'];
  let value = bytes;
  let index = 0;
  while (value >= 1024 && index < units.length - 1) {
    value /= 1024;
    index++;
  }
  return `${value.toFixed(index === 0 ? 0 : 1)} ${units[index]}`;
}

function showLogin(message = '') {
  $('app-view').hidden = true;
  $('login-view').hidden = false;
  const error = $('login-error');
  error.hidden = !message;
  error.textContent = message;
  $('admin-token').focus();
}

function showApp() {
  $('login-view').hidden = true;
  $('app-view').hidden = false;
}

async function api(path, options = {}) {
  const request = { credentials: 'same-origin', ...options };
  if (request.body && typeof request.body !== 'string') {
    request.body = JSON.stringify(request.body);
    request.headers = { 'Content-Type': 'application/json', ...(request.headers || {}) };
  }
  const response = await fetch(`${API_BASE}${path}`, request);
  let payload = null;
  try { payload = await response.json(); } catch (_) { /* empty body */ }
  if (response.status === 401) {
    showLogin('La sesión ha caducado. Vuelve a introducir el token.');
    throw new Error('unauthorized');
  }
  if (!response.ok) {
    const message = payload?.error?.message || `Error ${response.status}`;
    throw new Error(message);
  }
  return payload;
}

function renderStats(stats) {
  state.stats = stats;
  $('version').textContent = `Servidor ${stats.version} · ${fmtBytes(stats.database_bytes)} de base de datos`;
  const cards = [
    ['Usuarios', stats.users],
    ['Activos', stats.active_users],
    ['Desactivados', stats.disabled_users],
    ['Espacios', stats.workspaces],
    ['Personales', stats.personal_workspaces],
    ['Compartidos', stats.shared_workspaces],
    ['Membresías activas', stats.memberships],
    ['Invitaciones pendientes', stats.pending_invitations],
    ['Tareas activas', stats.tasks],
    ['Listas activas', stats.lists],
    ['Hábitos activos', stats.habits],
    ['Registros de hábitos', stats.habit_completions],
    ['Dispositivos', stats.devices],
    ['Sesiones activas', stats.active_sessions],
    ['Eventos de auditoría', stats.audit_events],
    ['Tamaño de la BD', fmtBytes(stats.database_bytes)],
  ];
  const container = $('stats');
  container.replaceChildren(...cards.map(([label, value]) =>
    h('div', { class: 'stat' }, [
      h('div', { class: 'value', text: value }),
      h('div', { class: 'label', text: label }),
    ])
  ));
}

function renderUsers() {
  const term = $('user-search').value.trim().toLowerCase();
  const filtered = state.users.filter((user) => {
    if (!term) return true;
    return [user.display_name, user.email || '', user.id]
      .some((field) => field.toLowerCase().includes(term));
  });
  const tbody = $('users-table').querySelector('tbody');
  if (!filtered.length) {
    tbody.replaceChildren(h('tr', {}, [h('td', { colspan: 8, class: 'empty', text: 'Sin usuarios' })]));
    return;
  }
  tbody.replaceChildren(...filtered.map((user) => {
    const active = user.status === 'active';
    const toggle = h('button', {
      class: active ? 'small' : 'small primary',
      text: active ? 'Desactivar' : 'Activar',
      onclick: () => setUserStatus(user, active ? 'disabled' : 'active'),
    });
    return h('tr', {}, [
      h('td', {}, [
        h('div', { class: 'cell-main', text: user.display_name }),
        h('div', { class: 'cell-sub', text: user.email || 'sin email' }),
        h('div', { class: 'mono', text: user.id }),
      ]),
      h('td', {}, [h('span', { class: `badge ${active ? 'active' : 'disabled'}`, text: active ? 'activo' : 'desactivado' })]),
      h('td', { text: user.workspaces }),
      h('td', { text: user.devices }),
      h('td', { text: fmtDate(user.last_seen_at) }),
      h('td', { text: fmtDate(user.created_at) }),
      h('td', { text: user.providers || '—' }),
      h('td', {}, [toggle]),
    ]);
  }));
}

async function setUserStatus(user, status) {
  if (status === 'disabled' && !confirm(`¿Desactivar a ${user.display_name}? Se revocarán sus dispositivos y sesiones.`)) {
    return;
  }
  try {
    await api(`/users/${user.id}/status`, { method: 'POST', body: { status } });
    toast(`Usuario ${status === 'active' ? 'activado' : 'desactivado'}.`);
    await loadAll();
  } catch (error) {
    if (error.message !== 'unauthorized') toast(error.message, true);
  }
}

function renderWorkspaces() {
  const tbody = $('workspaces-table').querySelector('tbody');
  if (!state.workspaces.length) {
    tbody.replaceChildren(h('tr', {}, [h('td', { colspan: 8, class: 'empty', text: 'Sin espacios' })]));
    return;
  }
  tbody.replaceChildren(...state.workspaces.map((ws) => h('tr', {}, [
    h('td', {}, [
      h('div', { class: 'cell-main', text: ws.name }),
      h('div', { class: 'mono', text: ws.id }),
    ]),
    h('td', {}, [h('span', { class: 'badge kind', text: ws.kind === 'personal' ? 'personal' : 'compartido' })]),
    h('td', {}, [
      h('div', { text: ws.owner_name || '—' }),
      h('div', { class: 'cell-sub', text: ws.owner_email || '' }),
    ]),
    h('td', { text: ws.members }),
    h('td', { text: ws.tasks }),
    h('td', { text: ws.lists }),
    h('td', { text: ws.habits }),
    h('td', { text: fmtDate(ws.created_at) }),
  ])));
}

async function loadInvitations() {
  const { invitations } = await api('/invitations');
  const tbody = $('invitations-table').querySelector('tbody');
  if (!invitations.length) {
    tbody.replaceChildren(h('tr', {}, [h('td', { colspan: 6, class: 'empty', text: 'No hay invitaciones pendientes' })]));
    return;
  }
  tbody.replaceChildren(...invitations.map((inv) => h('tr', {}, [
    h('td', { text: inv.workspace_name }),
    h('td', { text: inv.invited_email || 'código abierto' }),
    h('td', { text: inv.role }),
    h('td', { text: inv.invited_by_name || '—' }),
    h('td', { text: fmtDate(inv.expires_at) }),
    h('td', {}, [h('button', {
      class: 'small danger',
      text: 'Revocar',
      onclick: () => revokeInvitation(inv),
    })]),
  ])));
}

async function revokeInvitation(inv) {
  if (!confirm(`¿Revocar la invitación de ${inv.workspace_name}?`)) return;
  try {
    await api(`/invitations/${inv.id}/revoke`, { method: 'POST', body: {} });
    toast('Invitación revocada.');
    await loadAll();
  } catch (error) {
    if (error.message !== 'unauthorized') toast(error.message, true);
  }
}

async function loadAudit() {
  const { events } = await api('/audit');
  const tbody = $('audit-table').querySelector('tbody');
  if (!events.length) {
    tbody.replaceChildren(h('tr', {}, [h('td', { colspan: 6, class: 'empty', text: 'Sin eventos' })]));
    return;
  }
  tbody.replaceChildren(...events.map((ev) => h('tr', {}, [
    h('td', { text: fmtDate(ev.created_at) }),
    h('td', {}, [
      h('div', { text: ev.actor_name || 'sistema/admin' }),
      h('div', { class: 'cell-sub', text: ev.actor_email || '' }),
    ]),
    h('td', { class: 'mono', text: ev.action }),
    h('td', { class: 'mono', text: ev.target_id || ev.target_type || '—' }),
    h('td', { class: 'detail', text: JSON.stringify(ev.detail) }),
    h('td', { class: 'mono', text: ev.ip || '—' }),
  ])));
}

function renderPurgeSelects() {
  const userSelect = $('purge-user');
  const currentUser = userSelect.value;
  userSelect.replaceChildren(...state.users.map((user) => h('option', {
    value: user.id,
    text: `${user.display_name}${user.email ? ` · ${user.email}` : ''}${user.status === 'active' ? '' : ' (desactivado)'}`,
  })));
  if (currentUser && state.users.some((u) => u.id === currentUser)) userSelect.value = currentUser;

  const workspaceSelect = $('purge-workspace');
  const currentWorkspace = workspaceSelect.value;
  workspaceSelect.replaceChildren(...state.workspaces.map((ws) => h('option', {
    value: ws.id,
    text: `${ws.name} (${ws.kind === 'personal' ? 'personal' : 'compartido'})`,
  })));
  if (currentWorkspace && state.workspaces.some((w) => w.id === currentWorkspace)) {
    workspaceSelect.value = currentWorkspace;
  }
}

async function loadAll() {
  const [stats, usersPayload, workspacesPayload] = await Promise.all([
    api('/stats'),
    api('/users'),
    api('/workspaces'),
  ]);
  renderStats(stats);
  state.users = usersPayload.users;
  state.workspaces = workspacesPayload.workspaces;
  renderUsers();
  renderWorkspaces();
  renderPurgeSelects();
  await Promise.all([loadInvitations(), loadAudit()]);
}

async function login(event) {
  event.preventDefault();
  const error = $('login-error');
  error.hidden = true;
  try {
    await api('/login', { method: 'POST', body: { token: $('admin-token').value } });
    $('admin-token').value = '';
    showApp();
    await loadAll();
  } catch (err) {
    if (err.message === 'unauthorized') {
      error.textContent = 'Token incorrecto.';
      error.hidden = false;
    } else {
      error.textContent = err.message;
      error.hidden = false;
    }
  }
}

async function logout() {
  await api('/logout', { method: 'POST', body: {} }).catch(() => {});
  showLogin();
}

async function purge(event) {
  event.preventDefault();
  const userId = $('purge-user').value;
  const workspaceId = $('purge-workspace').value;
  const entity = $('purge-entity').value;
  const user = state.users.find((u) => u.id === userId);
  const workspace = state.workspaces.find((w) => w.id === workspaceId);
  if (!user || !workspace) return;
  const label = { tasks: 'tareas', habits: 'hábitos', lists: 'listas' }[entity];
  if (!confirm(`¿Borrar las ${label} de ${user.display_name} en «${workspace.name}»? Los datos de otros miembros no se tocan.`)) {
    return;
  }
  try {
    const result = await api('/purge', {
      method: 'POST',
      body: { user_id: userId, workspace_id: workspaceId, entity },
    });
    toast(`Borrados ${result.deleted} elementos.`);
    await loadAll();
  } catch (error) {
    if (error.message !== 'unauthorized') toast(error.message, true);
  }
}

function setupTabs() {
  const buttons = Array.from(document.querySelectorAll('#tabs button'));
  buttons.forEach((button) => button.addEventListener('click', () => {
    buttons.forEach((other) => other.classList.toggle('active', other === button));
    document.querySelectorAll('.tab').forEach((tab) => {
      tab.classList.toggle('active', tab.id === `tab-${button.dataset.tab}`);
    });
  }));
}

document.addEventListener('DOMContentLoaded', () => {
  setupTabs();
  $('login-form').addEventListener('submit', login);
  $('logout').addEventListener('click', logout);
  $('refresh').addEventListener('click', () => loadAll().then(() => toast('Datos actualizados.')).catch((e) => {
    if (e.message !== 'unauthorized') toast(e.message, true);
  }));
  $('user-search').addEventListener('input', renderUsers);
  $('purge-form').addEventListener('submit', purge);
  api('/stats')
    .then((stats) => { renderStats(stats); showApp(); return loadAll(); })
    .catch(() => showLogin());
});
