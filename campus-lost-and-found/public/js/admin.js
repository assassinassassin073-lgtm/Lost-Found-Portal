import { api, closeModal, esc, formatTimestamp, openModal, showToast, statusClass } from './api.js';
import { isAdmin } from './auth.js';

let activeAdminTab = 'claims';
let onAdminMutated = () => {};

export function initAdmin(onMutated) {
  onAdminMutated = onMutated || (() => {});

  document.querySelectorAll('[data-admin-tab]').forEach((btn) => {
    btn.addEventListener('click', () => switchAdminTab(btn.dataset.adminTab));
  });

  document.getElementById('adminRefreshBtn')?.addEventListener('click', () => loadAdminDashboard());

  document.getElementById('adminActionForm')?.addEventListener('submit', async (e) => {
    e.preventDefault();
    const claimId = document.getElementById('adminActionClaimId').value;
    const kind = document.getElementById('adminActionKind').value;
    const handover_note = document.getElementById('adminActionNote').value.trim();

    try {
      await api.post(`/api/admin/claims/${claimId}/${kind}`, { handover_note });
      closeModal('adminActionModal');
      const msg = kind === 'approve' ? 'Claim approved and handover instructions saved.'
        : kind === 'reject' ? 'Claim rejected.'
        : 'Safe handover confirmed and item marked Handed Over!';
      showToast(msg, 'success');
      await loadAdminDashboard();
      onAdminMutated();
    } catch (err) {
      showToast(err.message, 'danger');
    }
  });
}

function switchAdminTab(tabName) {
  activeAdminTab = tabName;
  document.querySelectorAll('[data-admin-tab]').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.adminTab === tabName);
  });
  document.querySelectorAll('.admin-tab-pane').forEach((pane) => {
    pane.classList.toggle('d-none', pane.id !== `admin-tab-${tabName}`);
  });
}

export async function refreshAdminBadge() {
  const badge = document.getElementById('adminPendingBadge');
  if (!badge || !isAdmin()) {
    badge?.classList.add('d-none');
    return;
  }
  try {
    const overview = await api.get('/api/admin/overview');
    const pending = overview.claims?.pending_claims ?? 0;
    badge.textContent = pending;
    badge.classList.toggle('d-none', pending === 0);
  } catch {
    badge.classList.add('d-none');
  }
}

export async function loadAdminDashboard() {
  if (!isAdmin()) return;
  try {
    const [overview, claimsData, itemsData, logsData] = await Promise.all([
      api.get('/api/admin/overview'),
      api.get('/api/admin/claims'),
      api.get('/api/admin/items'),
      api.get('/api/admin/logs?limit=100'),
    ]);

    document.getElementById('admPendingClaims').textContent = overview.claims?.pending_claims ?? 0;
    document.getElementById('admApprovedClaims').textContent = overview.claims?.approved_claims ?? 0;
    document.getElementById('admHandedOver').textContent = overview.claims?.completed_handovers ?? 0;
    document.getElementById('admTotalUsers').textContent = overview.users?.total_users ?? 0;

    const badge = document.getElementById('adminPendingBadge');
    const pendingCount = overview.claims?.pending_claims ?? 0;
    if (badge) {
      badge.textContent = pendingCount;
      badge.classList.toggle('d-none', pendingCount === 0);
    }

    renderClaimsQueue(claimsData.claims || []);
    renderAdminItems(itemsData.items || []);
    renderActivityLogs(logsData.logs || []);
    switchAdminTab(activeAdminTab);
  } catch (err) {
    showToast(err.message, 'danger');
  }
}

