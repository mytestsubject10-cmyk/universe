/**
 * UniVerse App Core
 * Handles: session, auth guards, sidebar, top-bar, notifications, toasts, utils
 */

// ─────────────────────────────────────────────
// Session Management
// ─────────────────────────────────────────────
const Session = {
  KEY: 'universe_session',
  get:        ()     => { try { return JSON.parse(localStorage.getItem(Session.KEY)); } catch { return null; } },
  set:        (data) => localStorage.setItem(Session.KEY, JSON.stringify(data)),
  clear:      ()     => localStorage.removeItem(Session.KEY),
  isLoggedIn: ()     => !!Session.get()?.token,
  getRole:    ()     => Session.get()?.user?.role || null,
  getUser:    ()     => Session.get()?.user || null,
};

// ─────────────────────────────────────────────
// Asset URL helper
// ─────────────────────────────────────────────
// Backend serves uploaded files at /uploads/** but the frontend may run on
// a different origin (file://, vite dev server, etc.). Normalise relative
// /uploads/... paths to absolute URLs against the API host. Already-absolute
// URLs and empty values are passed through untouched.
const Asset = {
  BACKEND: window._ENV?.BACKEND ?? 'http://localhost:8080',
  url(path) {
    if (!path) return '';
    return path.startsWith('http') ? path : Asset.BACKEND + path;
  }
};

// ─────────────────────────────────────────────
// Brand assets
// ─────────────────────────────────────────────
// The UniVerse logo is rendered as inline SVG (not a raster) so it scales
// cleanly from sidebar-size (28px) up to hero-size (120px) without blur,
// and so we can recolor via `currentColor`. The shape: a shield wrapping
// an open book, with circuit-tree branches rising from the top — same
// composition as the brand mark.
//
// Pass `animated: true` to apply the entrance/idle animations defined in
// style.css (.brand-logo class). For static contexts (e.g. PDF previews)
// pass false to skip the animation hooks.
const Brand = {
  logo({ size = 32, animated = true, className = '' } = {}) {
    const cls = ['brand-logo', animated ? 'brand-logo-anim' : '', className]
      .filter(Boolean).join(' ');
    return `
      <svg class="${cls}" width="${size}" height="${size * 1.1}"
           viewBox="0 0 100 110" fill="none" aria-hidden="true">
        <g class="brand-branches" stroke="currentColor" stroke-width="2.2"
           stroke-linecap="round" stroke-linejoin="round" fill="none">
          <path d="M50 35 V18"/><circle cx="50" cy="13" r="3" fill="currentColor"/>
          <path d="M50 24 H38 V14"/><circle cx="38" cy="10" r="2.8" fill="currentColor"/>
          <path d="M50 24 H62 V14"/><circle cx="62" cy="10" r="2.8" fill="currentColor"/>
          <path d="M50 30 H26 V20"/><circle cx="26" cy="16" r="2.6" fill="currentColor"/>
          <path d="M50 30 H74 V20"/><circle cx="74" cy="16" r="2.6" fill="currentColor"/>
          <path d="M50 34 H16 V26"/><circle cx="16" cy="22" r="2.4" fill="currentColor"/>
          <path d="M50 34 H84 V26"/><circle cx="84" cy="22" r="2.4" fill="currentColor"/>
        </g>
        <path class="brand-shield"
              d="M50 36 L20 44 V62 Q20 78 50 92 Q80 78 80 62 V44 Z"
              stroke="currentColor" stroke-width="3" fill="none" stroke-linejoin="round"/>
        <g class="brand-book" stroke="currentColor" stroke-width="2"
           fill="none" stroke-linecap="round">
          <path d="M32 58 Q40 54 50 56 Q60 54 68 58 V76 Q60 72 50 74 Q40 72 32 76 Z"
                fill="rgba(255,255,255,0.04)"/>
          <path d="M50 56 V74"/>
          <path d="M37 62 H46"/><path d="M37 66 H46"/><path d="M37 70 H44"/>
          <path d="M54 62 H63"/><path d="M54 66 H63"/><path d="M56 70 H63"/>
        </g>
      </svg>`;
  },

  /** Full lockup: logo + wordmark + optional tagline. Used on login / reset. */
  lockup({ size = 80, tagline = true } = {}) {
    return `
      <div class="brand-lockup">
        ${Brand.logo({ size, animated: true })}
        <div class="brand-wordmark">
          <span class="brand-uni">Uni</span><span class="brand-verse">Verse</span>
        </div>
        ${tagline ? `<div class="brand-tagline">Your Academic Infrastructure, Secured</div>` : ''}
      </div>`;
  }
};

// ─────────────────────────────────────────────
// Utilities
// ─────────────────────────────────────────────
const Utils = {
  formatGrade: (mark) => mark === null || mark === undefined ? '—' : `${parseFloat(mark).toFixed(2)} / 20`,

  getMention: (mark) => {
    if (mark === null || mark === undefined) return { label: 'Pending', cls: 'badge-muted' };
    if (mark >= 16)   return { label: 'Excellent',  cls: 'badge-success' };
    if (mark >= 14)   return { label: 'Very Good',  cls: 'badge-info' };
    if (mark >= 12)   return { label: 'Good',       cls: 'badge-primary' };
    if (mark >= 10)   return { label: 'Pass',       cls: 'badge-warning' };
    return                   { label: 'Failed',     cls: 'badge-danger' };
  },

  timeAgo: (iso) => {
    const diff = Date.now() - new Date(iso).getTime();
    const m = Math.floor(diff / 60000);
    if (m < 1)  return 'Just now';
    if (m < 60) return `${m}m ago`;
    const h = Math.floor(m / 60);
    if (h < 24) return `${h}h ago`;
    const d = Math.floor(h / 24);
    return `${d}d ago`;
  },

  formatTime: (t) => {
    const [h, m] = t.split(':').map(Number);
    return `${h % 12 || 12}:${String(m).padStart(2,'0')} ${h < 12 ? 'AM' : 'PM'}`;
  },

  toast: (msg, type = 'info') => {
    const el = document.createElement('div');
    el.className = `toast toast-${type}`;
    el.textContent = msg;
    document.getElementById('toast-container')?.appendChild(el);
    setTimeout(() => el.classList.add('toast-show'), 10);
    setTimeout(() => { el.classList.remove('toast-show'); setTimeout(() => el.remove(), 300); }, 3500);
  },

  esc: (str) => String(str ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c])),
};

