import { api, closeModal, esc, openModal, showToast, statusClass } from './api.js';
import { getCurrentUser, showAuthModal } from './auth.js';

let onItemMutated = () => {};

export function initItems(onMutated) {
  onItemMutated = onMutated || (() => {});

  document.getElementById('filterForm')?.addEventListener('submit', (e) => {
    e.preventDefault();
    loadPublicItems();
  });

  const resetFilters = () => {
    document.getElementById('filterKeyword').value = '';
    document.getElementById('filterType').value = '';
    document.getElementById('filterCategory').value = '';
    document.getElementById('filterLocation').value = '';
    document.getElementById('filterStatus').value = '';
    document.getElementById('filterDateFrom').value = '';
    document.getElementById('filterDateTo').value = '';
    loadPublicItems();
  };

  document.getElementById('clearFiltersBtn')?.addEventListener('click', resetFilters);
  document.getElementById('emptyResetBtn')?.addEventListener('click', resetFilters);

  // Instant filter triggers on select change
  ['filterType', 'filterCategory', 'filterLocation', 'filterStatus'].forEach((id) => {
    document.getElementById(id)?.addEventListener('change', () => loadPublicItems());
  });

  // Image preview on report form
  document.getElementById('reportImage')?.addEventListener('change', (e) => {
    const file = e.target.files?.[0];
    const wrap = document.getElementById('reportImagePreviewWrap');
    const img = document.getElementById('reportImagePreview');
    if (!file) {
      wrap.classList.add('d-none');
      img.src = '';
      return;
    }
    const url = URL.createObjectURL(file);
    img.src = url;
    wrap.classList.remove('d-none');
  });

  document.getElementById('reportForm')?.addEventListener('submit', handleReportSubmit);
}

export function openReportModal(defaultType = 'Lost', editItem = null) {
  if (!getCurrentUser()) {
    showToast('Please sign in to submit a Lost or Found report.', 'warning');
    showAuthModal('login');
    return;
  }

  const errBox = document.getElementById('reportErrorAlert');
  errBox.classList.add('d-none');
  document.getElementById('reportForm').reset();
  document.getElementById('reportImagePreviewWrap').classList.add('d-none');

  const idInput = document.getElementById('reportItemId');
  const titleEl = document.getElementById('reportModalTitle');
  const submitBtn = document.getElementById('reportSubmitBtn');
  const imageGroup = document.getElementById('reportImageGroup');

  if (editItem) {
    idInput.value = editItem.item_id;
    titleEl.textContent = `Edit Report #${editItem.item_id}`;
    submitBtn.textContent = 'Save Changes';
    document.getElementById('reportType').value = editItem.type;
    document.getElementById('reportTitle').value = editItem.title;
    document.getElementById('reportCategory').value = editItem.category;
    document.getElementById('reportLocation').value = editItem.location;
    document.getElementById('reportDate').value = editItem.date;
    document.getElementById('reportDescription').value = editItem.description;
    imageGroup.classList.add('d-none');
  } else {
    idInput.value = '';
    titleEl.textContent = `Report ${defaultType} Item`;
    submitBtn.textContent = 'Submit Report';
    document.getElementById('reportType').value = defaultType;
    document.getElementById('reportDate').value = new Date().toISOString().slice(0, 10);
    imageGroup.classList.remove('d-none');
  }

  openModal('reportModal');
}

async function handleReportSubmit(e) {
  e.preventDefault();
  const errBox = document.getElementById('reportErrorAlert');
  errBox.classList.add('d-none');

  const editId = document.getElementById('reportItemId').value;
  const payloadFields = {
    type: document.getElementById('reportType').value,
    title: document.getElementById('reportTitle').value.trim(),
    category: document.getElementById('reportCategory').value,
    location: document.getElementById('reportLocation').value.trim(),
    date: document.getElementById('reportDate').value,
    description: document.getElementById('reportDescription').value.trim(),
  };

  try {
    if (editId) {
      await api.put(`/api/items/${editId}`, payloadFields);
      showToast('Report updated successfully.', 'success');
    } else {
      const formData = new FormData();
      Object.entries(payloadFields).forEach(([k, v]) => formData.append(k, v));
      const file = document.getElementById('reportImage').files?.[0];
      if (file) {
        formData.append('image', file);
      }
      await api.post('/api/items', formData);
      showToast('Item report published!', 'success');
    }
    closeModal('reportModal');
    await loadPublicItems();
    onItemMutated();
  } catch (err) {
    errBox.textContent = err.message;
    errBox.classList.remove('d-none');
  }
}

