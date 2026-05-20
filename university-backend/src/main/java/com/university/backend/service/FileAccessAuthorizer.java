package com.university.backend.service;

import com.university.backend.entity.Assignment;
import com.university.backend.entity.AssignmentSubmission;
import com.university.backend.entity.Attendance;
import com.university.backend.entity.ChatMessage;
import com.university.backend.entity.CourseResource;
import com.university.backend.entity.DiscussionReply;
import com.university.backend.entity.DiscussionThread;
import com.university.backend.entity.User;
import com.university.backend.enums.UserRole;
import com.university.backend.repository.AssignmentRepository;
import com.university.backend.repository.AssignmentSubmissionRepository;
import com.university.backend.repository.AttendanceRepository;
import com.university.backend.repository.ChatMemberRepository;
import com.university.backend.repository.ChatMessageRepository;
import com.university.backend.repository.CourseResourceRepository;
import com.university.backend.repository.DiscussionReplyRepository;
import com.university.backend.repository.DiscussionThreadRepository;
import com.university.backend.repository.EnrollmentRepository;
import com.university.backend.repository.TimetableRepository;
import com.university.backend.repository.UserRepository;
import org.springframework.stereotype.Service;

/**
 * Decides whether a given user is allowed to read a given upload URL.
 *
 * Threat being addressed: prior to this service, /uploads/** was served with
 * permitAll, which meant a guessed URL (timestamp + filename) was enough to
 * read any file — student submissions, doctor's-note PDFs, chat attachments,
 * everything.
 *
 * Design notes:
 *   - Fail-closed. The default for an unknown subdirectory is DENY. Adding a
 *     new upload category requires adding a branch here on purpose.
 *   - Resource-driven. For each subdirectory we find the row(s) in the DB
 *     that reference this URL and ask "given who this resource belongs to,
 *     should the caller see it?"
 *   - Avatars are intentionally permissive (any authenticated user) because
 *     they appear next to every username across the UI. They aren't private.
 *   - Admins can read anything. This matches the rest of the codebase's
 *     "admin is the moderator" model.
 *
 * Callers pass the full DB-stored URL ("/uploads/assignments/submissions/...")
 * rather than a parsed path, because that's what the DB columns actually hold
 * and matching by equality is the cheapest correct lookup.
 */
@Service
public class FileAccessAuthorizer {

    private final UserRepository                 userRepo;
    private final AssignmentRepository           assignmentRepo;
    private final AssignmentSubmissionRepository submissionRepo;
    private final EnrollmentRepository           enrollmentRepo;
    private final CourseResourceRepository       resourceRepo;
    private final AttendanceRepository           attendanceRepo;
    private final DiscussionThreadRepository     threadRepo;
    private final DiscussionReplyRepository      replyRepo;
    private final ChatMessageRepository          chatMessageRepo;
    private final ChatMemberRepository           chatMemberRepo;
    private final TimetableRepository            timetableRepo;

    public FileAccessAuthorizer(UserRepository userRepo, AssignmentRepository assignmentRepo, AssignmentSubmissionRepository submissionRepo, EnrollmentRepository enrollmentRepo, CourseResourceRepository resourceRepo, AttendanceRepository attendanceRepo, DiscussionThreadRepository threadRepo, DiscussionReplyRepository replyRepo, ChatMessageRepository chatMessageRepo, ChatMemberRepository chatMemberRepo, TimetableRepository timetableRepo) {
        this.userRepo = userRepo;
        this.assignmentRepo = assignmentRepo;
        this.submissionRepo = submissionRepo;
        this.enrollmentRepo = enrollmentRepo;
        this.resourceRepo = resourceRepo;
        this.attendanceRepo = attendanceRepo;
        this.threadRepo = threadRepo;
        this.replyRepo = replyRepo;
        this.chatMessageRepo = chatMessageRepo;
        this.chatMemberRepo = chatMemberRepo;
        this.timetableRepo = timetableRepo;
    }


    /**
     * Returns true if {@code caller} may read the file referenced by
     * {@code storedUrl}. Returns false on any uncertainty — never throws so
     * the caller can decide between 401 (unauthenticated) and 404 (path
     * doesn't exist) without us prejudging.
     *
     * @param storedUrl path beginning with "/uploads/..."  (the same string
     *                  stored in the relevant DB column).
     * @param caller    the authenticated user. Must not be null — caller's
     *                  controller already enforced an authenticated session.
     */
    public boolean canRead(String storedUrl, User caller) {
        if (storedUrl == null || caller == null) return false;
        if (!storedUrl.startsWith("/uploads/")) return false;

        // Admins read everything. This matches the rest of the codebase.
        if (caller.getRole() == UserRole.ADMIN) return true;

        // Subdirectory dispatch. The path after "/uploads/" identifies the
        // category. Anything not enumerated here defaults to DENY.
        String rest = storedUrl.substring("/uploads/".length());
        int slash = rest.indexOf('/');
        if (slash <= 0) return false;
        String category = rest.substring(0, slash);

        return switch (category) {
            case "avatars"        -> canReadAvatar(storedUrl, caller);
            case "assignments"    -> canReadAssignmentFile(storedUrl, caller);
            case "justifications" -> canReadJustification(storedUrl, caller);
            case "modules"        -> canReadModuleResource(storedUrl, caller);
            case "messages"       -> canReadChatAttachment(storedUrl, caller);
            case "discussions"    -> canReadDiscussionAttachment(storedUrl, caller);
            default               -> false;
        };
    }

