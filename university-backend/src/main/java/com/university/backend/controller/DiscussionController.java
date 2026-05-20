package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.DiscussionService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * Q&A discussion endpoints. Reading is open to any authenticated user.
 * Creating threads/replies is open to all roles too — students ask,
 * students/teachers/admins answer. Deletion is owner OR staff.
 */
@RestController
@RequestMapping("/api/discussions")
public class DiscussionController {

    private final DiscussionService discussionService;
    private final UserRepository    userRepository;

    public DiscussionController(DiscussionService discussionService, UserRepository userRepository) {
        this.discussionService = discussionService;
        this.userRepository = userRepository;
    }


    /** Tag list for the filter dropdown and the "ask question" form. */
    @GetMapping("/tags")
    public ResponseEntity<?> tags() {
        return ResponseEntity.ok(discussionService.getAllowedTags());
    }

    /** GET /api/discussions?tag=…&q=… — paginate-less list, sorted newest first. */
    @GetMapping
    public ResponseEntity<?> list(@RequestParam(value = "tag", required = false) String tag,
                                  @RequestParam(value = "q",   required = false) String q) {
        return ResponseEntity.ok(discussionService.listThreads(tag, q));
    }

    @GetMapping("/{threadId}")
    public ResponseEntity<?> get(@PathVariable Integer threadId,
                                 @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok(discussionService.getThread(threadId, resolveId(principal)));
    }

    /**
     * POST /api/discussions  (multipart). Fields: title, body, tag, file (optional).
     * Multipart so we can attach a photo / pdf in the same request as the text.
     */
    @PostMapping(consumes = "multipart/form-data")
    public ResponseEntity<?> create(@RequestParam("title") String title,
                                    @RequestParam("body")  String body,
                                    @RequestParam("tag")   String tag,
                                    @RequestParam(value = "file", required = false) MultipartFile file,
                                    @AuthenticationPrincipal UserDetails principal) {
        Integer uid = resolveId(principal);
        try {
            return ResponseEntity.status(201).body(discussionService.createThread(uid, title, body, tag, file));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{threadId}")
    public ResponseEntity<?> deleteThread(@PathVariable Integer threadId,
                                          @AuthenticationPrincipal UserDetails principal) {
        try {
            discussionService.deleteThread(threadId, resolveId(principal));
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (RuntimeException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/{threadId}/resolve")
    public ResponseEntity<?> resolve(@PathVariable Integer threadId,
                                     @RequestBody Map<String, Object> body,
                                     @AuthenticationPrincipal UserDetails principal) {
        Object v = body == null ? null : body.get("resolved");
        boolean resolved = v == null ? true : Boolean.parseBoolean(String.valueOf(v));
        try {
            return ResponseEntity.ok(discussionService.setResolved(threadId, resolveId(principal), resolved));
        } catch (RuntimeException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * POST /api/discussions/{id}/replies  (multipart). Fields: content, file (optional).
     * Either content OR file is required.
     */
    @PostMapping(value = "/{threadId}/replies", consumes = "multipart/form-data")
    public ResponseEntity<?> reply(@PathVariable Integer threadId,
                                   @RequestParam(value = "content", required = false) String content,
                                   @RequestParam(value = "file",    required = false) MultipartFile file,
                                   @AuthenticationPrincipal UserDetails principal) {
        try {
            return ResponseEntity.status(201).body(
                discussionService.addReply(threadId, resolveId(principal), content, file));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/replies/{replyId}")
    public ResponseEntity<?> deleteReply(@PathVariable Integer replyId,
                                         @AuthenticationPrincipal UserDetails principal) {
        try {
            discussionService.deleteReply(replyId, resolveId(principal));
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (RuntimeException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * POST /api/discussions/{threadId}/best-answer
     * Body: { "reply_id": 123 }  — or { "reply_id": null } to un-accept.
     * Permission: thread author or staff.
     */
    @PostMapping("/{threadId}/best-answer")
    public ResponseEntity<?> setBestAnswer(@PathVariable Integer threadId,
                                           @RequestBody Map<String, Object> body,
                                           @AuthenticationPrincipal UserDetails principal) {
        Object raw = body == null ? null : body.get("reply_id");
        Integer replyId = null;
        if (raw instanceof Number n) {
            replyId = n.intValue();
        } else if (raw != null) {
            String s = String.valueOf(raw).trim();
            if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) {
                try { replyId = Integer.parseInt(s); }
                catch (NumberFormatException ignored) { /* leave null */ }
            }
        }
        try {
            return ResponseEntity.ok(
                discussionService.setBestAnswer(threadId, replyId, resolveId(principal)));
        } catch (RuntimeException e) {
            // 403 for forbidden, 400 for validation issues. We can't easily
            // differentiate without exception types — keep symmetry with the
            // existing resolve endpoint which also returns 403 for both.
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * POST /api/discussions/replies/{replyId}/like  — toggles the caller's like.
     * Returns { reply_id, liked, count }.
     */
    @PostMapping("/replies/{replyId}/like")
    public ResponseEntity<?> toggleLike(@PathVariable Integer replyId,
                                        @AuthenticationPrincipal UserDetails principal) {
        try {
            return ResponseEntity.ok(
                discussionService.toggleLike(replyId, resolveId(principal)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    /** POST /api/discussions/{threadId}/mute — stop receiving reply notifications. */
    @PostMapping("/{threadId}/mute")
    public ResponseEntity<?> muteThread(@PathVariable Integer threadId,
                                        @AuthenticationPrincipal UserDetails principal) {
        try {
            discussionService.muteThread(threadId, resolveId(principal));
            return ResponseEntity.ok(Map.of("ok", true, "is_muted", true));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    /** DELETE /api/discussions/{threadId}/mute — resume receiving reply notifications. */
    @DeleteMapping("/{threadId}/mute")
    public ResponseEntity<?> unmuteThread(@PathVariable Integer threadId,
                                          @AuthenticationPrincipal UserDetails principal) {
        discussionService.unmuteThread(threadId, resolveId(principal));
        return ResponseEntity.ok(Map.of("ok", true, "is_muted", false));
    }

    private Integer resolveId(UserDetails p) {
        return userRepository.findByUsername(p.getUsername())
            .map(User::getUserId)
            .orElseThrow(() -> new RuntimeException("User not found"));
    }
}
