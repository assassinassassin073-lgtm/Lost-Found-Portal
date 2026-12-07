export const api = {
  async request(url, options = {}) {
    const opts = {
      credentials: 'same-origin',
      ...options,
    };
    if (opts.body && !(opts.body instanceof FormData) && !opts.headers?.['Content-Type']) {
      opts.headers = { 'Content-Type': 'application/json', ...(opts.headers || {}) };
      if (typeof opts.body !== 'string') {
        opts.body = JSON.stringify(opts.body);
      }
    }
    const res = await fetch(url, opts);
    let data = {};
    const text = await res.text();
    if (text) {
      try {
        data = JSON.parse(text);
      } catch {
        data = { error: text };
      }
    }
    if (!res.ok) {
      const err = new Error(data.error || `Request failed (${res.status})`);
      err.status = res.status;
      throw err;
    }
    return data;
  },

  get(url) {
    return this.request(url, { method: 'GET' });
  },

  post(url, body) {
    return this.request(url, { method: 'POST', body });
  },

  patch(url, body) {
    return this.request(url, { method: 'PATCH', body });
  },

  put(url, body) {
    return this.request(url, { method: 'PUT', body });
  },

  del(url) {
    return this.request(url, { method: 'DELETE' });
  },
};

export function esc(value) {
  if (value === null || value === undefined) return '';
  return String(value)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

export function statusClass(status) {
  switch (status) {
    case 'Open': return 'status-open';
    case 'Claim Pending':
    case 'Pending': return 'status-claim-pending';
    case 'Approved': return 'status-approved';
    case 'Handed Over': return 'status-handed-over';
    case 'Rejected': return 'status-rejected';
    default: return 'status-closed';
  }
}

export function formatTimestamp(iso) {
  if (!iso) return '';
  try {
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return iso;
    return d.toLocaleString(undefined, {
      year: 'numeric',
      month: 'short',
      day: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    });
  } catch {
    return iso;
  }
}

export function showToast(message, variant = 'primary') {
  const container = document.getElementById('toastContainer');
  if (!container) return;
  const el = document.createElement('div');
  const bg = variant === 'danger' ? 'bg-danger text-white'
    : variant === 'success' ? 'bg-success text-white'
    : variant === 'warning' ? 'bg-warning text-dark'
    : 'bg-dark text-white';

  el.className = `toast align-items-center ${bg} border-0 show mb-2`;
  el.setAttribute('role', 'alert');
  el.innerHTML = `
    <div class="d-flex">
      <div class="toast-body small fw-semibold">${esc(message)}</div>
      <button type="button" class="btn-close ${variant === 'warning' ? '' : 'btn-close-white'} me-2 m-auto" aria-label="Close"></button>
    </div>
  `;
  el.querySelector('.btn-close').addEventListener('click', () => el.remove());
  container.appendChild(el);
  setTimeout(() => el.remove(), 4200);
}

const modalInstances = new Map();

export function openModal(id) {
  const el = document.getElementById(id);
  if (!el) return;
  if (window.bootstrap?.Modal) {
    let inst = modalInstances.get(id);
    if (!inst) {
      inst = new window.bootstrap.Modal(el);
      modalInstances.set(id, inst);
    }
    inst.show();
  } else {
    el.classList.add('show', 'fallback-open');
    el.removeAttribute('aria-hidden');
  }
}

export function closeModal(id) {
  const el = document.getElementById(id);
  if (!el) return;
  if (window.bootstrap?.Modal) {
    const inst = modalInstances.get(id) || window.bootstrap.Modal.getInstance(el);
    if (inst) inst.hide();
  } else {
    el.classList.remove('show', 'fallback-open');
    el.setAttribute('aria-hidden', 'true');
  }
}

// Ensure close buttons work even in offline fallback mode
document.addEventListener('click', (e) => {
  const dismissBtn = e.target.closest('[data-bs-dismiss="modal"]');
  if (dismissBtn && !window.bootstrap?.Modal) {
    const modal = dismissBtn.closest('.modal');
    if (modal?.id) closeModal(modal.id);
  }
});
