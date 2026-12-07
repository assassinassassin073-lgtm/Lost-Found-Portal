import { api, esc, formatTimestamp, statusClass } from './api.js';

export async function loadMyClaims() {
  const list = document.getElementById('myClaimsList');
  const empty = document.getElementById('myClaimsEmpty');

  const data = await api.get('/api/claims/mine');
  const claims = data.claims || [];

  if (claims.length === 0) {
    list.innerHTML = '';
    empty.classList.remove('d-none');
    return;
  }

  empty.classList.add('d-none');
  list.innerHTML = claims.map((c) => {
    const handoverHtml = c.handover_note
      ? `<div class="handover-box mt-3 small">
           <strong>Safe Collection Instructions (Admin Verified):</strong><br/>
           ${esc(c.handover_note)}
         </div>`
      : c.claim_status === 'Pending'
      ? `<div class="small text-muted mt-2">Awaiting Campus Admin verification. Pickup details will appear here once approved.</div>`
      : '';

    return `
      <div class="claim-review-card">
        <div class="d-flex flex-wrap justify-content-between align-items-start gap-2 mb-2">
          <div>
            <span class="badge ${c.item_type === 'Lost' ? 'type-pill-lost' : 'type-pill-found'} me-1">${esc(c.item_type)}</span>
            <span class="status-pill ${statusClass(c.claim_status)}">${esc(c.claim_status)}</span>
            <span class="ms-2 fw-bold">${esc(c.item_title)}</span>
          </div>
          <small class="text-muted">Claim #${c.claim_id} · Submitted ${esc(formatTimestamp(c.created_at))}</small>
        </div>
        <div class="small text-muted mb-2">
          ${esc(c.item_category)} · 📍 ${esc(c.item_location)} · Item Date: ${esc(c.item_date)} · Item Status: <strong>${esc(c.item_status)}</strong>
        </div>
        <div class="private-box small">
          <div class="fw-semibold text-primary mb-1">Your Private Ownership Verification</div>
          <div>${esc(c.reason)}</div>
        </div>
        ${handoverHtml}
      </div>
    `;
  }).join('');
}