export async function loadPublicItems() {
  const params = new URLSearchParams();
  const kw = document.getElementById('filterKeyword')?.value.trim();
  const type = document.getElementById('filterType')?.value;
  const cat = document.getElementById('filterCategory')?.value;
  const loc = document.getElementById('filterLocation')?.value;
  const status = document.getElementById('filterStatus')?.value;
  const from = document.getElementById('filterDateFrom')?.value;
  const to = document.getElementById('filterDateTo')?.value;

  if (kw) params.set('q', kw);
  if (type) params.set('type', type);
  if (cat) params.set('category', cat);
  if (loc) params.set('location', loc);
  if (status) params.set('status', status);
  if (from) params.set('dateFrom', from);
  if (to) params.set('dateTo', to);

  const qs = params.toString();
  const data = await api.get(`/api/items${qs ? `?${qs}` : ''}`);

  updateStatsAndFilters(data.stats, data.filters);
  renderItemGrid(data.items || []);
}

function updateStatsAndFilters(stats, filters) {
  if (stats) {
    document.getElementById('statTotal').textContent = stats.total ?? 0;
    document.getElementById('statOpen').textContent = stats.open_count ?? 0;
    document.getElementById('statPending').textContent = stats.claim_pending_count ?? 0;
    document.getElementById('statHandedOver').textContent = stats.handed_over_count ?? 0;
  }

  if (filters) {
    syncSelectOptions('filterCategory', filters.categories || [], 'All Categories');
    syncSelectOptions('filterLocation', filters.locations || [], 'All Locations');
  }
}

function syncSelectOptions(selectId, values, defaultLabel) {
  const sel = document.getElementById(selectId);
  if (!sel) return;
  const current = sel.value;
  sel.innerHTML = `<option value="">${esc(defaultLabel)}</option>` +
    values.map((v) => `<option value="${esc(v)}">${esc(v)}</option>`).join('');
  if (values.includes(current)) {
    sel.value = current;
  }
}

function renderItemGrid(items) {
  const grid = document.getElementById('itemsGrid');
  const empty = document.getElementById('itemsEmptyState');
  const countLabel = document.getElementById('resultsCountLabel');

  countLabel.textContent = `${items.length} ${items.length === 1 ? 'listing' : 'listings'} shown`;

  if (items.length === 0) {
    grid.innerHTML = '';
    empty.classList.remove('d-none');
    return;
  }

  empty.classList.add('d-none');
  grid.innerHTML = items.map((item) => {
    const typeClass = item.type === 'Lost' ? 'type-pill-lost' : 'type-pill-found';
    const imgUrl = item.images?.[0];
    const mediaHtml = imgUrl
      ? `<img src="${esc(imgUrl)}" alt="${esc(item.title)}" loading="lazy" />`
      : `<div class="item-card-placeholder">
           <span class="mb-1">${esc(item.category)}</span>
           <small class="text-muted fw-normal">No photo attached</small>
         </div>`;

    return `
      <div class="col">
        <article class="item-card">
          <div class="item-card-media">
            ${mediaHtml}
            <span class="badge ${typeClass} badge-overlay-left px-2 py-1">${esc(item.type)}</span>
            <span class="status-pill ${statusClass(item.status)} badge-overlay-right">${esc(item.status)}</span>
          </div>
          <div class="p-3 d-flex flex-column flex-grow-1">
            <h3 class="h6 fw-bold text-dark mb-2">${esc(item.title)}</h3>
            <div class="d-flex flex-wrap gap-1 mb-2">
              <span class="meta-chip">${esc(item.category)}</span>
              <span class="meta-chip">📍 ${esc(item.location)}</span>
              <span class="meta-chip">📅 ${esc(item.date)}</span>
            </div>
            <p class="item-desc-clamp mb-3">${esc(item.description)}</p>
            <div class="mt-auto pt-2 border-top d-flex justify-content-between align-items-center">
              <span class="small text-muted">By ${esc(item.posted_by_role)}</span>
              <button class="btn btn-sm btn-outline-primary fw-semibold view-detail-btn" type="button" data-id="${item.item_id}">
                View details
              </button>
            </div>
          </div>
        </article>
      </div>
    `;
  }).join('');

  grid.querySelectorAll('.view-detail-btn').forEach((btn) => {
    btn.addEventListener('click', () => openItemDetail(Number(btn.dataset.id)));
  });
}