// ─────────────────────────────────────────────
// Upload — file picker UX (validation, preview, progress bar)
// ─────────────────────────────────────────────
//
// Single source of truth for upload constraints. The numbers mirror what each
// backend service enforces in its own validateAndSaveAttachment(); changing
// them here without changing the matching MAX_FILE_BYTES in Java will let
// uploads through the client check that then fail at the server.
//
// Spring's spring.servlet.multipart.max-file-size is set to 50MB globally,
// which is the absolute ceiling — anything larger never reaches a controller.
const Upload = (() => {
  /** Per-feature upload profile. ext arrays are case-insensitive. */
  const PROFILES = {
    // Chat attachment — ChatService.MAX_FILE_BYTES
    chat: {
      maxBytes: 25 * 1024 * 1024,
      exts: ['pdf','doc','docx','ppt','pptx','xls','xlsx','txt','csv','md',
             'png','jpg','jpeg','gif','webp','zip'],
    },
    // Discussion question/reply — DiscussionService.MAX_FILE_BYTES
    discussion: {
      maxBytes: 25 * 1024 * 1024,
      exts: ['pdf','doc','docx','ppt','pptx','xls','xlsx','txt','csv','md',
             'png','jpg','jpeg','gif','webp','zip'],
    },
    // Assignment file (creation or submission) — AssignmentService.MAX_FILE_BYTES
    assignment: {
      maxBytes: 50 * 1024 * 1024,
      exts: ['pdf','doc','docx','ppt','pptx','xls','xlsx','txt','csv','md',
             'png','jpg','jpeg','zip'],
    },
    // Justification proof — JustificationService.MAX_FILE_BYTES
    justification: {
      maxBytes: 10 * 1024 * 1024,
      exts: ['pdf','png','jpg','jpeg','webp','doc','docx'],
    },
    // Teacher resource — ResourceController.MAX_FILE_SIZE_BYTES
    resource: {
      maxBytes: 50 * 1024 * 1024,
      exts: ['pdf','doc','docx','ppt','pptx','xls','xlsx','txt','csv','md',
             'png','jpg','jpeg','zip'],
    },
  };

  /** Human-readable file size. 0 → "0 B", 1500 → "1.5 KB", 1.7e6 → "1.7 MB". */
  function humanSize(bytes) {
    if (bytes == null || isNaN(bytes)) return '';
    if (bytes < 1024) return bytes + ' B';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
    if (bytes < 1024 * 1024 * 1024) return (bytes / 1024 / 1024).toFixed(1) + ' MB';
    return (bytes / 1024 / 1024 / 1024).toFixed(2) + ' GB';
  }

  /** Get the lowercase extension after the last dot, or '' if there isn't one. */
  function extOf(name) {
    if (!name) return '';
    const i = name.lastIndexOf('.');
    return i < 0 || i === name.length - 1 ? '' : name.substring(i + 1).toLowerCase();
  }

  /**
   * Client-side validation. Mirrors the server's checks so the user gets
   * an instant "too big / wrong type" message instead of waiting for the
   * upload to fail. Returns { ok: true } or { ok: false, reason: string }.
   *
   * IMPORTANT: this is a UX nicety, not a security boundary — the server
   * still validates everything. A malicious client can bypass any of this.
   */
  function validate(file, profileName) {
    const p = PROFILES[profileName];
    if (!p) return { ok: false, reason: 'Unknown upload profile.' };
    if (!file) return { ok: false, reason: 'No file selected.' };
    if (file.size === 0) {
      return { ok: false, reason: 'This file is empty.' };
    }
    if (file.size > p.maxBytes) {
      return {
        ok: false,
        reason: `File is too large (${humanSize(file.size)}). Maximum is ${humanSize(p.maxBytes)}.`,
      };
    }
    const ext = extOf(file.name);
    if (!ext) {
      return { ok: false, reason: 'File must have an extension.' };
    }
    if (!p.exts.includes(ext)) {
      return {
        ok: false,
        reason: `Files of type .${ext} aren't allowed here. Try: ${p.exts.slice(0, 6).join(', ')}…`,
      };
    }
    return { ok: true };
  }

  /**
   * Render a validation/preview block into a host element. Idempotent —
   * call again to update. Returns the validation result so the caller can
   * decide whether to enable its submit button.
   *
   * Rendered states:
   *   no file        → empty
   *   invalid file   → red box with reason; caller should disable submit
   *   valid file     → grey box with name, size, and the "/ max" hint
   */
  function renderPreview(hostEl, file, profileName) {
    if (!hostEl) return { ok: false, reason: 'No host element.' };
    if (!file) { hostEl.innerHTML = ''; return { ok: false, reason: 'No file.' }; }

    const v = validate(file, profileName);
    const p = PROFILES[profileName] || { maxBytes: 0 };
    const sizeStr = humanSize(file.size);
    const maxStr  = humanSize(p.maxBytes);

    if (!v.ok) {
      hostEl.innerHTML = `
        <div class="upload-preview upload-preview-error">
          <div class="upload-preview-icon">⚠</div>
          <div class="upload-preview-body">
            <div class="upload-preview-name">${Utils.esc(file.name)}</div>
            <div class="upload-preview-meta">${Utils.esc(v.reason)}</div>
          </div>
        </div>`;
      return v;
    }
    hostEl.innerHTML = `
      <div class="upload-preview">
        <div class="upload-preview-icon">📎</div>
        <div class="upload-preview-body">
          <div class="upload-preview-name">${Utils.esc(file.name)}</div>
          <div class="upload-preview-meta">${sizeStr} · max ${maxStr}</div>
        </div>
      </div>`;
    return v;
  }

  /**
   * Replace the host's content with a progress bar. Returns a function the
   * caller passes to the API as onProgress — it updates the bar's width
   * and the percentage label, and at 1.0 swaps the label to "Processing…"
   * (the server may still be saving the file after the bytes finish flying).
   */
  function showProgress(hostEl, file) {
    if (!hostEl) return () => {};
    hostEl.innerHTML = `
      <div class="upload-preview">
        <div class="upload-preview-icon">⬆</div>
        <div class="upload-preview-body">
          <div class="upload-preview-name">${Utils.esc(file?.name || 'Uploading…')}</div>
          <div class="upload-preview-meta">
            <span data-upload-pct>0%</span> · <span data-upload-status>Uploading…</span>
          </div>
          <div class="progress-bg" style="margin-top:8px;">
            <div class="progress-fill" data-upload-bar
                 style="width:0%;background:var(--primary);"></div>
          </div>
        </div>
      </div>`;
    const bar    = hostEl.querySelector('[data-upload-bar]');
    const pct    = hostEl.querySelector('[data-upload-pct]');
    const status = hostEl.querySelector('[data-upload-status]');

    return ratio => {
      const pctNum = Math.round(ratio * 100);
      if (bar) bar.style.width = pctNum + '%';
      if (pct) pct.textContent = pctNum + '%';
      if (status && ratio >= 1) status.textContent = 'Processing…';
    };
  }

  /** Empty the preview/progress host. */
  function clearHost(hostEl) {
    if (hostEl) hostEl.innerHTML = '';
  }

  return {
    PROFILES,
    humanSize,
    validate,
    renderPreview,
    showProgress,
    clearHost,
  };
})();

