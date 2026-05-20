/**
 * UniVerse API Service Layer
 * USE_MOCK = false — connected to real backend.
 */

const API_BASE = (window._ENV?.BACKEND ?? 'http://localhost:8080') + '/api';

// ─────────────────────────────────────────────
// HTTP helpers
// ─────────────────────────────────────────────
async function _fetch(method, path, body = null) {
  const session = Session.get();
  const opts = {
    method,
    headers: {
      'Content-Type': 'application/json',
      ...(session?.token ? { Authorization: `Bearer ${session.token}` } : {})
    }
  };
  if (body) opts.body = JSON.stringify(body);
  const res = await fetch(API_BASE + path, opts);

  if (res.status === 401) {
    // Don't redirect if we're already on the login page (prevents reload loop during login)
    const onLoginPage = window.location.pathname.endsWith('login.html') ||
                        window.location.pathname === '/' ||
                        window.location.href.includes('login.html');
    if (!onLoginPage) {
      Session.clear();
      window.location.href = 'login.html';
      return;
    }
    throw new Error('Invalid credentials');
  }

  if (!res.ok) {
    let errMsg = `HTTP ${res.status}`;
    let body   = null;
    try {
      body = await res.json();
      errMsg = body.error || body.message
            || (Array.isArray(body.errors) ? body.errors.join(', ') : null) || errMsg;
    } catch {}
    const err = new Error(errMsg);
    // Make the structured response available to callers that want richer
    // handling (e.g. the QR-expired modal reads err.code and err.body).
    // Existing callers that only use err.message keep working unchanged.
    err.status = res.status;
    err.body   = body;
    err.code   = body && body.code ? body.code : null;
    throw err;
  }
  const text = await res.text();
  return text ? JSON.parse(text) : {};
}

const _get  = (p)    => _fetch('GET',    p);
const _post = (p, b) => _fetch('POST',   p, b);
const _put  = (p, b) => _fetch('PUT',    p, b);
const _del  = (p)    => _fetch('DELETE', p);

/**
 * Multipart upload with optional progress reporting. Uses XMLHttpRequest
 * because fetch() cannot report upload progress in any cross-browser way —
 * its ReadableStream upload-progress is Chromium-only and behind flags.
 *
 * onProgress, when provided, gets called with a number in [0, 1] as bytes
 * are sent. We always pass 1 right before resolve so the UI can flip from
 * "uploading" to "processing" cleanly even if the final progress event
 * never fires (some browsers skip the final 100% event).
 *
 * Errors map to:
 *   - network failure → throws "Network error"
 *   - 401 → clears session and redirects to login (matches _fetch behaviour)
 *   - 413 → throws the server's message (Spring's MaxUploadSize handler)
 *   - other 4xx/5xx → throws the JSON {error} message if present
 */
function _multipart(method, path, formData, onProgress = null) {
  const session = Session.get();
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open(method, API_BASE + path, true);
    if (session?.token) xhr.setRequestHeader('Authorization', `Bearer ${session.token}`);

    // Note: do NOT set Content-Type — the browser inserts the proper
    // multipart boundary when we pass a FormData as the body.

    if (onProgress && xhr.upload) {
      xhr.upload.onprogress = e => {
        if (e.lengthComputable && e.total > 0) {
          // Cap at 0.99 so we don't show "100%" while the server is still
          // processing — the resolve handler bumps it to 1 on success.
          onProgress(Math.min(0.99, e.loaded / e.total));
        }
      };
    }

    xhr.onload = () => {
      if (xhr.status === 401) {
        Session.clear();
        window.location.href = 'login.html';
        return;
      }
      if (xhr.status >= 200 && xhr.status < 300) {
        if (onProgress) onProgress(1);
        try {
          resolve(xhr.responseText ? JSON.parse(xhr.responseText) : {});
        } catch {
          resolve({});
        }
        return;
      }
      // Try to extract the server-supplied {error: "..."} message.
      let msg = `HTTP ${xhr.status}`;
      try {
        const body = JSON.parse(xhr.responseText);
        msg = body.error || body.message || msg;
      } catch {}
      reject(new Error(msg));
    };

    xhr.onerror = () => reject(new Error('Network error'));
    xhr.onabort = () => reject(new Error('Upload cancelled'));

    xhr.send(formData);
  });
}

