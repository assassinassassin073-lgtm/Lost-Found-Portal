import { api, closeModal, esc, openModal, showToast } from './api.js';

let currentUser = null;
let onAuthChangeCb = () => {};

export function getCurrentUser() {
  return currentUser;
}

export function isAdmin() {
  return currentUser?.role?.toLowerCase() === 'admin';
}

export function initAuth(onAuthChange) {
  onAuthChangeCb = onAuthChange || (() => {});

  document.getElementById('openLoginBtn')?.addEventListener('click', () => showAuthModal('login'));
  document.getElementById('openRegisterBtn')?.addEventListener('click', () => showAuthModal('register'));
  document.getElementById('tabLoginBtn')?.addEventListener('click', () => switchAuthTab('login'));
  document.getElementById('tabRegisterBtn')?.addEventListener('click', () => switchAuthTab('register'));

  document.querySelectorAll('.demo-fill-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      document.getElementById('loginEmail').value = btn.dataset.email;
      document.getElementById('loginPassword').value = btn.dataset.pass;
    });
  });

  document.getElementById('loginForm')?.addEventListener('submit', async (e) => {
    e.preventDefault();
    const errBox = document.getElementById('authErrorAlert');
    errBox.classList.add('d-none');
    try {
      const email = document.getElementById('loginEmail').value.trim();
      const password = document.getElementById('loginPassword').value;
      const data = await api.post('/api/auth/login', { email, password });
      currentUser = data.user;
      closeModal('authModal');
      renderAuthHeader();
      showToast(`Welcome back, ${currentUser.name}!`, 'success');
      onAuthChangeCb(currentUser);
    } catch (err) {
      errBox.textContent = err.message;
      errBox.classList.remove('d-none');
    }
  });

  document.getElementById('registerForm')?.addEventListener('submit', async (e) => {
    e.preventDefault();
    const errBox = document.getElementById('authErrorAlert');
    errBox.classList.add('d-none');
    try {
      const name = document.getElementById('regName').value.trim();
      const email = document.getElementById('regEmail').value.trim();
      const role = document.getElementById('regRole').value;
      const password = document.getElementById('regPassword').value;
      const data = await api.post('/api/auth/register', { name, email, role, password });
      currentUser = data.user;
      closeModal('authModal');
      renderAuthHeader();
      showToast(`Account created! Signed in as ${currentUser.name}.`, 'success');
      onAuthChangeCb(currentUser);
    } catch (err) {
      errBox.textContent = err.message;
      errBox.classList.remove('d-none');
    }
  });
}

export async function restoreSession() {
  try {
    const data = await api.get('/api/auth/me');
    currentUser = data.user || null;
  } catch {
    currentUser = null;
  }
  renderAuthHeader();
  return currentUser;
}

export function showAuthModal(mode = 'login') {
  document.getElementById('authErrorAlert')?.classList.add('d-none');
  switchAuthTab(mode);
  openModal('authModal');
}

function switchAuthTab(mode) {
  const loginForm = document.getElementById('loginForm');
  const regForm = document.getElementById('registerForm');
  const tabLogin = document.getElementById('tabLoginBtn');
  const tabReg = document.getElementById('tabRegisterBtn');
  const title = document.getElementById('authModalTitle');

  if (mode === 'register') {
    loginForm.classList.add('d-none');
    regForm.classList.remove('d-none');
    tabLogin.className = 'btn btn-outline-primary';
    tabReg.className = 'btn btn-primary';
    title.textContent = 'Create Campus Account';
  } else {
    regForm.classList.add('d-none');
    loginForm.classList.remove('d-none');
    tabReg.className = 'btn btn-outline-primary';
    tabLogin.className = 'btn btn-primary';
    title.textContent = 'Sign In to Campus Portal';
  }
}

export function renderAuthHeader() {
  const headerArea = document.getElementById('authHeaderArea');
  const navMyReports = document.getElementById('navMyReportsItem');
  const navMyClaims = document.getElementById('navMyClaimsItem');
  const navAdmin = document.getElementById('navAdminItem');

  if (!currentUser) {
    navMyReports?.classList.add('d-none');
    navMyClaims?.classList.add('d-none');
    navAdmin?.classList.add('d-none');
    headerArea.innerHTML = `
      <button class="btn btn-outline-light btn-sm" type="button" id="openLoginBtn">Sign In</button>
      <button class="btn btn-light btn-sm fw-semibold text-primary" type="button" id="openRegisterBtn">Register</button>
    `;
    document.getElementById('openLoginBtn')?.addEventListener('click', () => showAuthModal('login'));
    document.getElementById('openRegisterBtn')?.addEventListener('click', () => showAuthModal('register'));
    return;
  }

  navMyReports?.classList.remove('d-none');
  navMyClaims?.classList.remove('d-none');
  if (isAdmin()) {
    navAdmin?.classList.remove('d-none');
  } else {
    navAdmin?.classList.add('d-none');
  }

  const roleLabel = currentUser.role.charAt(0).toUpperCase() + currentUser.role.slice(1);
  headerArea.innerHTML = `
    <span class="user-pill">
      <strong>${esc(currentUser.name)}</strong>
      <span class="badge bg-light text-dark ms-1">${esc(roleLabel)}</span>
    </span>
    <button class="btn btn-outline-light btn-sm" type="button" id="logoutBtn">Sign Out</button>
  `;
  document.getElementById('logoutBtn')?.addEventListener('click', async () => {
    await api.post('/api/auth/logout', {});
    currentUser = null;
    renderAuthHeader();
    showToast('Signed out cleanly.', 'info');
    onAuthChangeCb(null);
  });
}