// ─────────────────────────────────────────────
// Nav configs per role
// ─────────────────────────────────────────────
const NAV = {
  STUDENT: [
    { section: 'Core' },
    { label: 'Dashboard',     href: 'dashboard.html',         icon: '⊞' },
    { section: 'Academics' },
    { label: 'Courses',       href: 'courses-list.html',      icon: '📚' },
    { label: 'Timetable',     href: 'timetable.html',         icon: '🗓' },
    { label: 'Attendance',    href: 'attendance.html',        icon: '✅' },
    { label: 'Grades',        href: 'grades-overview.html',   icon: '📊' },
    { section: 'Work' },
    { label: 'Assignments',   href: 'assignments.html',       icon: '📝' },
    { section: 'Connect' },
    { label: 'Messages',      href: 'messages.html',          icon: '💬' },
    { label: 'Announcements', href: 'announcements.html',     icon: '📢' },
    { label: 'Clubs',         href: 'clubs.html',             icon: '🎭' },
    { label: 'Discussions',   href: 'discussion.html',        icon: '🗣' },
    { label: 'Notifications', href: 'notifications.html',     icon: '🔔' },
  ],
  TEACHER: [
    { section: 'Core' },
    { label: 'Dashboard',     href: 'teacher-dashboard.html', icon: '⊞' },
    { section: 'Teaching' },
    { label: 'Courses',       href: 'teacher-resources.html', icon: '📚' },
    { label: 'Grade Entry',   href: 'teacher-grades.html',    icon: '📊' },
    { label: 'Assignments',   href: 'assignments.html',       icon: '📝' },
    { label: 'Grading Queue', href: 'grading-queue.html',     icon: '📥' },
    { label: 'QR Attendance', href: 'teacher-qr-session.html',icon: '📷' },
    { label: 'Timetable',     href: 'timetable.html',         icon: '🗓' },
    { section: 'Connect' },
    { label: 'Messages',      href: 'messages.html',          icon: '💬' },
    { label: 'Announcements', href: 'announcements.html',     icon: '📢' },
    { label: 'Clubs',         href: 'clubs.html',             icon: '🎭' },
    { label: 'Discussions',   href: 'discussion.html',        icon: '🗣' },
    { label: 'Notifications', href: 'notifications.html',     icon: '🔔' },
  ],
  ADMIN: [
    { section: 'Overview' },
    { label: 'Dashboard',     href: 'admin-dashboard.html',   icon: '⊞' },
    { section: 'Management' },
    { label: 'Users',         href: 'admin-users.html',       icon: '👥' },
    { label: 'Courses',       href: 'admin-courses.html',     icon: '📚' },
    { label: 'Timetable',     href: 'admin-timetable.html',   icon: '🗓' },
    { label: 'Structure',     href: 'admin-structure.html',   icon: '🏛' },
    { label: 'Attendance',    href: 'admin-attendance.html',  icon: '✅' },
    { label: 'Justifications', href: 'admin-justifications.html', icon: '📑' },
    { label: 'Grade Audit',   href: 'admin-grade-audit.html', icon: '🕵' },
    { label: 'Grade Requests', href: 'admin-grade-submissions.html', icon: '📋' },
    { label: 'Assignments',   href: 'assignments.html',       icon: '📝' },
    { section: 'Communication' },
    { label: 'Announcements', href: 'admin-announcements.html', icon: '📢' },
    { label: 'Clubs',         href: 'admin-clubs.html',         icon: '🎭' },
    { label: 'Messages',      href: 'messages.html',          icon: '💬' },
    { label: 'Discussions',   href: 'discussion.html',        icon: '🗣' },
    { label: 'Notifications', href: 'notifications.html',     icon: '🔔' },
    // NOTE: Audit Logs and system tools are DEVELOPER-only — not shown here
  ],
  // ── DEVELOPER: read-only access to audit logs & system health ──────────
  DEVELOPER: [
    { section: 'System' },
    { label: 'Dev Console',   href: 'developer-dashboard.html', icon: '🖥️' },
    { label: 'Audit Logs',    href: 'admin-audit.html',         icon: '📋' },
    { section: 'Connect' },
    { label: 'Announcements', href: 'announcements.html',       icon: '📢' },
    { label: 'Messages',      href: 'messages.html',            icon: '💬' },
    { label: 'Notifications', href: 'notifications.html',       icon: '🔔' },
  ],
};

// ─────────────────────────────────────────────
// Sidebar renderer
// ─────────────────────────────────────────────
function renderSidebar(activeHref) {
  const role = Session.getRole();
  const user = Session.getUser();
  const items = NAV[role] || NAV.STUDENT;
  const currentPage = activeHref || window.location.pathname.split('/').pop();
  const isAdmin     = role === 'ADMIN';
  const isDeveloper = role === 'DEVELOPER';

  const navHTML = items.map(item => {
    if (item.section) return `<div class="nav-section-title">${item.section}</div>`;
    const active = currentPage === item.href ? 'active' : '';
    return `<a href="${item.href}" class="nav-item ${active}"><span class="nav-icon">${item.icon}</span>${Utils.esc(item.label)}</a>`;
  }).join('');

  const initials = user?.full_name?.split(' ').map(n => n[0]).slice(0,2).join('') || '?';
  const avatarUrl = user?.profile_image_url ? Asset.url(user.profile_image_url) : null;
  // The image fills the .user-avatar circle; on a 404 we strip it so the
  // initials underneath show through. Object-fit:cover crops square so the
  // sidebar layout stays identical to the initials version.
  const avatarInner = avatarUrl
    ? `<img src="${Utils.esc(avatarUrl)}" alt="" style="width:100%;height:100%;border-radius:50%;object-fit:cover;display:block;" onerror="this.remove();this.parentElement.textContent='${Utils.esc(initials)}';">`
    : Utils.esc(initials);
  const roleLabel = role === 'TEACHER'   ? `Dr. · ${Session.get()?.user?.email?.split('@')[0] || ''}` :
                    role === 'ADMIN'     ? 'Administrator' :
                    role === 'DEVELOPER' ? 'Developer'     : 'Student';

  const sidebar = document.getElementById('sidebar');
  if (!sidebar) return;

  const sidebarClass = isAdmin ? 'sidebar sidebar-admin' : isDeveloper ? 'sidebar sidebar-developer' : 'sidebar';
  sidebar.className = sidebarClass;
  sidebar.innerHTML = `
    <div class="sidebar-header">
      ${Brand.logo({ size: 26 })}
      <div>
        <div class="logo-text">UniVerse</div>
        <span class="logo-text-tag">${isAdmin ? 'Admin' : isDeveloper ? 'Developer' : (role === 'TEACHER' ? 'Teacher' : 'Student')}</span>
      </div>
    </div>
    <nav class="sidebar-nav">${navHTML}</nav>
    <div class="sidebar-footer">
      <a href="profile.html" class="user-widget" style="cursor:pointer;text-decoration:none;color:inherit;">
        <div class="user-avatar" style="overflow:hidden;">${avatarInner}</div>
        <div>
          <div style="font-size:0.9em;font-weight:600;">${Utils.esc(user?.full_name || 'User')}</div>
          <div style="font-size:0.72em;color:var(--text-soft);">${Utils.esc(roleLabel)}</div>
        </div>
      </a>
    </div>
  `;
}