function renderClaimsQueue(claims) {
  const host = document.getElementById('admin-tab-claims');
  if (claims.length === 0) {
    host.innerHTML = `<div class="empty-state"><h5>No ownership claims in queue</h5></div>`;
    return;
  }

  host.innerHTML = `<div class="d-flex flex-column gap-3">` + claims.map((c) => `
    <div class="claim-review-card">
      <div class="d-flex flex-wrap justify-content-between align-items-start gap-2 mb-2">
        <div>
          <span class="status-pill ${statusClass(c.claim_status)} me-2">${esc(c.claim_status)}</span>
          <strong>Claim #${c.claim_id}</strong> for
          <span class="fw-bold text-primary">#${c.item_id} ${esc(c.item_title)}</span>
          <span class="badge ${c.item_type === 'Lost' ? 'type-pill-lost' : 'type-pill-found'} ms-1">${esc(c.item_type)}</span>
        </div>
        <small class="text-muted">${esc(formatTimestamp(c.created_at))}</small>
      </div>

      <div class="row g-3 mt-1">
        <div class="col-md-6">
          <div class="p-2 rounded bg-light border small">
            <div class="fw-semibold text-dark mb-1">Private Claimant Identity</div>
            <div><strong>${esc(c.claimant_name)}</strong> (${esc(c.claimant_role)})</div>
            <div class="text-muted">${esc(c.claimant_email)}</div>
          </div>
        </div>
        <div class="col-md-6">
          <div class="p-2 rounded bg-light border small">
            <div class="fw-semibold text-dark mb-1">Private Item Reporter</div>
            <div><strong>${esc(c.reporter_name)}</strong> (${esc(c.reporter_role)})</div>
            <div class="text-muted">${esc(c.reporter_email)} · ${esc(c.item_location)} (${esc(c.item_date)})</div>
          </div>
        </div>
      </div>

      <div class="private-box mt-3 small">
        <div class="fw-semibold text-primary mb-1">Claimant's Ownership Explanation</div>
        <div>${esc(c.reason)}</div>
      </div>

      ${c.handover_note ? `
        <div class="handover-box mt-2 small">
          <strong>Handover / Review Note:</strong> ${esc(c.handover_note)}
        </div>
      ` : ''}

      <div class="d-flex flex-wrap gap-2 mt-3">
        ${c.claim_status === 'Pending' ? `
          <button class="btn btn-sm btn-primary admin-claim-btn" type="button" data-id="${c.claim_id}" data-kind="approve" data-title="${esc(c.item_title)}">Approve Claim</button>
          <button class="btn btn-sm btn-outline-danger admin-claim-btn" type="button" data-id="${c.claim_id}" data-kind="reject" data-title="${esc(c.item_title)}">Reject</button>
        ` : ''}
        ${(c.claim_status === 'Approved' || c.claim_status === 'Pending') ? `
          <button class="btn btn-sm btn-emerald admin-claim-btn" type="button" data-id="${c.claim_id}" data-kind="handover" data-title="${esc(c.item_title)}">Confirm Safe Handover</button>
        ` : ''}
      </div>
    </div>
  `).join('') + `</div>`;

  host.querySelectorAll('.admin-claim-btn').forEach((btn) => {
    btn.addEventListener('click', () => openAdminClaimModal(btn.dataset.id, btn.dataset.kind, btn.dataset.title));
  });
}

function openAdminClaimModal(claimId, kind, itemTitle) {
  document.getElementById('adminActionClaimId').value = claimId;
  document.getElementById('adminActionKind').value = kind;
  const titleEl = document.getElementById('adminActionTitle');
  const descEl = document.getElementById('adminActionDesc');
  const noteEl = document.getElementById('adminActionNote');
  const submitBtn = document.getElementById('adminActionSubmitBtn');

  if (kind === 'approve') {
    titleEl.textContent = `Approve Claim #${claimId}`;
    descEl.textContent = `Approving this claim marks "${itemTitle}" as Approved and shares private pickup instructions with the verified claimant.`;
    noteEl.value = 'Collect at Student Welfare Desk (Admin Block Room 104), Mon-Fri 09:30-16:30. Bring your Campus ID.';
    submitBtn.className = 'btn btn-primary fw-semibold';
    submitBtn.textContent = 'Approve & Send Pickup Info';
  } else if (kind === 'reject') {
    titleEl.textContent = `Reject Claim #${claimId}`;
    descEl.textContent = `Rejecting this claim on "${itemTitle}". If no other claims remain, the item re-opens for discovery.`;
    noteEl.value = 'Verification details did not sufficiently match the item record.';
    submitBtn.className = 'btn btn-danger fw-semibold';
    submitBtn.textContent = 'Reject Claim';
  } else {
    titleEl.textContent = `Confirm Safe Handover (Claim #${claimId})`;
    descEl.textContent = `Confirm physical ID verification and safe handover of "${itemTitle}". Both item and claim will close as Handed Over.`;
    noteEl.value = 'Verified Campus ID and completed safe handover at Student Welfare Desk.';
    submitBtn.className = 'btn btn-emerald fw-semibold';
    submitBtn.textContent = 'Confirm Safe Handover';
  }

  openModal('adminActionModal');
}