export async function openItemDetail(itemId) {
  try {
    const data = await api.get(`/api/items/${itemId}`);
    const item = data.item;
    const user = getCurrentUser();

    document.getElementById('detailModalTitle').textContent = `${item.type} Item #${item.item_id}`;
    const body = document.getElementById('detailModalBody');

    const imgHtml = item.images?.length
      ? `<img src="${esc(item.images[0])}" alt="${esc(item.title)}" class="detail-hero-img mb-3" />`
      : '';

    const typeBadge = item.type === 'Lost' ? 'type-pill-lost' : 'type-pill-found';

    let actionHtml = '';
    const canClaim = item.status === 'Open' || item.status === 'Claim Pending';

    if (!user) {
      actionHtml = `
        <div class="alert alert-light border d-flex justify-content-between align-items-center mb-0">
          <span class="small text-secondary">Sign in with your campus account to claim this item or manage your report.</span>
          <button class="btn btn-primary btn-sm fw-semibold" type="button" id="detailSignInBtn">Sign In</button>
        </div>
      `;
    } else if (item.is_owner) {
      actionHtml = `
        <div class="p-3 bg-light rounded-3 border">
          <div class="small fw-semibold mb-2">Manage Your Report</div>
          <div class="d-flex flex-wrap gap-2">
            <button class="btn btn-outline-primary btn-sm" type="button" id="detailEditBtn">Edit Details</button>
            ${item.status === 'Open' ? '<button class="btn btn-outline-secondary btn-sm" type="button" id="detailCloseBtn">Mark Closed</button>' : ''}
            <button class="btn btn-outline-danger btn-sm" type="button" id="detailDeleteBtn">Delete Report</button>
          </div>
        </div>
      `;
    } else if (item.my_claim) {
      actionHtml = `
        <div class="alert alert-info mb-0 small">
          <strong>Your Claim Status:</strong>
          <span class="status-pill ${statusClass(item.my_claim.claim_status)} ms-1">${esc(item.my_claim.claim_status)}</span>
          <div class="mt-1">Check <em>My Claims</em> for admin verification updates and safe collection instructions.</div>
        </div>
      `;
    } else if (canClaim) {
      actionHtml = `
        <form id="submitClaimForm" class="p-3 bg-light rounded-3 border">
          <h6 class="fw-bold mb-1">Submit Ownership Claim</h6>
          <p class="small text-muted mb-2">
            Provide identifying details (stickers, contents, serial digits, unique marks). Your verification details remain strictly private to Campus Admins.
          </p>
          <div class="alert alert-danger d-none py-2 small" id="claimErrorAlert"></div>
          <textarea class="form-control mb-2" id="claimReasonInput" rows="3" required minlength="10" placeholder="Explain why this item belongs to you..."></textarea>
          <button type="submit" class="btn btn-primary btn-sm fw-semibold">Submit Private Claim</button>
        </form>
      `;
    } else {
      actionHtml = `
        <div class="alert alert-secondary mb-0 small">
          This item is currently <strong>${esc(item.status)}</strong> and is not accepting new claims.
        </div>
      `;
    }

    body.innerHTML = `
      ${imgHtml}
      <div class="d-flex flex-wrap align-items-center gap-2 mb-2">
        <span class="badge ${typeBadge} px-2 py-1">${esc(item.type)}</span>
        <span class="status-pill ${statusClass(item.status)}">${esc(item.status)}</span>
        <span class="meta-chip">${esc(item.category)}</span>
        <span class="meta-chip">📍 ${esc(item.location)}</span>
        <span class="meta-chip">📅 ${esc(item.date)}</span>
      </div>
      <h4 class="fw-bold mb-2">${esc(item.title)}</h4>
      <p class="text-secondary mb-3">${esc(item.description)}</p>
      <div class="d-flex flex-wrap justify-content-between text-muted small mb-3 pb-2 border-bottom">
        <span>Posted by: <strong>${esc(item.posted_by_role)}</strong> (contact details kept private)</span>
        <span>Claims logged: <strong>${item.claim_count ?? 0}</strong></span>
      </div>
      ${actionHtml}
    `;

    document.getElementById('detailSignInBtn')?.addEventListener('click', () => {
      closeModal('itemDetailModal');
      showAuthModal('login');
    });

    document.getElementById('detailEditBtn')?.addEventListener('click', () => {
      closeModal('itemDetailModal');
      openReportModal(item.type, item);
    });

    document.getElementById('detailCloseBtn')?.addEventListener('click', async () => {
      await api.patch(`/api/items/${item.item_id}`, { status: 'Closed' });
      showToast('Report marked as Closed.', 'success');
      closeModal('itemDetailModal');
      await loadPublicItems();
      onItemMutated();
    });

    document.getElementById('detailDeleteBtn')?.addEventListener('click', async () => {
      await api.del(`/api/items/${item.item_id}`);
      showToast('Report deleted.', 'info');
      closeModal('itemDetailModal');
      await loadPublicItems();
      onItemMutated();
    });

    document.getElementById('submitClaimForm')?.addEventListener('submit', async (ev) => {
      ev.preventDefault();
      const errEl = document.getElementById('claimErrorAlert');
      errEl.classList.add('d-none');
      try {
        const reason = document.getElementById('claimReasonInput').value.trim();
        await api.post('/api/claims', { item_id: item.item_id, reason });
        showToast('Ownership claim submitted for private admin verification!', 'success');
        closeModal('itemDetailModal');
        await loadPublicItems();
        onItemMutated();
      } catch (err) {
        errEl.textContent = err.message;
        errEl.classList.remove('d-none');
      }
    });

    openModal('itemDetailModal');
  } catch (err) {
    showToast(err.message, 'danger');
  }
}