// ─────────────────────────────────────────────
// Top header renderer
// ─────────────────────────────────────────────
function renderTopHeader(pageTitle, extraHTML = '') {
  const el = document.getElementById('top-header');
  if (!el) return;
  // Hide the global search for DEVELOPER (back-office surface) — they don't
  // need to grep across student/teacher content.
  const showSearch = Session.getRole() !== 'DEVELOPER';
  el.innerHTML = `
    <button class="hamburger-btn" onclick="openSidebar()">☰</button>
    <div class="page-title">${Utils.esc(pageTitle)}</div>
    ${showSearch ? `
      <div class="global-search-wrap" id="global-search-wrap">
        <span class="global-search-icon">🔍</span>
        <input type="search" id="global-search-input" class="global-search-input"
               placeholder="Search courses, announcements, people…"
               autocomplete="off"
               oninput="GlobalSearch.onInput()"
               onfocus="GlobalSearch.onFocus()"
               onkeydown="GlobalSearch.onKeyDown(event)">
      </div>` : ''}
    <div class="header-actions">
      ${extraHTML}
      <button class="icon-btn notif-btn" onclick="toggleNotifications()" title="Notifications" id="notif-btn">
        🔔 <span class="notif-badge hidden" id="notif-badge">0</span>
      </button>
      <a href="settings.html" class="icon-btn" title="Settings">⚙️</a>
      <button class="icon-btn" onclick="App.logout()" title="Logout">🚪</button>
    </div>
  `;
  loadNotifications();
}

// ─────────────────────────────────────────────
// Global search — shared dropdown driven by /api/search
// ─────────────────────────────────────────────
const GlobalSearch = (() => {
  let _timer = null;
  let _panel = null;
  let _lastQuery = '';

  const SECTION_META = {
    courses:       { label: 'Courses',       icon: '📚' },
    announcements: { label: 'Announcements', icon: '📢' },
    discussions:   { label: 'Discussions',   icon: '🗣' },
    users:         { label: 'People',        icon: '👤' },
    clubs:         { label: 'Clubs',         icon: '🎭' },
  };

  function ensurePanel() {
    if (_panel) return _panel;
    _panel = document.createElement('div');
    _panel.id = 'global-search-panel';
    document.body.appendChild(_panel);
    // Close when clicking outside the search wrap or panel
    document.addEventListener('mousedown', (e) => {
      const wrap = document.getElementById('global-search-wrap');
      if (!_panel.contains(e.target) && wrap && !wrap.contains(e.target)) {
        close();
      }
    });
    return _panel;
  }

  function open() {
    const wrap = document.getElementById('global-search-wrap');
    if (!wrap) return;
    const p = ensurePanel();
    const r = wrap.getBoundingClientRect();
    p.style.top   = (r.bottom + 6) + 'px';
    p.style.left  = r.left + 'px';
    p.style.width = r.width + 'px';
    p.classList.add('open');
  }

  function close() {
    if (_panel) { _panel.classList.remove('open'); _panel.innerHTML = ''; }
  }

  function setBody(html) {
    open();
    _panel.innerHTML = html;
  }

  function renderResults(q, data) {
    const sections = Object.keys(SECTION_META)
      .map(key => ({ key, items: data[key] || [] }))
      .filter(s => s.items.length > 0);

    if (sections.length === 0) {
      setBody(`<div class="gs-empty">No matches for “${Utils.esc(q)}”.</div>`);
      return;
    }

    const html = sections.map(({ key, items }) => {
      const meta = SECTION_META[key];
      return `
        <div class="gs-section">
          <div class="gs-section-title">${meta.icon} ${meta.label}</div>
          ${items.map(it => `
            <a class="gs-item" href="${Utils.esc(it.link)}">
              <div class="gs-item-title">${Utils.esc(it.title || '')}</div>
              ${it.subtitle ? `<div class="gs-item-sub">${Utils.esc(it.subtitle)}</div>` : ''}
            </a>`).join('')}
        </div>`;
    }).join('');

    setBody(html);
  }

  async function runSearch(q) {
    if (q === _lastQuery) return;
    _lastQuery = q;
    if (!q || q.trim().length < 2) {
      setBody('<div class="gs-empty">Type at least 2 characters to search.</div>');
      return;
    }
    setBody('<div class="gs-empty">Searching…</div>');
    try {
      const data = await API.search.global(q);
      // Discard if the user kept typing in the meantime
      if (q !== _lastQuery) return;
      renderResults(q, data);
    } catch (e) {
      setBody(`<div class="gs-empty">Search failed: ${Utils.esc(e.message || 'unknown error')}</div>`);
    }
  }

  function onInput() {
    const input = document.getElementById('global-search-input');
    const q = input.value;
    clearTimeout(_timer);
    // Debounce: 220ms keeps typing smooth without flooding the backend.
    _timer = setTimeout(() => runSearch(q), 220);
  }

  function onFocus() {
    const input = document.getElementById('global-search-input');
    if (input.value && input.value.trim().length >= 2) {
      // Re-open the panel with the previous query's results.
      open();
    } else {
      setBody('<div class="gs-empty">Type at least 2 characters to search.</div>');
    }
  }

  function onKeyDown(ev) {
    if (ev.key === 'Escape') {
      close();
      ev.target.blur();
    }
  }

  return { onInput, onFocus, onKeyDown, close };
})();

// ─────────────────────────────────────────────
// Notifications panel
// ─────────────────────────────────────────────
let _notifOpen = false;
let _notifPanel = null;

