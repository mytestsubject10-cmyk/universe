package com.university.backend.service;

import com.university.backend.entity.*;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class DiscussionService {

    /** File-upload whitelist. Same shape as ResourceController, photos + common docs. */
    private static final Set<String> ALLOWED_EXTS = Set.of(
        "pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "txt", "csv", "md",
        "png", "jpg", "jpeg", "gif", "webp", "zip"
    );
    private static final Set<String> ALLOWED_MIMES = Set.of(
        "application/pdf",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "text/plain", "text/csv", "text/markdown",
        "image/png", "image/jpeg", "image/gif", "image/webp",
        "application/zip", "application/x-zip-compressed"
    );
    private static final long MAX_FILE_BYTES = 25L * 1024 * 1024; // 25 MB

    /**
     * Permanent general-purpose tags always available regardless of modules.
     */
    private static final Set<String> GENERAL_TAGS = Set.of(
        "GENERAL", "EXAMS", "PROJECTS", "OTHER"
    );

    private final DiscussionThreadRepository threadRepo;
    private final DiscussionReplyRepository  replyRepo;
    private final DiscussionReplyLikeRepository likeRepo;
    private final UserRepository             userRepo;
    private final DiscussionThreadMuteRepository muteRepo;
    private final NotificationService        notificationService;
    private final ModuleRepository           moduleRepo;

    public DiscussionService(DiscussionThreadRepository threadRepo, DiscussionReplyRepository replyRepo, DiscussionReplyLikeRepository likeRepo, UserRepository userRepo, DiscussionThreadMuteRepository muteRepo, NotificationService notificationService, ModuleRepository moduleRepo) {
        this.threadRepo = threadRepo;
        this.replyRepo = replyRepo;
        this.likeRepo = likeRepo;
        this.userRepo = userRepo;
        this.muteRepo = muteRepo;
        this.notificationService = notificationService;
        this.moduleRepo = moduleRepo;
    }

    /**
     * Builds the current allowed-tag set: one entry per active module name
     * (uppercased) plus the permanent GENERAL_TAGS. Called at request-time so
     * newly-added modules are immediately available as tags.
     */
    private Set<String> buildAllowedTags() {
        Set<String> tags = new LinkedHashSet<>(GENERAL_TAGS);
        moduleRepo.findByIsDeletedFalse()
                  .stream()
                  .map(m -> m.getName().toUpperCase())
                  .forEach(tags::add);
        return tags;
    }


    // ─── Threads ────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listThreads(String tag, String q) {
        List<DiscussionThread> list = (tag != null && !tag.isBlank())
                ? threadRepo.findByTagAndDeletedFalseOrderByCreatedAtDesc(tag.toUpperCase())
                : threadRepo.findByDeletedFalseOrderByCreatedAtDesc();

        if (q != null && !q.isBlank()) {
            String needle = q.toLowerCase().trim();
            list = list.stream()
                    .filter(t -> (t.getTitle() != null && t.getTitle().toLowerCase().contains(needle))
                              || (t.getBody()  != null && t.getBody().toLowerCase().contains(needle)))
                    .collect(Collectors.toList());
        }

        return list.stream().map(t -> threadSummary(t)).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getThread(Integer threadId, Integer viewerId) {
        DiscussionThread t = threadRepo.findById(threadId)
                .orElseThrow(() -> new RuntimeException("Thread not found"));
        if (t.isDeleted()) throw new RuntimeException("Thread not found");

        List<DiscussionReply> replies =
                replyRepo.findByThreadThreadIdAndDeletedFalseOrderByCreatedAtAsc(threadId);

        // Bulk-fetch like counts and the viewer's liked-set in two queries
        // (instead of two-per-reply). Empty list short-circuits to skip both.
        Map<Integer, Long> countByReply = new HashMap<>();
        Set<Integer> likedByMe = new HashSet<>();
        if (!replies.isEmpty()) {
            List<Integer> ids = replies.stream().map(DiscussionReply::getReplyId).toList();
            for (Map<String, Object> row : likeRepo.countsByReplyIds(ids)) {
                countByReply.put((Integer) row.get("reply_id"), (Long) row.get("n"));
            }
            if (viewerId != null) {
                likedByMe.addAll(likeRepo.likedReplyIdsByUser(viewerId, ids));
            }
        }

        Integer bestId = t.getBestAnswerReplyId();
        Map<String, Object> r = threadSummary(t);
        r.put("body", t.getBody());
        r.put("best_answer_reply_id", bestId);
        r.put("is_muted", viewerId != null
                && muteRepo.existsByThreadThreadIdAndUserUserId(threadId, viewerId));
        r.put("replies", replies.stream()
                .map(rep -> replyToMap(rep,
                        countByReply.getOrDefault(rep.getReplyId(), 0L),
                        likedByMe.contains(rep.getReplyId()),
                        bestId != null && bestId.equals(rep.getReplyId())))
                .collect(Collectors.toList()));
        return r;
    }

    @Transactional
    public Map<String, Object> createThread(Integer authorId, String title, String body,
                                            String tag, MultipartFile file) {
        if (title == null || title.isBlank()) throw new IllegalArgumentException("Title is required.");
        if (body  == null || body.isBlank())  throw new IllegalArgumentException("Body is required.");
        if (tag   == null || tag.isBlank())   throw new IllegalArgumentException("Tag is required.");
        String upper = tag.toUpperCase();
        if (!buildAllowedTags().contains(upper)) throw new IllegalArgumentException("Unknown tag: " + tag);

        User author = userRepo.findById(authorId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        DiscussionThread t = new DiscussionThread();
        t.setAuthor(author);
        t.setTitle(title.trim());
        t.setBody(body.trim());
        t.setTag(upper);
        t.setCreatedAt(LocalDateTime.now());
        t.setUpdatedAt(LocalDateTime.now());

        if (file != null && !file.isEmpty()) {
            String[] saved = validateAndSave(file, "threads");
            t.setAttachmentUrl(saved[0]);
            t.setAttachmentName(saved[1]);
        }

        threadRepo.save(t);
        return threadSummary(t);
    }

    @Transactional
    public void deleteThread(Integer threadId, Integer callerId) {
        DiscussionThread t = threadRepo.findById(threadId)
                .orElseThrow(() -> new RuntimeException("Thread not found"));
        User caller = userRepo.findById(callerId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        boolean isOwner = t.getAuthor().getUserId().equals(callerId);
        boolean isStaff = caller.getRole() == UserRole.ADMIN || caller.getRole() == UserRole.TEACHER;
        if (!isOwner && !isStaff) throw new RuntimeException("Forbidden");

        t.setDeleted(true);
        t.setUpdatedAt(LocalDateTime.now());
    }

    @Transactional
    public Map<String, Object> setResolved(Integer threadId, Integer callerId, boolean resolved) {
        DiscussionThread t = threadRepo.findById(threadId)
                .orElseThrow(() -> new RuntimeException("Thread not found"));
        User caller = userRepo.findById(callerId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        // Permission rules:
        //   - The thread author can always mark their own question resolved.
        //   - Admins can always step in (catch-all moderator power).
        //   - A teacher can mark resolved only if they actually replied to
        //     this thread. The intent: a teacher who answered the question
        //     is a stakeholder, but a random teacher passing through isn't.
        boolean isOwner = t.getAuthor().getUserId().equals(callerId);
        boolean isAdmin = caller.getRole() == UserRole.ADMIN;
        boolean isTeacherWhoReplied =
                caller.getRole() == UserRole.TEACHER
                && replyRepo.existsByThreadThreadIdAndAuthorUserIdAndDeletedFalse(threadId, callerId);

        if (!isOwner && !isAdmin && !isTeacherWhoReplied) {
            throw new RuntimeException("Forbidden");
        }

        t.setResolved(resolved);
        t.setUpdatedAt(LocalDateTime.now());
        return threadSummary(t);
    }

    // ─── Replies ────────────────────────────────────────────────

    @Transactional
    public Map<String, Object> addReply(Integer threadId, Integer authorId,
                                        String content, MultipartFile file) {
        if (content == null) content = "";
        boolean hasFile = file != null && !file.isEmpty();
        if (content.isBlank() && !hasFile) {
            throw new IllegalArgumentException("Reply must have text or an attachment.");
        }

        DiscussionThread t = threadRepo.findById(threadId)
                .orElseThrow(() -> new RuntimeException("Thread not found"));
        if (t.isDeleted()) throw new RuntimeException("Thread not found");

        User author = userRepo.findById(authorId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        DiscussionReply reply = new DiscussionReply();
        reply.setThread(t);
        reply.setAuthor(author);
        reply.setContent(content.trim());
        reply.setCreatedAt(LocalDateTime.now());
        if (hasFile) {
            String[] saved = validateAndSave(file, "replies");
            reply.setAttachmentUrl(saved[0]);
            reply.setAttachmentName(saved[1]);
        }
        replyRepo.save(reply);
        t.setUpdatedAt(LocalDateTime.now());

        // ── Notify everyone with skin in the game: thread author + previous
        //    repliers. Each notification is gated by an opt-out: anyone who
        //    muted the thread is dropped, and the new reply's own author is
        //    never notified about themselves.
        try {
            Set<Integer> recipients = new LinkedHashSet<>();
            if (t.getAuthor() != null) {
                recipients.add(t.getAuthor().getUserId());
            }
            replyRepo.findByThreadThreadIdAndDeletedFalseOrderByCreatedAtAsc(threadId)
                    .stream()
                    .map(rep -> rep.getAuthor() != null ? rep.getAuthor().getUserId() : null)
                    .filter(Objects::nonNull)
                    .forEach(recipients::add);
            recipients.remove(authorId); // never self-notify

            if (!recipients.isEmpty()) {
                // Drop muted users in a single query.
                Set<Integer> muted = muteRepo
                        .findByThreadThreadIdAndUserUserIdIn(threadId, recipients)
                        .stream()
                        .map(m -> m.getUser().getUserId())
                        .collect(Collectors.toSet());
                recipients.removeAll(muted);
            }

            if (!recipients.isEmpty()) {
                String authorName = author.getFullName() != null
                        ? author.getFullName() : "Someone";
                notificationService.createMany(
                        recipients,
                        authorName + " replied: " + t.getTitle(),
                        content.isBlank() ? "📎 attachment" : preview(content),
                        "DISCUSSION_REPLY",
                        "/discussion.html?thread=" + threadId
                );
            }
        } catch (Exception ignored) {
            // Best-effort fan-out; never break the reply itself.
        }

        // A brand-new reply has no likes and isn't the best answer.
        return replyToMap(reply, 0L, false, false);
    }

    /** Truncates a long reply body for use as a notification preview line. */
    private static String preview(String s) {
        s = s.trim().replaceAll("\\s+", " ");
        return s.length() <= 120 ? s : s.substring(0, 117) + "…";
    }

    // ─── Mutes ──────────────────────────────────────────────────

    /** Mute reply notifications for this user on this thread. Idempotent. */
    @Transactional
    public void muteThread(Integer threadId, Integer userId) {
        // Validate the thread exists and isn't soft-deleted, otherwise the
        // FK insert would still succeed but the row would be unreachable
        // through normal flows.
        DiscussionThread t = threadRepo.findById(threadId)
                .orElseThrow(() -> new RuntimeException("Thread not found"));
        if (t.isDeleted()) throw new RuntimeException("Thread not found");

        if (muteRepo.existsByThreadThreadIdAndUserUserId(threadId, userId)) return;

        User u = userRepo.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        muteRepo.save(DiscussionThreadMute.builder()
                .thread(t)
                .user(u)
                .mutedAt(LocalDateTime.now())
                .build());
    }

    /** Unmute. Idempotent — no-op if no mute row exists. */
    @Transactional
    public void unmuteThread(Integer threadId, Integer userId) {
        if (muteRepo.existsByThreadThreadIdAndUserUserId(threadId, userId)) {
            muteRepo.deleteByThreadThreadIdAndUserUserId(threadId, userId);
        }
    }

    @Transactional(readOnly = true)
    public boolean isMuted(Integer threadId, Integer userId) {
        return muteRepo.existsByThreadThreadIdAndUserUserId(threadId, userId);
    }

    @Transactional
    public void deleteReply(Integer replyId, Integer callerId) {
        DiscussionReply r = replyRepo.findById(replyId)
                .orElseThrow(() -> new RuntimeException("Reply not found"));
        User caller = userRepo.findById(callerId)
                .orElseThrow(() -> new RuntimeException("User not found"));

        boolean isOwner = r.getAuthor().getUserId().equals(callerId);
        boolean isStaff = caller.getRole() == UserRole.ADMIN || caller.getRole() == UserRole.TEACHER;
        if (!isOwner && !isStaff) throw new RuntimeException("Forbidden");

        // If this reply was the thread's accepted answer, clear that pointer
        // so the UI doesn't dangle. We leave is_resolved alone — the question
        // may still be resolved even if the chosen answer was retracted.
        DiscussionThread thread = r.getThread();
        if (thread != null
                && thread.getBestAnswerReplyId() != null
                && thread.getBestAnswerReplyId().equals(replyId)) {
            thread.setBestAnswerReplyId(null);
            thread.setUpdatedAt(LocalDateTime.now());
        }

        r.setDeleted(true);
    }

    // ─── Best answer ────────────────────────────────────────────

    /**
     * Mark a reply as the thread's accepted answer. Permission: only the
     * thread author or staff (admin/teacher). Setting a best answer also
     * marks the thread resolved. Pass null replyId to un-accept.
     */
    @Transactional
    public Map<String, Object> setBestAnswer(Integer threadId, Integer replyId, Integer callerId) {
        DiscussionThread t = threadRepo.findById(threadId)
                .orElseThrow(() -> new RuntimeException("Thread not found"));
        if (t.isDeleted()) throw new RuntimeException("Thread not found");

        // Only the asker decides which answer solved their question.
        // Intentionally strict: not even admins can pick on someone else's
        // behalf — that's the asker's call. (If the asker disappears, the
        // thread can still be marked resolved without a best answer.)
        if (!t.getAuthor().getUserId().equals(callerId)) {
            throw new RuntimeException("Only the thread author can mark a best answer.");
        }

        if (replyId != null) {
            // The reply must exist, belong to this thread, and not be soft-deleted.
            DiscussionReply r = replyRepo.findById(replyId)
                    .orElseThrow(() -> new RuntimeException("Reply not found"));
            if (r.isDeleted() || !r.getThread().getThreadId().equals(threadId)) {
                throw new RuntimeException("Reply is not part of this thread");
            }
            t.setBestAnswerReplyId(replyId);
            t.setResolved(true);
        } else {
            t.setBestAnswerReplyId(null);
            // We don't auto-unresolve here — the asker may want to keep the
            // thread closed even after un-accepting an answer.
        }
        t.setUpdatedAt(LocalDateTime.now());

        Map<String, Object> r = threadSummary(t);
        r.put("best_answer_reply_id", t.getBestAnswerReplyId());
        return r;
    }

    // ─── Likes ──────────────────────────────────────────────────

    /**
     * Toggle the caller's like on a reply. Returns the new {liked, count}.
     * Self-likes are blocked: liking your own answer adds no real signal
     * and just clutters the count.
     */
    @Transactional
    public Map<String, Object> toggleLike(Integer replyId, Integer callerId) {
        DiscussionReply r = replyRepo.findById(replyId)
                .orElseThrow(() -> new RuntimeException("Reply not found"));
        if (r.isDeleted()) throw new RuntimeException("Reply not found");

        if (r.getAuthor().getUserId().equals(callerId)) {
            throw new IllegalArgumentException("You can't like your own reply.");
        }

        boolean alreadyLiked = likeRepo.existsByReplyIdAndUserId(replyId, callerId);
        if (alreadyLiked) {
            likeRepo.deleteByReplyIdAndUserId(replyId, callerId);
        } else {
            likeRepo.save(new DiscussionReplyLike(replyId, callerId));
        }
        long count = likeRepo.countByReplyId(replyId);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("reply_id", replyId);
        resp.put("liked",    !alreadyLiked);
        resp.put("count",    count);
        return resp;
    }

    public List<String> getAllowedTags() {
        // Module-derived tags (alphabetical) followed by the general tags (alphabetical).
        Set<String> allowed = buildAllowedTags();
        List<String> moduleTags = allowed.stream()
                .filter(t -> !GENERAL_TAGS.contains(t))
                .sorted()
                .collect(Collectors.toList());
        List<String> generalTags = GENERAL_TAGS.stream()
                .sorted()
                .collect(Collectors.toList());
        List<String> result = new ArrayList<>(moduleTags);
        result.addAll(generalTags);
        return result;
    }

    // ─── helpers ────────────────────────────────────────────────

    private Map<String, Object> threadSummary(DiscussionThread t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("thread_id",       t.getThreadId());
        m.put("title",           t.getTitle());
        m.put("tag",             t.getTag());
        m.put("author_id",       t.getAuthor().getUserId());
        m.put("author_name",     t.getAuthor().getFullName());
        m.put("author_role",     t.getAuthor().getRole().name());
        m.put("attachment_url",  t.getAttachmentUrl());
        m.put("attachment_name", t.getAttachmentName());
        m.put("is_resolved",     t.isResolved());
        m.put("created_at",      t.getCreatedAt());
        m.put("updated_at",      t.getUpdatedAt());
        m.put("reply_count",     replyRepo.countByThreadThreadIdAndDeletedFalse(t.getThreadId()));
        return m;
    }

    private Map<String, Object> replyToMap(DiscussionReply r,
                                           long likeCount, boolean likedByMe, boolean isBestAnswer) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("reply_id",        r.getReplyId());
        m.put("thread_id",       r.getThread().getThreadId());
        m.put("author_id",       r.getAuthor().getUserId());
        m.put("author_name",     r.getAuthor().getFullName());
        m.put("author_role",     r.getAuthor().getRole().name());
        m.put("content",         r.getContent());
        m.put("attachment_url",  r.getAttachmentUrl());
        m.put("attachment_name", r.getAttachmentName());
        m.put("created_at",      r.getCreatedAt());
        m.put("like_count",      likeCount);
        m.put("liked_by_me",     likedByMe);
        m.put("is_best_answer",  isBestAnswer);
        return m;
    }

    /**
     * Validate + persist the upload to /uploads/discussions/{subdir}/. Returns
     * {public-url, original-filename}.
     */
    private String[] validateAndSave(MultipartFile file, String subdir) {
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new IllegalArgumentException("File too large (max 25 MB).");
        }
        String original = file.getOriginalFilename();
        if (original == null || original.isBlank()) {
            throw new IllegalArgumentException("Missing filename.");
        }
        int dot = original.lastIndexOf('.');
        if (dot < 0 || dot == original.length() - 1) {
            throw new IllegalArgumentException("File must have an extension.");
        }
        String ext = original.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!ALLOWED_EXTS.contains(ext)) {
            throw new IllegalArgumentException("File extension not allowed: ." + ext);
        }
        String mime = file.getContentType();
        if (mime == null || !ALLOWED_MIMES.contains(mime.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("File MIME type not allowed: " + mime);
        }

        try {
            String safeName = original.replaceAll("[^a-zA-Z0-9._-]", "_");
            if (safeName.contains("..") || safeName.startsWith("/") || safeName.startsWith("\\")) {
                throw new IllegalArgumentException("Invalid filename.");
            }
            String filename = System.currentTimeMillis() + "_" + safeName;
            Path dir = Paths.get("uploads", "discussions", subdir);
            Files.createDirectories(dir);
            Files.copy(file.getInputStream(), dir.resolve(filename));
            return new String[] { "/uploads/discussions/" + subdir + "/" + filename, original };
        } catch (IOException e) {
            throw new RuntimeException("Failed to store file: " + e.getMessage(), e);
        }
    }
}