export async function loadMyReports() {
  const list = document.getElementById('myReportsList');
  const empty = document.getElementById('myReportsEmpty');
  const data = await api.get('/api/items/mine');
  const items = data.items || [];

  if (items.length === 0) {
    list.innerHTML = '';
    empty.classList.remove('d-none');
    return;
  }
  empty.classList.add('d-none');

  list.innerHTML = items.map((item) => `
    <div class="col">
      <div class="card border-0 shadow-sm h-100 rounded-4">
        <div class="card-body d-flex flex-column">
          <div class="d-flex justify-content-between align-items-start gap-2 mb-2">
            <div>
              <span class="badge ${item.type === 'Lost' ? 'type-pill-lost' : 'type-pill-found'} me-1">${esc(item.type)}</span>
              <span class="status-pill ${statusClass(item.status)}">${esc(item.status)}</span>
            </div>
            <small class="text-muted">#${item.item_id} · ${esc(item.date)}</small>
          </div>
          <h5 class="fw-bold mb-1">${esc(item.title)}</h5>
          <div class="small text-muted mb-2">${esc(item.category)} · ${esc(item.location)}</div>
          <p class="small text-secondary mb-3">${esc(item.description)}</p>
          ${item.approved_handover_note ? `
            <div class="handover-box small mb-3">
              <strong>Safe Handover Coordination:</strong><br/>
              ${esc(item.approved_handover_note)}
            </div>
          ` : ''}
          <div class="mt-auto d-flex justify-content-between align-items-center pt-2 border-top">
            <span class="small text-muted">Claims: <strong>${item.claim_count ?? 0}</strong> (${item.pending_claim_count ?? 0} pending)</span>
            <div class="d-flex gap-2">
              <button class="btn btn-sm btn-outline-primary my-report-edit" type="button" data-id="${item.item_id}">Edit</button>
              <button class="btn btn-sm btn-outline-danger my-report-del" type="button" data-id="${item.item_id}">Delete</button>
            </div>
          </div>
        </div>
      </div>
    </div>
  `).join('');

  list.querySelectorAll('.my-report-edit').forEach((btn) => {
    btn.addEventListener('click', () => {
      const item = items.find((i) => i.item_id === Number(btn.dataset.id));
      if (item) openReportModal(item.type, item);
    });
  });

  list.querySelectorAll('.my-report-del').forEach((btn) => {
    btn.addEventListener('click', async () => {
      await api.del(`/api/items/${btn.dataset.id}`);
      showToast('Report removed.', 'info');
      await loadMyReports();
      await loadPublicItems();
    });
  });
}