async function loadNotifications() {
  try {
    const notifs = await API.notifications.getMy();
    const unread = notifs.filter(n => !n.is_read).length;
    const badge = document.getElementById('notif-badge');
    if (badge) {
      badge.textContent = unread;
      badge.classList.toggle('hidden', unread === 0);
    }
    // Drive the v2 bell-pulse animation: the surrounding button gets a class
    // when there's unread, which CSS turns into a soft burgundy ring pulse.
    const btn = document.getElementById('notif-btn');
    if (btn) btn.classList.toggle('has-unread', unread > 0);
    window._notifications = notifs;
  } catch (e) { /* silent */ }
}

function toggleNotifications() {
  // Sync with the SPA-router cleanup which resets via window._notifOpen
  if (typeof window._notifOpen !== 'undefined') _notifOpen = window._notifOpen;
  if (_notifOpen) { _notifPanel?.remove(); _notifOpen = false; window._notifOpen = false; return; }
  _notifOpen = true; window._notifOpen = true;
  const notifs = window._notifications || [];
  const panel = document.createElement('div');
  panel.id = 'notif-panel';
  panel.innerHTML = `
    <div class="notif-panel-header">
      <span>Notifications</span>
      <button onclick="markAllNotifRead()" style="font-size:0.8em;background:none;border:none;color:var(--primary);cursor:pointer;">Mark all read</button>
    </div>
    <div class="notif-list">
      ${notifs.length === 0 ? '<div class="notif-empty">No notifications</div>' :
        notifs.slice(0, 8).map(n => `
  <div class="notif-item${n.is_read ? '' : ' notif-unread'}" onclick="openNotif(${n.notification_id}, ${JSON.stringify(n.link || '').replace(/"/g, '&quot;')})">
    <div class="notif-title">${Utils.esc(n.title)}</div>
    <div class="notif-body">${Utils.esc(n.body)}</div>
    <div class="notif-time">${Utils.timeAgo(n.created_at)}</div>
  </div>`).join('')}
    </div>
    <div class="notif-panel-footer" style="text-align:center;padding:10px;border-top:1px solid var(--border);">
      <a href="notifications.html" style="font-size:0.85em;color:var(--primary);text-decoration:none;">View all notifications →</a>
    </div>
  `;
  document.body.appendChild(panel);
  _notifPanel = panel;
  document.addEventListener('click', closeNotifOnOutside, { once: true });
}

function closeNotifOnOutside(e) {
  if (!_notifPanel?.contains(e.target) && e.target.id !== 'notif-btn') {
    _notifPanel?.remove(); _notifOpen = false;
  }
}

async function markNotifRead(id, el) {
  try {
    await API.notifications.markRead(id);
    el.classList.remove('notif-unread');
    await loadNotifications();
  } catch (_) {}
}

/**
 * Bell-dropdown click handler: marks the notification read, then navigates
 * to the linked page if there is one. If no link, behaves like the old
 * markNotifRead — silent mark-as-read.
 */
async function openNotif(id, link) {
  try { await API.notifications.markRead(id); } catch (_) {}
  if (link && link.length > 0) {
    window.location.href = link;
  } else {
    await loadNotifications();
  }
}

async function markAllNotifRead() {
  try {
    await API.notifications.markAllRead();
    _notifPanel?.remove(); _notifOpen = false;
    await loadNotifications();
    Utils.toast('All notifications marked as read.', 'success');
  } catch (_) {
    Utils.toast('Failed to mark notifications as read.', 'error');
  }
}

// ─────────────────────────────────────────────
// App bootstrap
// ─────────────────────────────────────────────
// ─────────────────────────────────────────────
// Global interaction enhancements
// ─────────────────────────────────────────────
// Installs the JS-side helpers that pair with the v2 polish CSS:
//   • Button ripple effect anchored at click position
//   • Top-header gets a `scrolled` class for elevation shadow
//   • Notification bell flagged `has-unread` when count > 0
//
// Idempotent: safe to call multiple times. We use a one-time flag so
// repeated init() calls don't bind duplicate listeners.
function installInteractionEnhancements() {
  if (window.__uvInteractionsInstalled) return;
  window.__uvInteractionsInstalled = true;

  // Ripple effect on .btn-primary / .btn-outline. Anchored at click point.
  document.addEventListener('click', (ev) => {
    const btn = ev.target.closest('.btn-primary, .btn-outline');
    if (!btn || btn.disabled) return;
    const rect = btn.getBoundingClientRect();
    const x = ev.clientX - rect.left;
    const y = ev.clientY - rect.top;
    // Diameter = the longest distance from the click to any corner. That's
    // the smallest circle that fully covers the button.
    const d = Math.hypot(
      Math.max(x, rect.width - x),
      Math.max(y, rect.height - y)
    ) * 2;
    btn.style.setProperty('--ripple-x', `${x}px`);
    btn.style.setProperty('--ripple-y', `${y}px`);
    btn.style.setProperty('--ripple-d', `${d}px`);
    btn.classList.remove('is-rippling');
    // Force reflow so the next class change restarts the transition.
    void btn.offsetWidth;
    btn.classList.add('is-rippling');
    setTimeout(() => btn.classList.remove('is-rippling'), 600);
  });

  // Elevation on the top header when the page-body scrolls.
  const pageBody = document.getElementById('page-body');
  const topHeader = document.getElementById('top-header');
  if (pageBody && topHeader && !pageBody.__scrollBound) {
    pageBody.__scrollBound = true;
    pageBody.addEventListener('scroll', () => {
      if (pageBody.scrollTop > 4) topHeader.classList.add('scrolled');
      else topHeader.classList.remove('scrolled');
    }, { passive: true });
  }

  // Auto count-up for .stat-value numbers. Watches the document for newly
  // inserted .stat-value elements (most pages inject these via innerHTML
  // after an async API call) and animates them from 0 to their final value.
  //
  // Heuristic: animate only when textContent parses as a finite number.
  // "—" placeholders, "5.2 GB", "12m", etc. are left alone since animating
  // a partial parse would lose the units.
  const animatedEls = new WeakSet();
  function animateStatValue(el) {
    if (animatedEls.has(el)) return;
    const raw = (el.textContent || '').trim();
    // Accept plain numbers and locale-formatted (commas as thousands separator
    // from .toLocaleString()). Strip commas before parseFloat. Anything with
    // units, currency symbols, or non-numeric chars is skipped.
    if (!/^-?\d{1,3}(,\d{3})*(\.\d+)?$|^-?\d+(\.\d+)?$/.test(raw)) return;
    const target = parseFloat(raw.replace(/,/g, ''));
    if (!isFinite(target)) return;
    animatedEls.add(el);

    const isInt = Number.isInteger(target);
    const duration = 700;
    const start = performance.now();
    function frame(now) {
      const t = Math.min(1, (now - start) / duration);
      // easeOutCubic — fast start, gentle settle
      const eased = 1 - Math.pow(1 - t, 3);
      const val = target * eased;
      el.textContent = isInt
        ? Math.round(val).toLocaleString()
        : val.toFixed(2);
      if (t < 1) requestAnimationFrame(frame);
      else el.textContent = isInt ? target.toLocaleString() : target.toFixed(2);
    }
    requestAnimationFrame(frame);
  }
  // Run once on existing elements.
  document.querySelectorAll('.stat-value').forEach(animateStatValue);
  // Then watch for new insertions. Most stat numbers arrive async.
  const obs = new MutationObserver((mutations) => {
    for (const m of mutations) {
      for (const n of m.addedNodes) {
        if (!(n instanceof HTMLElement)) continue;
        if (n.matches?.('.stat-value')) animateStatValue(n);
        n.querySelectorAll?.('.stat-value').forEach(animateStatValue);
      }
      // textContent changes on an existing .stat-value (e.g. "—" → "42")
      if (m.type === 'characterData' && m.target.parentElement?.classList.contains('stat-value')) {
        animatedEls.delete(m.target.parentElement);
        animateStatValue(m.target.parentElement);
      }
    }
  });
  obs.observe(document.body, { childList: true, subtree: true, characterData: true });
}

