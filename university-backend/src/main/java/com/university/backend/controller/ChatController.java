package com.university.backend.controller;

import com.university.backend.entity.User;
import com.university.backend.repository.UserRepository;
import com.university.backend.service.ChatService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
@RequestMapping("/api/messages")
public class ChatController {

    private final ChatService chatService;
    private final UserRepository userRepository;

    public ChatController(ChatService chatService, UserRepository userRepository) {
        this.chatService = chatService;
        this.userRepository = userRepository;
    }


    /** GET /api/messages/channels — list all conversations for the logged-in user */
    @GetMapping("/channels")
    public ResponseEntity<?> getChannels(@AuthenticationPrincipal UserDetails principal) {
        Integer uid = resolveId(principal);
        return ResponseEntity.ok(chatService.getMyChannels(uid));
    }

    /** GET /api/messages/channel/{channelId} — get messages in a channel */
    @GetMapping("/channel/{channelId}")
    public ResponseEntity<?> getMessages(@PathVariable Integer channelId,
                                         @AuthenticationPrincipal UserDetails principal) {
        Integer uid = resolveId(principal);
        return ResponseEntity.ok(chatService.getMessages(channelId, uid));
    }

    /** POST /api/messages/channel/{channelId} — send a message */
    @PostMapping("/channel/{channelId}")
    public ResponseEntity<?> sendMessage(@PathVariable Integer channelId,
                                         @RequestBody Map<String, String> body,
                                         @AuthenticationPrincipal UserDetails principal) {
        Integer uid = resolveId(principal);
        String content = body.get("content");
        if (content == null || content.isBlank())
            return ResponseEntity.badRequest().body(Map.of("error", "content is required"));
        return ResponseEntity.ok(chatService.sendMessage(channelId, uid, content));
    }

    /**
     * POST /api/messages/channel/{channelId}/attachment  (multipart)
     * Fields: content (optional), file (required-ish — either content or file
     * must be present, enforced in the service).
     *
     * Kept separate from the JSON send route so existing callers don't break
     * and so the multipart-only route is easy to spot in the controller.
     */
    @PostMapping(value = "/channel/{channelId}/attachment", consumes = "multipart/form-data")
    public ResponseEntity<?> sendMessageWithAttachment(
            @PathVariable Integer channelId,
            @RequestParam(value = "content", required = false) String content,
            @RequestParam(value = "file",    required = false) MultipartFile file,
            @AuthenticationPrincipal UserDetails principal) {
        Integer uid = resolveId(principal);
        try {
            return ResponseEntity.ok(chatService.sendMessage(channelId, uid, content, file));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    /** POST /api/messages/channels — open or create a DM with another user */
    @PostMapping("/channels")
    public ResponseEntity<?> createDM(@RequestBody Map<String, Integer> body,
                                      @AuthenticationPrincipal UserDetails principal) {
        Integer uid = resolveId(principal);
        Integer targetUserId = body.get("user_id");
        return ResponseEntity.ok(chatService.getOrCreateDM(uid, targetUserId));
    }

    /**
     * PUT /api/messages/{messageId} — edit a message you sent (5-minute window).
     * Body: { "content": "..." }
     */
    @PutMapping("/{messageId}")
    public ResponseEntity<?> editMessage(@PathVariable Integer messageId,
                                         @RequestBody Map<String, String> body,
                                         @AuthenticationPrincipal UserDetails principal) {
        try {
            return ResponseEntity.ok(chatService.editMessage(
                messageId, resolveId(principal), body.get("content")));
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    /** DELETE /api/messages/{messageId} — hard-delete a message you sent. */
    @DeleteMapping("/{messageId}")
    public ResponseEntity<?> deleteMessage(@PathVariable Integer messageId,
                                           @AuthenticationPrincipal UserDetails principal) {
        try {
            chatService.deleteMessage(messageId, resolveId(principal));
            return ResponseEntity.ok(Map.of("ok", true));
        } catch (SecurityException e) {
            return ResponseEntity.status(403).body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * POST /api/messages/channel/{channelId}/read — mark all messages in the
     * channel as read by the caller. The frontend calls this when the user
     * opens the conversation. Idempotent.
     */
    @PostMapping("/channel/{channelId}/read")
    public ResponseEntity<?> markChannelRead(@PathVariable Integer channelId,
                                             @AuthenticationPrincipal UserDetails principal) {
        try {
            int n = chatService.markChannelRead(channelId, resolveId(principal));
            return ResponseEntity.ok(Map.of("ok", true, "marked", n));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    /** POST /api/messages/channel/{channelId}/mute — stop receiving message notifications. */
    @PostMapping("/channel/{channelId}/mute")
    public ResponseEntity<?> muteChannel(@PathVariable Integer channelId,
                                         @AuthenticationPrincipal UserDetails principal) {
        try {
            chatService.muteChannel(channelId, resolveId(principal));
            return ResponseEntity.ok(Map.of("ok", true, "is_muted", true));
        } catch (RuntimeException e) {
            return ResponseEntity.status(404).body(Map.of("error", e.getMessage()));
        }
    }

    /** DELETE /api/messages/channel/{channelId}/mute — resume receiving message notifications. */
    @DeleteMapping("/channel/{channelId}/mute")
    public ResponseEntity<?> unmuteChannel(@PathVariable Integer channelId,
                                           @AuthenticationPrincipal UserDetails principal) {
        chatService.unmuteChannel(channelId, resolveId(principal));
        return ResponseEntity.ok(Map.of("ok", true, "is_muted", false));
    }

    private Integer resolveId(UserDetails p) {
        return userRepository.findByUsername(p.getUsername())
            .map(User::getUserId)
            .orElseThrow(() -> new RuntimeException("User not found"));
    }
}