function renderAdminItems(items) {
  const host = document.getElementById('admin-tab-items');
  if (items.length === 0) {
    host.innerHTML = `<div class="empty-state"><h5>No item reports</h5></div>`;
    return;
  }

  const statuses = ['Open', 'Claim Pending', 'Approved', 'Handed Over', 'Closed', 'Rejected'];
  host.innerHTML = `
    <div class="card border-0 shadow-sm rounded-4 overflow-hidden">
      <div class="table-responsive">
        <table class="table table-hover align-middle mb-0 small">
          <thead class="table-light">
            <tr>
              <th>ID</th>
              <th>Item</th>
              <th>Reporter (Private)</th>
              <th>Location &amp; Date</th>
              <th>Claims</th>
              <th>Status</th>
              <th>Actions</th>
            </tr>
          </thead>
          <tbody>
            ${items.map((i) => `
              <tr>
                <td class="fw-bold">#${i.item_id}</td>
                <td>
                  <span class="badge ${i.type === 'Lost' ? 'type-pill-lost' : 'type-pill-found'} me-1">${esc(i.type)}</span>
                  <strong>${esc(i.title)}</strong>
                  <div class="text-muted">${esc(i.category)}</div>
                </td>
                <td>
                  <div>${esc(i.reporter_name)}</div>
                  <div class="text-muted">${esc(i.reporter_email)}</div>
                </td>
                <td>
                  <div>${esc(i.location)}</div>
                  <div class="text-muted">${esc(i.date)}</div>
                </td>
                <td>${i.claim_count ?? 0} (${i.pending_claim_count ?? 0} pending)</td>
                <td>
                  <select class="form-select form-select-sm admin-item-status" data-id="${i.item_id}">
                    ${statuses.map((s) => `<option value="${s}" ${s === i.status ? 'selected' : ''}>${s}</option>`).join('')}
                  </select>
                </td>
                <td>
                  <button class="btn btn-sm btn-outline-danger admin-item-del" type="button" data-id="${i.item_id}">Delete</button>
                </td>
              </tr>
            `).join('')}
          </tbody>
        </table>
      </div>
    </div>
  `;

  host.querySelectorAll('.admin-item-status').forEach((sel) => {
    sel.addEventListener('change', async () => {
      try {
        await api.patch(`/api/admin/items/${sel.dataset.id}/status`, { status: sel.value });
        showToast(`Item #${sel.dataset.id} status updated to ${sel.value}.`, 'success');
        await loadAdminDashboard();
        onAdminMutated();
      } catch (err) {
        showToast(err.message, 'danger');
      }
    });
  });

  host.querySelectorAll('.admin-item-del').forEach((btn) => {
    btn.addEventListener('click', async () => {
      try {
        await api.del(`/api/admin/items/${btn.dataset.id}`);
        showToast(`Item #${btn.dataset.id} removed.`, 'info');
        await loadAdminDashboard();
        onAdminMutated();
      } catch (err) {
        showToast(err.message, 'danger');
      }
    });
  });
}

function renderActivityLogs(logs) {
  const host = document.getElementById('admin-tab-logs');
  if (logs.length === 0) {
    host.innerHTML = `<div class="empty-state"><h5>No activity recorded yet</h5></div>`;
    return;
  }

  host.innerHTML = `
    <div class="card border-0 shadow-sm rounded-4 overflow-hidden">
      <div class="table-responsive">
        <table class="table table-sm table-striped align-middle mb-0 small">
          <thead class="table-light">
            <tr>
              <th>Log #</th>
              <th>Timestamp</th>
              <th>Actor</th>
              <th>Action</th>
            </tr>
          </thead>
          <tbody>
            ${logs.map((l) => `
              <tr>
                <td class="text-muted">#${l.log_id}</td>
                <td class="text-nowrap">${esc(formatTimestamp(l.created_at))}</td>
                <td>
                  <strong>${esc(l.user_name || 'System')}</strong>
                  <span class="badge bg-secondary ms-1">${esc(l.user_role || '')}</span>
                </td>
                <td>${esc(l.action)}</td>
              </tr>
            `).join('')}
          </tbody>
        </table>
      </div>
    </div>
  `;
}