const App = {
  /**
   * Call at top of every protected page.
   * @param {string} pageTitle        - page title for the header
   * @param {string|string[]|null} requiredRole - role(s) allowed; null = any logged-in user
   * @param {string} extraHeaderHTML  - optional extra buttons in top header
   */
  init(pageTitle, requiredRole = null, extraHeaderHTML = '') {
    if (!Session.isLoggedIn()) {
      window.location.href = 'login.html';
      return false;
    }
    const role = Session.getRole();

    if (requiredRole) {
      // Support single role string OR array of roles
      const allowed = Array.isArray(requiredRole) ? requiredRole : [requiredRole];
      if (!allowed.includes(role)) {
        const homes = {
          STUDENT:   'dashboard.html',
          TEACHER:   'teacher-dashboard.html',
          ADMIN:     'admin-dashboard.html',
          DEVELOPER: 'developer-dashboard.html',   // ← DEVELOPER has its own home
        };
        window.location.href = homes[role] || 'dashboard.html';
        return false;
      }
    }

    renderSidebar();
    renderTopHeader(pageTitle, extraHeaderHTML);

    if (!document.getElementById('toast-container')) {
      const tc = document.createElement('div');
      tc.id = 'toast-container';
      document.body.appendChild(tc);
    }
    installInteractionEnhancements();
    // Start the SPA router on first init so subsequent navigations
    // don't cause full page reloads.
    if (typeof Router !== 'undefined') Router.install();
    return true;
  },

  async logout() {
    try { await API.auth.logout(); } catch {}
    Session.clear();
    window.location.href = 'login.html';
  }
};

// ─────────────────────────────────────────────
// File Viewer — universal preview modal
// ─────────────────────────────────────────────
const FileViewer = (() => {
  const BACKEND = window._ENV?.BACKEND ?? 'http://localhost:8080';
  const IMG_EXT  = /\.(png|jpe?g|gif|webp|svg|bmp|ico)$/i;
  const PDF_EXT  = /\.pdf$/i;
  const VIDEO_EXT= /\.(mp4|webm|ogg|mov)$/i;
  const AUDIO_EXT= /\.(mp3|wav|ogg|aac|flac|m4a)$/i;

  function fullUrl(url) {
    if (!url) return '';
    return url.startsWith('http') ? url : BACKEND + url;
  }

  function iconFor(url) {
    if (PDF_EXT.test(url))   return '📄';
    if (IMG_EXT.test(url))   return '🖼️';
    if (VIDEO_EXT.test(url)) return '🎬';
    if (AUDIO_EXT.test(url)) return '🎵';
    return '📎';
  }

  function buildOverlay() {
    if (document.getElementById('file-viewer-overlay')) return;
    const el = document.createElement('div');
    el.id = 'file-viewer-overlay';
    el.innerHTML = `
      <div id="file-viewer-bar">
        <span id="file-viewer-title"></span>
        <a id="fv-download-btn" download>⬇ Download</a>
        <button id="fv-close-btn" title="Close (Esc)">✕</button>
      </div>
      <div id="file-viewer-body"></div>
    `;
    document.body.appendChild(el);
    document.getElementById('fv-close-btn').addEventListener('click', close);
    el.addEventListener('click', (e) => { if (e.target === el) close(); });
    document.addEventListener('keydown', (e) => { if (e.key === 'Escape') close(); });
  }

  function open(url, name) {
    buildOverlay();
    const furl = fullUrl(url);
    const fname = name || url.split('/').pop() || 'File';

    document.getElementById('file-viewer-title').textContent = iconFor(furl) + '  ' + fname;
    const dlBtn = document.getElementById('fv-download-btn');
    dlBtn.href = furl;
    dlBtn.download = fname;

    const body = document.getElementById('file-viewer-body');
    body.innerHTML = '';

    if (PDF_EXT.test(furl)) {
      const iframe = document.createElement('iframe');
      iframe.src = furl;
      iframe.title = fname;
      body.appendChild(iframe);
    } else if (IMG_EXT.test(furl)) {
      const img = document.createElement('img');
      img.src = furl;
      img.alt = fname;
      body.appendChild(img);
    } else if (VIDEO_EXT.test(furl)) {
      const video = document.createElement('video');
      video.src = furl;
      video.controls = true;
      video.autoplay = false;
      body.appendChild(video);
    } else if (AUDIO_EXT.test(furl)) {
      const audio = document.createElement('audio');
      audio.src = furl;
      audio.controls = true;
      body.appendChild(audio);
    } else {
      body.innerHTML = `
        <div class="fv-unsupported">
          <div class="fv-unsupported-icon">📎</div>
          <h3>${Utils.esc(fname)}</h3>
          <p>This file type cannot be previewed in the browser.</p>
          <a href="${furl}" download="${Utils.esc(fname)}"
             style="margin-top:8px;padding:10px 24px;background:var(--primary,#3d5a80);color:#fff;border-radius:8px;font-weight:600;text-decoration:none;">
            ⬇ Download File
          </a>
        </div>`;
    }

    document.getElementById('file-viewer-overlay').classList.add('open');
    document.body.style.overflow = 'hidden';
  }

  function close() {
    const overlay = document.getElementById('file-viewer-overlay');
    if (!overlay) return;
    overlay.classList.remove('open');
    document.body.style.overflow = '';
    // Stop any playing media
    overlay.querySelectorAll('video,audio').forEach(m => { m.pause(); m.src = ''; });
  }

  return { open, close, fullUrl };
})();

