import { initAdmin, loadAdminDashboard, refreshAdminBadge } from './admin.js';
import { getCurrentUser, initAuth, isAdmin, restoreSession } from './auth.js';
import { loadMyClaims } from './claims.js';
import { initItems, loadMyReports, loadPublicItems, openReportModal } from './items.js';

let currentView = 'browse';

async function switchView(viewName) {
  if ((viewName === 'my-reports' || viewName === 'my-claims') && !getCurrentUser()) {
    viewName = 'browse';
  }
  if (viewName === 'admin' && !isAdmin()) {
    viewName = 'browse';
  }

  currentView = viewName;
  document.querySelectorAll('.app-view').forEach((sec) => {
    sec.classList.toggle('d-none', sec.id !== `view-${viewName}`);
  });
  document.querySelectorAll('#navTabs [data-view]').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.view === viewName);
  });

  if (viewName === 'browse') {
    await loadPublicItems();
  } else if (viewName === 'my-reports') {
    await loadMyReports();
  } else if (viewName === 'my-claims') {
    await loadMyClaims();
  } else if (viewName === 'admin') {
    await loadAdminDashboard();
  }
}

function wireNavigation() {
  document.querySelectorAll('[data-view]').forEach((btn) => {
    btn.addEventListener('click', () => switchView(btn.dataset.view));
  });
  document.querySelectorAll('[data-goto]').forEach((btn) => {
    btn.addEventListener('click', () => switchView(btn.dataset.goto));
  });
  document.getElementById('brandHomeLink')?.addEventListener('click', (e) => {
    e.preventDefault();
    switchView('browse');
  });

  document.getElementById('navReportBtn')?.addEventListener('click', () => openReportModal('Lost'));
  document.getElementById('heroReportLostBtn')?.addEventListener('click', () => openReportModal('Lost'));
  document.getElementById('heroReportFoundBtn')?.addEventListener('click', () => openReportModal('Found'));
  document.getElementById('myReportsNewBtn')?.addEventListener('click', () => openReportModal('Lost'));
  document.getElementById('myReportsEmptyBtn')?.addEventListener('click', () => openReportModal('Lost'));

  // Mobile navbar toggle fallback
  const toggler = document.getElementById('navTogglerBtn');
  const collapse = document.getElementById('mainNavbar');
  toggler?.addEventListener('click', () => {
    collapse?.classList.toggle('show');
  });
}

async function bootstrapApp() {
  wireNavigation();

  initAuth(async () => {
    await refreshAdminBadge();
    await switchView(currentView);
  });

  initItems(async () => {
    if (currentView === 'my-reports') await loadMyReports();
    if (currentView === 'my-claims') await loadMyClaims();
    await refreshAdminBadge();
  });

  initAdmin(async () => {
    await loadPublicItems();
  });

  await restoreSession();
  await refreshAdminBadge();
  await switchView('browse');
}

document.addEventListener('DOMContentLoaded', bootstrapApp);