// ─────────────────────────────────────────────
// API Surface
// ─────────────────────────────────────────────
const API = {

  auth: {
    login: (username, password) => _post('/auth/login', { username, password }),
    verifyStudentId: (pendingToken, studentIdNumber) =>
      _post('/auth/verify-student-id', { pendingToken, studentIdNumber }),
    logout: () => _post('/auth/logout'),
    // Self-serve reset request. studentIdNumber is required for STUDENT users,
    // ignored for everyone else.
    resetPassword: (email, studentIdNumber = null) =>
      _post('/auth/reset-password',
        studentIdNumber
          ? { email, student_id_number: studentIdNumber }
          : { email }),
    // Step 1 of the two-step UI: ask the backend whether the account exists
    // and whether it needs a student ID before sending the link.
    lookupForReset: (email) =>
      _post('/auth/reset-password/lookup', { email }),
    // Confirm a reset. email is always required; studentIdNumber required for STUDENT users.
    confirmResetPassword: (token, newPassword, email, studentIdNumber = null) =>
      _post('/auth/reset-password/confirm',
        studentIdNumber
          ? { token, new_password: newPassword, email, student_id_number: studentIdNumber }
          : { token, new_password: newPassword, email }),
  },

  // ── STUDENT ────────────────────────────────────────────────
  student: {
    getProfile: () => _get('/student/profile'),
    updateProfile: (data) => _put('/student/profile', data),
    getDashboard: () => _get('/student/dashboard'),
  },

  // ── GRADES ─────────────────────────────────────────────────
  grades: {
    getMy: (yearId = null) => {
      const uid = Session.get()?.user?.user_id;
      if (!uid) return Promise.reject(new Error('Not logged in'));
      const qs = yearId ? `?year_id=${yearId}` : '';
      return _get(`/grades/student/${uid}${qs}`);
    },
    getDetail: (moduleId) => {
      const uid = Session.get()?.user?.user_id;
      if (!uid) return Promise.reject(new Error('Not logged in'));
      return _get(`/grades/student/${uid}`).then(grades =>
        grades.find(g => (g.moduleId ?? g.module_id) === moduleId) || grades[0]
      );
    },
    upsert: (data) => _post('/grades', data),
    /**
     * Fetch every grade row for a module. Pass {@code semester} (1 or 2) to
     * filter; omit it to get every semester back. The cohort-average and
     * resit threshold are still computed against the full peer group on the
     * server, so filtering by semester doesn't skew the badge.
     */
    getModuleGrades: (moduleId, semester) => {
      const qs = (semester !== null && semester !== undefined && semester !== '')
        ? `?semester=${encodeURIComponent(semester)}`
        : '';
      return _get(`/grades/module/${moduleId}${qs}`);
    },
    delete: (gradeId, reason = null) => {
      const qs = reason ? `?reason=${encodeURIComponent(reason)}` : '';
      return _del(`/grades/${gradeId}${qs}`);
    },
    restore: (gradeId, reason = null) => _post(`/grades/${gradeId}/restore`, { reason }),
    /** Audit log for one grade. Admin-only. */
    getHistory: (gradeId) => _get(`/grades/${gradeId}/history`),
    /** Audit log for all grades in a module. Admin-only. */
    getModuleHistory: (moduleId) => _get(`/grades/module/${moduleId}/history`),
    /** Audit log for all of a student's grades. Admin-only. */
    getStudentHistory: (studentId) => _get(`/grades/student/${studentId}/history`),
    /** Caller's own grade history. Optional gradeId narrows to one grade. */
    getMyHistory: (gradeId = null) => {
      const qs = gradeId != null ? `?grade_id=${gradeId}` : '';
      return _get(`/grades/my/history${qs}`);
    },
    /** System-wide most-recent grade changes. Admin-only. */
    getRecentHistory: (limit = 50) => _get(`/grades/history/recent?limit=${limit}`),
    /** Suggested CA based on graded assignments in the module. */
    suggestCa: (studentId, moduleId) =>
      _get(`/grades/suggest-ca?student_id=${studentId}&module_id=${moduleId}`),
  },

  // ── TIMETABLE ──────────────────────────────────────────────
  timetable: {
    getMy: () => _get('/timetable'),
    getTeacher: () => _get('/timetable/teacher'),
    create: (data) => _post('/timetable', data),
    delete: (slotId) => _del(`/timetable/${slotId}`),
    /** Pre-submit conflict check. Returns { conflicts:[…], ok:boolean }. */
    checkConflict: (data) => _post('/timetable/check-conflict', data),
  },

  // ── OFFICE HOURS ───────────────────────────────────────────
  // Teachers manage their own; everyone else can read any teacher's
  // hours. The timetable page uses these to surface when students
  // can drop in to see their lecturers.
  officeHours: {
    /** Caller's own hours (teacher only). */
    listMine:        ()                  => _get('/office-hours/me'),
    /** Any teacher's hours, by user id. */
    listForTeacher:  (teacherId)         => _get(`/office-hours/teacher/${teacherId}`),
    create: (data)            => _post('/office-hours', data),
    update: (id, data)        => _put(`/office-hours/${id}`, data),
    delete: (id)              => _del(`/office-hours/${id}`),
  },

  // ── ATTENDANCE ─────────────────────────────────────────────
  attendance: {
    getMy: () => _get('/sessions/my-attendance'),
    markSession: (sessionId, studentIds, presentIds) =>
      _post(`/sessions/${sessionId}/attendance`, { student_ids: studentIds, present_ids: presentIds }),
    generateQR: (slotId) => _post(`/sessions/${slotId}/qr`),
    scanQR: (token) => _fetch('POST', `/sessions/attend?qrToken=${encodeURIComponent(token)}`),
    getSessionAttendance: (sessionId) => _get(`/sessions/${sessionId}/attendance`),

    /** Force a student to PRESENT for a (possibly past) session. */
    recoverPresence: (sessionId, studentId) =>
      _post(`/sessions/${sessionId}/recover`, { student_id: studentId }),

    /** Admin attendance log. All filters optional. */
    getAdminLog: ({ from = '', to = '', status = '', module_id = '', group_id = '' } = {}) => {
      const params = new URLSearchParams();
      if (from)      params.set('from', from);
      if (to)        params.set('to', to);
      if (status)    params.set('status', status);
      if (module_id) params.set('module_id', module_id);
      if (group_id)  params.set('group_id', group_id);
      const qs = params.toString();
      return _get('/sessions/admin/log' + (qs ? `?${qs}` : ''));
    },
  },
  
  // ── JUSTIFICATIONS ─────────────────────────────────────────
  justifications: {
    /** Student: submit a justification for an ABSENT attendance row. */
    submit: (attendanceId, reason, file, onProgress = null) => {
      const fd = new FormData();
      fd.append('reason', reason);
      fd.append('file', file);
      return _multipart('POST', `/justifications/${attendanceId}`, fd, onProgress);
    },
    /** Admin: list everything awaiting review. */
    listPending: () => _get('/justifications/pending'),
    /** Admin: approve (true) or reject (false), with optional note. */
    review: (attendanceId, approve, note = '') =>
      _post(`/justifications/${attendanceId}/review`, { approve, note }),
  },
  // ── SETTINGS ───────────────────────────────────────────────
  settings: {
    getPreferences:    ()      => _get('/settings/preferences'),
    updatePreferences: (prefs) => _fetch('PUT', '/settings/preferences', prefs),
    updateProfile:     (full_name, email) =>
      _fetch('PUT', '/settings/profile', { full_name, email }),
    changePassword: (current_password, new_password) =>
      _post('/settings/change-password', { current_password, new_password }),
  },

  // ── COURSE RESOURCES ───────────────────────────────────────
  resources: {
    getForModule: (moduleId) => _get(`/resources?module_id=${moduleId}`),
    /**
     * Caller passes a fully-built FormData (existing call site builds it
     * with module_id + file + visibility flag), plus an optional progress
     * callback. We route through _multipart so this endpoint shares the
     * same auth + 401 + error semantics as every other upload.
     */
    upload: (formData, onProgress = null) =>
      _multipart('POST', '/resources', formData, onProgress),
    delete: (resourceId) => _del(`/resources/${resourceId}`),
  },

  // ── ANNOUNCEMENTS ──────────────────────────────────────────
  announcements: {
    getAll: () => _get('/announcements'),
    create: (data) => _post('/announcements', data),
    /**
     * Create an announcement with an attached image. Server must accept
     * multipart/form-data at POST /announcements with optional `image` part.
     * Falls back gracefully when the backend doesn't support images yet:
     * the toast in the caller still shows whatever error comes back.
     */
    createWithImage: (data, imageFile, onProgress) => {
      const fd = new FormData();
      Object.entries(data || {}).forEach(([k, v]) => {
        if (v !== null && v !== undefined) fd.append(k, typeof v === 'boolean' ? String(v) : v);
      });
      if (imageFile) fd.append('image', imageFile);
      return _multipart('POST', '/announcements', fd, onProgress);
    },
    update: (id, data) => _put(`/announcements/${id}`, data),
    delete: (id) => _del(`/announcements/${id}`),
    markRead: (announcementId) => _post(`/announcements/${announcementId}/read`),
    audienceOptions: () => _get('/announcements/audience-options'),
  },

  // ── GLOBAL SEARCH ──────────────────────────────────────────
  search: {
    /** Returns { courses, announcements, discussions, users, clubs }. */
    global: (q) => _get(`/search?q=${encodeURIComponent(q || '')}`),
  },

  // ── CLUBS ──────────────────────────────────────────────────
  clubs: {
    list:    ()       => _get('/clubs'),
    detail:  (id)     => _get(`/clubs/${id}`),
    mine:    ()       => _get('/clubs/my'),
    join:    (id)     => _post(`/clubs/${id}/join`),
    leave:   (id)     => _del(`/clubs/${id}/join`),
    // Admin only.
    create:  (data)   => _post('/clubs', data),
    update:  (id, d)  => _put(`/clubs/${id}`, d),
    delete:  (id)     => _del(`/clubs/${id}`),
  },

  // ── NOTIFICATIONS ──────────────────────────────────────────
  notifications: {
    getMy: () => _get('/notifications'),
    markRead: (notifId) => _put(`/notifications/${notifId}/read`),
    markAllRead: () => _post('/notifications/read-all'),
  },

  // ── MESSAGES / CHAT ────────────────────────────────────────
  messages: {
    getChannels: () => _get('/messages/channels'),
    getMessages: (channelId) => _get(`/messages/channel/${channelId}`),
    send: (channelId, content) => _post(`/messages/channel/${channelId}`, { content }),
    /** Send with optional file attachment. Either content or file must be set. */
    sendWithAttachment: (channelId, { content = '', file = null, onProgress = null } = {}) => {
      const fd = new FormData();
      if (content) fd.append('content', content);
      if (file)    fd.append('file', file);
      return _multipart('POST', `/messages/channel/${channelId}/attachment`, fd, onProgress);
    },
    edit: (messageId, content) => _put(`/messages/${messageId}`, { content }),
    delete: (messageId) => _del(`/messages/${messageId}`),
    createChannel: (userId) => _post('/messages/channels', { user_id: userId }),
    /** Mark every message in a channel as read by the current user. */
    markChannelRead: (channelId) => _post(`/messages/channel/${channelId}/read`),
    /** Mute / unmute a channel — stops or resumes new-message notifications. */
    muteChannel:   (channelId) => _post(`/messages/channel/${channelId}/mute`),
    unmuteChannel: (channelId) => _del (`/messages/channel/${channelId}/mute`),
  },

  // ── USER DIRECTORY ─────────────────────────────────────────
  // Public, lightweight user lookup — accessible to ANY authenticated user
  // (students, teachers, admins). Backed by /api/users (NOT /api/admin/users,
  // which is admin-only and exposes private fields).
  users: {
    /** Search by name/username/email, optionally filtered by role. Empty q = browse mode. */
    search: (q = '', role = '') => {
      const params = new URLSearchParams();
      if (q)    params.set('q', q);
      if (role) params.set('role', role);
      const qs = params.toString();
      return _get('/users/search' + (qs ? `?${qs}` : ''));
    },
    /** Public profile of a single user (basic identity + role-specific block). */
    getProfile: (userId) => _get(`/users/${userId}`),
  },

  // ── ASSIGNMENTS ────────────────────────────────────────────
  // Multipart for create/submit (file uploads). Grading uses JSON.
  assignments: {
    list: () => _get('/assignments'),
    get:  (id) => _get(`/assignments/${id}`),

    create: ({ module_id, group_id = null, title, description, due_at,
               max_points = 20, allow_late = true, file = null,
               onProgress = null } = {}) => {
      const fd = new FormData();
      fd.append('module_id', module_id);
      if (group_id) fd.append('group_id', group_id);
      fd.append('title', title);
      fd.append('description', description);
      // Backend wants ISO date-time. <input type="datetime-local"> already gives us that
      // but without seconds/timezone — append :00 if missing.
      let due = String(due_at);
      if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(due)) due = due + ':00';
      fd.append('due_at', due);
      fd.append('max_points', String(max_points));
      fd.append('allow_late', String(!!allow_late));
      if (file) fd.append('file', file);
      return _multipart('POST', '/assignments', fd, onProgress);
    },

    delete: (id) => _del(`/assignments/${id}`),

    submit: (id, { comment = '', file, onProgress = null }) => {
      const fd = new FormData();
      if (comment) fd.append('comment', comment);
      fd.append('file', file);
      return _multipart('POST', `/assignments/${id}/submit`, fd, onProgress);
    },

    grade: (submissionId, { grade, feedback = '' } = {}) =>
      _post(`/assignments/submissions/${submissionId}/grade`, { grade, feedback }),

    /** Ungraded submissions across all of this teacher's assignments. */
    gradingQueue: () => _get('/assignments/grading-queue'),
  },

  // ── DISCUSSIONS / Q&A ──────────────────────────────────────
  // Multipart endpoints are called with raw fetch because _fetch() always
  // sets a JSON Content-Type — wrong for FormData uploads.
  discussions: {
    getTags: () => _get('/discussions/tags'),
    list: (tag = '', q = '') => {
      const params = new URLSearchParams();
      if (tag) params.set('tag', tag);
      if (q)   params.set('q', q);
      const qs = params.toString();
      return _get('/discussions' + (qs ? `?${qs}` : ''));
    },
    get: (threadId) => _get(`/discussions/${threadId}`),

    /** Create a thread. {title, body, tag, file?, onProgress?} */
    create: (data) => {
      const fd = new FormData();
      fd.append('title', data.title);
      fd.append('body',  data.body);
      fd.append('tag',   data.tag);
      if (data.file) fd.append('file', data.file);
      return _multipart('POST', '/discussions', fd, data.onProgress || null);
    },

    /** Reply to a thread. content and/or file. */
    reply: (threadId, { content = '', file = null, onProgress = null } = {}) => {
      const fd = new FormData();
      if (content) fd.append('content', content);
      if (file)    fd.append('file', file);
      return _multipart('POST', `/discussions/${threadId}/replies`, fd, onProgress);
    },

    deleteThread: (threadId) => _del(`/discussions/${threadId}`),
    deleteReply:  (replyId)  => _del(`/discussions/replies/${replyId}`),
    setResolved:  (threadId, resolved) => _post(`/discussions/${threadId}/resolve`, { resolved }),
    setBestAnswer: (threadId, replyId) => _post(`/discussions/${threadId}/best-answer`, { reply_id: replyId }),
    toggleLike:   (replyId)  => _post(`/discussions/replies/${replyId}/like`, {}),
    /** Mute / unmute a thread — stops or resumes new-reply notifications. */
    mute:         (threadId) => _post(`/discussions/${threadId}/mute`),
    unmute:       (threadId) => _del (`/discussions/${threadId}/mute`),
  },

  // ── TEACHER ────────────────────────────────────────────────
  teacher: {
    getModules: () => _get('/teacher/modules'),
    getDashboard: () => _get('/teacher/dashboard'),
    getProfile: () => _get('/teacher/profile'),
  },

  // ── ADMIN ──────────────────────────────────────────────────
  admin: {
    getStats: () => _get('/admin/stats'),
    getUsers: (role = '', search = '') => _get(`/admin/users?role=${role}&search=${encodeURIComponent(search)}`),
    createUser: (data) => _post('/admin/users', data),
    updateUser: (userId, data) => _put(`/admin/users/${userId}`, data),
    deleteUser: (userId) => _del(`/admin/users/${userId}`),

    /** Trigger a reset email for a user. Admin-initiated, no identity checks. */
    sendPasswordReset: (userId) => _post(`/admin/users/${userId}/send-password-reset`),

    getSpecialties: () => _get('/admin/specialties'),
    createSpecialty: (data) => _post('/admin/specialties', data),

    getSections: () => _get('/admin/sections'),
    createSection: (data) => _post('/admin/sections', data),

    // Groups (used by the user-creation form to build a "section → group" cascade)
    getGroups: (sectionId = null) =>
      _get('/admin/groups' + (sectionId ? `?section_id=${sectionId}` : '')),
    createGroup: (data) => _post('/admin/groups', data),
    deleteGroup: (groupId) => _del(`/admin/groups/${groupId}`),

    // Student profile management
    getStudentProfile:    (userId) => _get(`/admin/students/${userId}/profile`),
    updateStudentProfile: (userId, data) => _put(`/admin/students/${userId}/profile`, data),
    findStudentByIdNumber: (idNumber) =>
      _get(`/admin/students/by-id-number/${encodeURIComponent(idNumber)}`),

    // Teacher profile management + derived teaching-load view
    getTeacherProfile:    (userId) => _get(`/admin/teachers/${userId}/profile`),
    updateTeacherProfile: (userId, data) => _put(`/admin/teachers/${userId}/profile`, data),
    getTeachingLoad:      (userId) => _get(`/admin/teachers/${userId}/teaching-load`),

    getRooms: () => _get('/admin/rooms'),
    createRoom: (data) => _post('/admin/rooms', data),

    getModules: () => _get('/modules'),
    createModule: (data) => _post('/admin/modules', data),
    updateModule: (id, data) => _put(`/admin/modules/${id}`, data),
    deleteModule: (id) => _del(`/admin/modules/${id}`),

    // Curriculum mappings (module ↔ specialty ↔ semester)
    addCurriculumEntry: (moduleId, data) => _post(`/admin/modules/${moduleId}/curriculum`, data),
    deleteCurriculumEntry: (curriculumId) => _del(`/admin/curriculum/${curriculumId}`),

    // ── Module teacher assignments ──────────────────────────────
    getModuleTeachers:    (moduleId)         => _get(`/admin/modules/${moduleId}/module-teachers`),
    addModuleTeacher:     (moduleId, data)   => _post(`/admin/modules/${moduleId}/module-teachers`, data),
    removeModuleTeacher:  (moduleId, entryId)=> _del(`/admin/modules/${moduleId}/module-teachers/${entryId}`),

    // ── Enrol by specialty (replaces manual bulk-enrol) ─────────
    // body: { specialty_id, year_id? }
    enrollBySpecialty: (moduleId, data) => _post(`/admin/modules/${moduleId}/enroll-by-specialty`, data),

    getAuditLogs: (page = 0, size = 50) => _get(`/developer/audit-logs?page=${page}&size=${size}`),
    getModuleGrades: (moduleId) => _get(`/admin/grades/module/${moduleId}`),

    // ── Bulk operations ──────────────────────────────────────
    /** CSV user import. `file` is a File from <input type="file">. */
    importUsersCsv: (file, sendWelcomeEmails = true) => {
      const fd = new FormData();
      fd.append('file', file);
      fd.append('send_welcome_emails', sendWelcomeEmails ? 'true' : 'false');
      return _multipart('POST', '/admin/users/import-csv', fd);
    },
    /** Enroll many students into one module at once. */
    bulkEnroll: (moduleId, studentIds) =>
      _post(`/admin/modules/${moduleId}/bulk-enroll`, { student_ids: studentIds }),

    // ── PDF export audit log ─────────────────────────────────
    /** Tell the server "the client just generated a PDF for {kind}".
     *  Uses the universal endpoint so non-admin pages can call it too. */
    logExport: (tableExported, format = 'pdf') =>
      _post('/exports/log', { table_exported: tableExported, format }),
    listExports: (limit = 50) => _get(`/admin/exports?limit=${limit}`),

    // ── System backups ───────────────────────────────────────
    createBackup: () => _post('/admin/backups'),
    listBackups:  () => _get('/admin/backups'),

    // ── Grade submission requests ────────────────────────────
    getGradeSubmissions:    ()       => _get('/grade-submissions/admin'),
    createGradeSubmission:  (data)   => _post('/grade-submissions/admin', data),
    cancelGradeSubmission:  (id)     => _del(`/grade-submissions/admin/${id}`),
  },

  // ── COURSES / MODULES ──────────────────────────────────────
  // The same set of endpoints is referenced by some pages as `API.courses`
  // and by others as `API.modules`. We define it once and expose both
  // names so neither breaks.
  courses: {
    getAll: () => _get('/modules'),
    getMy: () => _get('/modules/my'),
    getDetail: (moduleId) => _get(`/modules/${moduleId}`),
    /** Returns the enrolled students for a module, with group_number and
     *  section_name. Used by teacher pages to filter by group and to power
     *  the QR-attendance manual-mark roster. */
    getStudents: (moduleId) => _get(`/modules/${moduleId}/students`),
    enroll: (moduleId) => _post('/enrollments', { module_id: moduleId }),
    drop: (moduleId) => _del(`/enrollments/${moduleId}`),
  },

  // ── EXPORTS ────────────────────────────────────────────────
  // Universal: any authenticated user can log a client-side PDF
  // export of their own data (transcript, attendance report, etc.).
  exports: {
    log: (tableExported, format = 'pdf') =>
      _post('/exports/log', { table_exported: tableExported, format }),
  },

  // ── DEVELOPER ──────────────────────────────────────────────
  developer: {
    getAuditLogs: (page = 0, size = 50) => _get(`/developer/audit-logs?page=${page}&size=${size}`),
    health: () => _get('/developer/health'),
    dbStats: () => _get('/developer/db-stats'),
  },
};

// `modules` is an alias for `courses` — historically some pages were written
// against API.modules.* (e.g. teacher-qr-session.html, grades-overview.html)
// while others use API.courses.*. We export the same object under both names
// so future code can pick whichever reads better without breaking either.
API.modules = API.courses;