// ────────────────────────────────────────────────────────────────────────────
// Global modal helpers
// Auto-injects a close-X into every .modal that doesn't already have one, and
// closes modals on backdrop click OR ESC key. Runs once on DOMContentLoaded
// and again whenever new modals are inserted (we re-scan when one opens).
// ────────────────────────────────────────────────────────────────────────────
(function () {
  function closeOverlay(overlay) {
    if (!overlay) return;
    overlay.classList.remove('open');
    document.body.style.overflow = '';
  }

  function enhanceModal(overlay) {
    if (!overlay || overlay._uvEnhanced) return;
    overlay._uvEnhanced = true;

    // 1) Backdrop click — close only if the actual overlay was clicked, not its children
    overlay.addEventListener('click', (e) => {
      if (e.target === overlay) closeOverlay(overlay);
    });

    // 2) Inject a close-X button if the modal doesn't have one
    const panel = overlay.querySelector('.modal');
    if (panel && !panel.querySelector('.modal-close')) {
      const btn = document.createElement('button');
      btn.className = 'modal-close';
      btn.setAttribute('aria-label', 'Close');
      btn.setAttribute('title', 'Close');
      btn.type = 'button';
      btn.innerHTML = '✕';
      btn.addEventListener('click', (e) => {
        e.stopPropagation();
        closeOverlay(overlay);
      });
      panel.prepend(btn);
    }
  }

  function enhanceAllModals() {
    document.querySelectorAll('.modal-overlay').forEach(enhanceModal);
  }

  // Run after DOM ready
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', enhanceAllModals);
  } else {
    enhanceAllModals();
  }

  // 3) ESC closes any currently-open modal (handles multiple modals: closes top one)
  document.addEventListener('keydown', (e) => {
    if (e.key !== 'Escape') return;
    const openModals = document.querySelectorAll('.modal-overlay.open');
    if (openModals.length === 0) return;
    // Close the last-opened (topmost) one
    closeOverlay(openModals[openModals.length - 1]);
  });

  // 4) Re-scan whenever new modals are dynamically inserted (e.g. SPA-style)
  const observer = new MutationObserver((mutations) => {
    for (const m of mutations) {
      m.addedNodes.forEach((node) => {
        if (node.nodeType !== 1) return;
        if (node.classList && node.classList.contains('modal-overlay')) {
          enhanceModal(node);
        }
        // Also scan descendants
        if (node.querySelectorAll) {
          node.querySelectorAll('.modal-overlay').forEach(enhanceModal);
        }
      });
    }
  });
  observer.observe(document.body, { childList: true, subtree: true });

  // Public helper anyone can call
  window.UV = window.UV || {};
  window.UV.closeModal = closeOverlay;
})();