    // ─── per-category rules ────────────────────────────────────────────

    /**
     * Avatars: any authenticated user. They're shown next to every username
     * in lists and headers, so making them private would break every page.
     * We still verify the URL actually corresponds to a real avatar row to
     * prevent /uploads/avatars/ from becoming an open directory.
     */
    private boolean canReadAvatar(String url, User caller) {
        return userRepo.findByProfileImageUrl(url).isPresent();
    }

    /**
     * Assignment files split into two cases by subdirectory:
     *   uploads/assignments/attachments/...   ← teacher's brief, readable by
     *       the owning teacher, any enrolled student, and admins.
     *   uploads/assignments/submissions/...   ← student's submission file,
     *       readable by the submitting student and the assignment's teacher.
     */
    private boolean canReadAssignmentFile(String url, User caller) {
        // Teacher attachment
        Assignment a = assignmentRepo.findByAttachmentUrl(url).orElse(null);
        if (a != null) {
            if (a.getTeacher() != null
                    && a.getTeacher().getUserId().equals(caller.getUserId())) return true;
            // Enrolled student in the module can see the brief.
            return caller.getRole() == UserRole.STUDENT
                    && a.getModule() != null
                    && enrollmentRepo.existsByStudentUserIdAndModuleModuleId(
                            caller.getUserId(), a.getModule().getModuleId());
        }
        // Student submission
        AssignmentSubmission sub = submissionRepo.findByFileUrl(url).orElse(null);
        if (sub != null) {
            // The submitting student themselves
            if (sub.getStudent() != null
                    && sub.getStudent().getUserId().equals(caller.getUserId())) return true;
            // The assignment's owning teacher
            Assignment parent = sub.getAssignment();
            return parent != null && parent.getTeacher() != null
                    && parent.getTeacher().getUserId().equals(caller.getUserId());
        }
        return false;
    }

    /**
     * Justification PDFs: only the student who uploaded it. Admins already
     * passed at the top. NOT visible to teachers — even the student's own
     * teacher — because doctor's notes are medical info and the workflow
     * (admin reviews) deliberately keeps teachers out of the loop.
     */
    private boolean canReadJustification(String url, User caller) {
        Attendance att = attendanceRepo.findByDocumentPath(url).orElse(null);
        if (att == null || att.getStudent() == null) return false;
        return att.getStudent().getUserId().equals(caller.getUserId());
    }

    /**
     * Module resources: if the resource is marked is_public, any enrolled
     * student plus the owning teacher can see it. If not public, only the
     * owning teacher (plus admins, handled at the top).
     */
    private boolean canReadModuleResource(String url, User caller) {
        CourseResource r = resourceRepo.findByFileUrl(url).orElse(null);
        if (r == null) return false;
        Integer ownerTeacherId = r.getTeacher() != null ? r.getTeacher().getUserId() : null;
        if (ownerTeacherId != null && ownerTeacherId.equals(caller.getUserId())) return true;
        // Other teachers who teach the same module may also see public resources.
        // (Non-public is owner-only.)
        if (!r.isPublic()) return false;
        Integer moduleId = r.getModule() != null ? r.getModule().getModuleId() : null;
        if (moduleId == null) return false;
        if (caller.getRole() == UserRole.STUDENT) {
            return enrollmentRepo.existsByStudentUserIdAndModuleModuleId(
                    caller.getUserId(), moduleId);
        }
        if (caller.getRole() == UserRole.TEACHER) {
            return timetableRepo.existsByTeacherUserIdAndModuleModuleId(caller.getUserId(), moduleId);
        }
        return false;
    }

    /**
     * Chat attachments: caller must be a member of the channel that holds
     * the message. We don't care if the caller is the sender — anyone in
     * the channel can already see the attached message text, so seeing the
     * file is the same scope.
     */
    private boolean canReadChatAttachment(String url, User caller) {
        ChatMessage m = chatMessageRepo.findByAttachmentUrl(url).orElse(null);
        if (m == null || m.getChannel() == null) return false;
        return chatMemberRepo.findByChannelChannelIdAndUserUserId(
                m.getChannel().getChannelId(), caller.getUserId()).isPresent();
    }

    /**
     * Discussion attachments live on either threads or replies. Discussions
     * in this system are forum-wide and any authenticated user can read
     * non-deleted threads, so the file rule matches: any authenticated user
     * can read the file as long as the parent thread/reply isn't deleted.
     */
    private boolean canReadDiscussionAttachment(String url, User caller) {
        DiscussionThread t = threadRepo.findByAttachmentUrl(url).orElse(null);
        if (t != null) return !t.isDeleted();
        DiscussionReply r = replyRepo.findByAttachmentUrl(url).orElse(null);
        if (r != null) return !r.isDeleted();
        return false;
    }
}