// ─────────────────────────────────────────────
// SPA Router — intercepts internal <a> clicks and
// swaps page content without a full browser reload.
// The sidebar, header, and session stay alive.
// ─────────────────────────────────────────────
const Router = (() => {
  // These pages must always do a hard navigation (they have their own layout).
  const HARD_NAV = new Set([
    'login.html', 'forgot-password.html', 'reset-password.html'
  ]);

  let _busy = false;

  // ── helpers ──────────────────────────────────
  function pageBasename(href) {
    try { return new URL(href, location.href).pathname.split('/').pop(); }
    catch { return ''; }
  }

  function isInterceptable(href) {
    if (!href) return false;
    if (href.startsWith('#') || href.startsWith('javascript:')) return false;
    try {
      const u = new URL(href, location.href);
      return u.origin === location.origin && u.pathname.endsWith('.html');
    } catch { return false; }
  }

  // ── page-scoped <style> swap ──────────────────
  function clearPageStyles() {
    document.querySelectorAll('style[data-spa]').forEach(el => el.remove());
  }
  function applyPageStyles(doc) {
    doc.querySelectorAll('head > style').forEach(s => {
      const clone = s.cloneNode(true);
      clone.setAttribute('data-spa', '1');
      document.head.appendChild(clone);
    });
  }

  // ── run script text in global scope ──────────
  //
  // Page scripts are wrapped in their own function scope before execution.
  //
  // Why: the FIRST time a page loads (hard reload / direct URL), the
  // browser parses the page's inline <script> as a normal global script,
  // and its `let`/`const` declarations land in the global LEXICAL scope.
  // When the user later SPA-navigates back to that page, this function
  // injects a new <script> with the same code — and the browser throws
  // `SyntaxError: Identifier 'X' has already been declared` for every
  // top-level `let`/`const` from the original load. The script aborts
  // BEFORE its data loader runs, leaving the page on its skeletons.
  //
  // A simple `let`→`var` rewrite (what we tried earlier) doesn't help
  // here: the ORIGINAL hard load is still raw `let`/`const`, so the
  // lexical bindings are already in place when the rewritten script
  // tries to declare them with `var` — which is also a conflict.
  //
  // The robust answer is to run the page script in its own function
  // scope. The trade-off is that top-level `function foo()` declarations
  // are no longer globally reachable from inline `onclick="foo()"`
  // attributes. We work around that by parsing top-level function names
  // out of the source and tacking `window.foo = foo;` lines onto the
  // end of the wrapped script — keeping markup-driven handlers working
  // without asking every page author to do it by hand.
  function execGlobal(code) {
    const exports = collectTopLevelFunctions(code);
    // Export tail runs INSIDE the IIFE so window.X is set synchronously
    // before any onclick= handler fires, even when init() is async.
    const exportTail = exports
      .map(name => `try{window[${JSON.stringify(name)}]=${name};}catch(_){}`)
      .join('');
    // Provide a fresh AbortController pages can use to cancel in-flight
    // requests when the user navigates away (checked via window._pageAbort).
    const wrapped = '(function(){'
      + 'window._pageAbort=new AbortController();'
      + code + '\n;'
      + exportTail
      + '})();';
    const s = document.createElement('script');
    s.textContent = wrapped;
    document.body.appendChild(s);
    s.remove();
  }

  // Pull out names of top-level `function foo(...)` and
  // `async function foo(...)` declarations so we can attach them to
  // window after running the script. Anything that's not at depth 0 is
  // already scoped to a function or block and irrelevant.
  function collectTopLevelFunctions(src) {
    const names = [];
    let i = 0;
    const n = src.length;
    let depth = 0;
    while (i < n) {
      const c = src[i];
      // Line comment
      if (c === '/' && src[i+1] === '/') {
        const nl = src.indexOf('\n', i);
        i = nl === -1 ? n : nl;
        continue;
      }
      // Block comment
      if (c === '/' && src[i+1] === '*') {
        const close = src.indexOf('*/', i + 2);
        i = close === -1 ? n : close + 2;
        continue;
      }
      // String / template
      if (c === '"' || c === "'" || c === '`') {
        const q = c; i++;
        while (i < n) {
          const ch = src[i++];
          if (ch === '\\' && i < n) { i++; continue; }
          if (ch === q) break;
        }
        continue;
      }
      if (c === '{' || c === '(' || c === '[') { depth++; i++; continue; }
      if (c === '}' || c === ')' || c === ']') { depth--; i++; continue; }

      // Match top-level "function NAME" or "async function NAME"
      if (depth === 0) {
        const slice = src.substr(i, 32);
        // Skip leading whitespace/newlines already absorbed by the outer loop
        const m = slice.match(/^(?:async\s+)?function\s+([A-Za-z_$][\w$]*)/);
        const before = i === 0 ? ' ' : src[i - 1];
        const isIdentChar = ch => /[A-Za-z0-9_$]/.test(ch || '');
        if (m && !isIdentChar(before)) {
          names.push(m[1]);
          i += m[0].length;
          continue;
        }
      }
      i++;
    }
    return names;
  }

  // ── cleanup anything the leaving page left behind ──
  function leavePage() {
    // Kill QR session ticker (teacher-qr-session.html)
    if (window._qrTimer) { clearInterval(window._qrTimer); window._qrTimer = null; }
    // Close global search panel if open
    try { GlobalSearch.close(); } catch (_) {}
    // Close any open notification panel
    const notifPanel = document.getElementById('notif-panel');
    if (notifPanel) { notifPanel.remove(); window._notifOpen = false; }
    // Remove any floating ms-panel dropdowns left in <body> by the multiselect widget
    document.querySelectorAll('body > .ms-panel').forEach(p => p.remove());
    // Cancel any pending page-level async work via AbortController
    if (window._pageAbort) { window._pageAbort.abort(); window._pageAbort = null; }
    // Remove scroll elevation from top header so new page starts clean
    document.getElementById('top-header')?.classList.remove('scrolled');
  }

  // ── progress bar ─────────────────────────────
  function showBar() {
    let bar = document.getElementById('spa-bar');
    if (!bar) {
      bar = document.createElement('div');
      bar.id = 'spa-bar';
      bar.style.cssText =
        'position:fixed;top:0;left:0;height:3px;width:0;z-index:99999;' +
        'background:var(--primary,#761C39);transition:width .25s ease,opacity .3s ease;pointer-events:none;';
      document.body.appendChild(bar);
    }
    bar.style.opacity = '1';
    requestAnimationFrame(() => { bar.style.width = '45%'; });
    return bar;
  }
  function advanceBar(bar) { bar.style.width = '85%'; }
  function finishBar(bar) {
    bar.style.width = '100%';
    setTimeout(() => { bar.style.opacity = '0'; setTimeout(() => { bar.style.width = '0'; }, 300); }, 150);
  }

  // ── core navigation ───────────────────────────
  async function navigate(href, pushState = true) {
    if (_busy) return;
    const page = pageBasename(href);

    // Hard-navigate for auth pages
    if (HARD_NAV.has(page)) { window.location.href = href; return; }

    // If already on this page, just scroll to top — don't re-fetch and re-run
    const currentPage = pageBasename(location.href);
    if (page === currentPage && pushState) {
      document.getElementById('page-body')?.scrollTo({ top: 0, behavior: 'smooth' });
      return;
    }

    _busy = true;
    const bar = showBar();

    try {
      const res = await fetch(href, { cache: 'no-cache' });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const html = await res.text();
      const doc  = new DOMParser().parseFromString(html, 'text/html');

      advanceBar(bar);
      leavePage();

      // 1. Swap page body content (holds both the page UI and its modals).
      //    Several pages declared the wrapper with `class="page-body"`
      //    only — no `id` — which used to make this lookup return null
      //    and the whole SPA nav fell back to a hard reload, looking to
      //    the user like an infinite loop. Try the id first (faster +
      //    unambiguous), then fall back to the first .page-body element.
      //
      //    NB: page-specific modals MUST live inside .page-body. If a
      //    modal is declared as a body-level sibling of <main>, it
      //    won't be swapped during navigation and the inline script
      //    will null-deref when it tries to wire up the modal's
      //    elements.
      const newBody = doc.getElementById('page-body')
                    || doc.querySelector('.page-body');
      const curBody = document.getElementById('page-body')
                    || document.querySelector('.page-body');
      if (!newBody || !curBody) throw new Error('page-body missing');

      // 1a. Scroll to top BEFORE swapping content so there's no visible jump
      curBody.scrollTop = 0;
      window.scrollTo(0, 0);

      curBody.innerHTML = newBody.innerHTML;

      // 2. Swap page-scoped <style> blocks
      clearPageStyles();
      applyPageStyles(doc);

      // 3. Document title + history
      document.title = doc.title;
      if (pushState) history.pushState({ href }, doc.title, href);

      // 4. Reset one-time flags so App.init re-installs its enhancements
      window.__uvInteractionsInstalled = false;

      // 6. Execute the page-specific inline script (always the last <script> without src)
      const inlineScripts = [...doc.body.querySelectorAll('script:not([src])')];
      if (inlineScripts.length) {
        execGlobal(inlineScripts[inlineScripts.length - 1].textContent);
      }

      finishBar(bar);

    } catch (_err) {
      console.warn('[Router] Navigation error, falling back to hard nav:', _err);
      finishBar(bar);
      window.location.href = href;
    } finally {
      // Always unblock — even if execGlobal or the page script threw
      _busy = false;
    }
  }

  // ── install once ──────────────────────────────
  function install() {
    if (window.__routerInstalled) return;
    window.__routerInstalled = true;

    // Intercept clicks on internal HTML links
    document.addEventListener('click', (e) => {
      // Respect Ctrl/Cmd/Shift-click (open in new tab, etc.)
      if (e.ctrlKey || e.metaKey || e.shiftKey || e.button !== 0) return;
      const a = e.target.closest('a[href]');
      if (!a) return;
      const href = a.getAttribute('href');
      if (!isInterceptable(href)) return;
      e.preventDefault();
      navigate(href);
    });

    // Handle browser back / forward buttons
    window.addEventListener('popstate', (e) => {
      const href = (e.state && e.state.href) ||
                   location.pathname.split('/').pop() ||
                   'dashboard.html';
      navigate(href, false);
    });

    // Stamp the current page into history so back-button has an entry
    history.replaceState(
      { href: pageBasename(location.href) || location.pathname.split('/').pop() },
      document.title,
      location.href
    );
  }

  return { install, navigate };
})();