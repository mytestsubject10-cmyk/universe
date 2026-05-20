package com.university.backend.service;

import com.university.backend.entity.*;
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
public class ChatService {

    /** File-upload whitelist — same shape as DiscussionService. */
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

    private final ChatChannelRepository channelRepo;
    private final ChatMessageRepository messageRepo;
    private final ChatMemberRepository memberRepo;
    private final MessageReadRepository messageReadRepo;
    private final UserRepository userRepo;
    private final NotificationService notificationService;
    private final ChatChannelMuteRepository muteRepo;

    public ChatService(ChatChannelRepository channelRepo, ChatMessageRepository messageRepo, ChatMemberRepository memberRepo, MessageReadRepository messageReadRepo, UserRepository userRepo, NotificationService notificationService, ChatChannelMuteRepository muteRepo) {
        this.channelRepo = channelRepo;
        this.messageRepo = messageRepo;
        this.memberRepo = memberRepo;
        this.messageReadRepo = messageReadRepo;
        this.userRepo = userRepo;
        this.notificationService = notificationService;
        this.muteRepo = muteRepo;
    }


    /** Return all channels the caller belongs to, with last-message preview. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getMyChannels(Integer userId) {
        List<ChatMember> memberships = memberRepo.findByUserUserId(userId);
        List<ChatMember> active = memberships.stream()
            .filter(m -> !m.getChannel().isDeleted())
            .toList();

        // Compute unread counts for ALL active channels in one query rather
        // than re-streaming every channel's full message list and counting
        // (which never decreased — the original bug behind "messages pop
        // back unread on reload").
        List<Integer> channelIds = active.stream()
            .map(m -> m.getChannel().getChannelId())
            .toList();
        Map<Integer, Long> unreadByChannel = new HashMap<>();
        if (!channelIds.isEmpty()) {
            for (Object[] row : messageReadRepo.countUnreadByChannelIds(channelIds, userId)) {
                unreadByChannel.put((Integer) row[0], (Long) row[1]);
            }
        }

        // Pre-load THIS user's mute set so the per-channel mapping below
        // doesn't issue one existsBy query per row.
        Set<Integer> mutedChannelIds = muteRepo.findByUserUserId(userId).stream()
                .map(cm -> cm.getChannel().getChannelId())
                .collect(Collectors.toSet());

        return active.stream()
            .map(m -> {
                ChatChannel ch = m.getChannel();
                List<ChatMessage> msgs = messageRepo
                    .findByChannelChannelIdAndDeletedFalse(ch.getChannelId());
                ChatMessage last = msgs.isEmpty() ? null : msgs.get(msgs.size() - 1);

                long unread = unreadByChannel.getOrDefault(ch.getChannelId(), 0L);

                // For DMs, find the other member up front so the channel
                // payload always carries the peer's id/name — even if no
                // message has been sent yet.
                String channelName = ch.getName();
                Integer otherUserId = null;
                String  otherUserName = null;
                if (!ch.isGroup()) {
                    var other = memberRepo.findByChannelChannelId(ch.getChannelId())
                        .stream()
                        .filter(o -> !o.getUser().getUserId().equals(userId))
                        .findFirst();
                    if (other.isPresent()) {
                        otherUserId   = other.get().getUser().getUserId();
                        otherUserName = other.get().getUser().getFullName();
                        channelName   = otherUserName != null ? otherUserName : ch.getName();
                    }
                }

                // Build a preview line. Pure-attachment messages have
                // empty content, so fall back to a "📎 file.pdf" hint.
                String preview = "";
                if (last != null) {
                    if (last.getContent() != null && !last.getContent().isBlank()) {
                        preview = last.getContent();
                    } else if (last.getAttachmentName() != null) {
                        preview = "📎 " + last.getAttachmentName();
                    }
                }

                Map<String, Object> r = new LinkedHashMap<>();
                r.put("channel_id", ch.getChannelId());
                r.put("channel_name", channelName);
                r.put("is_group", ch.isGroup());
                r.put("other_user_id",   otherUserId);    // null for groups
                r.put("other_user_name", otherUserName);  // null for groups
                r.put("last_message", preview);
                r.put("last_message_time", last != null ? last.getSentAt() : ch.getCreatedAt());
                r.put("unread_count", unread);
                r.put("is_muted", mutedChannelIds.contains(ch.getChannelId()));
                return r;
            })
            .sorted(Comparator.comparing(
                m -> (LocalDateTime) ((Map<String,Object>)m).getOrDefault("last_message_time", LocalDateTime.MIN),
                Comparator.reverseOrder()))
            .collect(Collectors.toList());
    }

    /** Get all messages in a channel (caller must be a member). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getMessages(Integer channelId, Integer callerId) {
        // Verify membership
        memberRepo.findByChannelChannelIdAndUserUserId(channelId, callerId)
            .orElseThrow(() -> new RuntimeException("Not a member of this channel"));

        return messageRepo.findByChannelChannelIdAndDeletedFalse(channelId)
            .stream()
            .map(m -> {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("message_id", m.getMessageId());
                r.put("channel_id", channelId);
                r.put("sender_id", m.getSender().getUserId());
                r.put("sender_name", m.getSender().getFullName());
                r.put("content", m.getContent());
                r.put("attachment_url",  m.getAttachmentUrl());
                r.put("attachment_name", m.getAttachmentName());
                r.put("sent_at", m.getSentAt());
                r.put("edited_at", m.getEditedAt());
                return r;
            })
            .collect(Collectors.toList());
    }

    /**
     * Mark every unread message in a channel as read by the caller. Inserts
     * one row per unread message into message_reads. Idempotent — calling
     * twice in a row is a no-op the second time, because findUnreadMessageIds
     * already filters out anything with an existing receipt.
     *
     * Returns the number of messages newly marked read so the frontend can
     * show a quick "✓ N read" toast if desired (and so tests have something
     * to assert on).
     */
    @Transactional
    public int markChannelRead(Integer channelId, Integer userId) {
        // Membership check — same shape as getMessages, so an outsider can't
        // poke read receipts into a channel they don't belong to.
        memberRepo.findByChannelChannelIdAndUserUserId(channelId, userId)
            .orElseThrow(() -> new RuntimeException("Not a member of this channel"));

        List<Integer> unreadIds = messageReadRepo.findUnreadMessageIds(channelId, userId);
        if (unreadIds.isEmpty()) return 0;

        // Use getReferenceById so we don't issue a SELECT for every message —
        // we only need the FK values, which the proxy holds without loading.
        User userRef = userRepo.getReferenceById(userId);
        LocalDateTime now = LocalDateTime.now();

        List<MessageRead> rows = new ArrayList<>(unreadIds.size());
        for (Integer mid : unreadIds) {
            MessageRead r = new MessageRead();
            r.setId(new MessageReadId(mid, userId));
            r.setMessage(messageRepo.getReferenceById(mid));
            r.setUser(userRef);
            r.setReadAt(now);
            rows.add(r);
        }
        messageReadRepo.saveAll(rows);
        return rows.size();
    }

    /** How long after sending a message the sender can still edit it. */
    private static final java.time.Duration EDIT_WINDOW = java.time.Duration.ofMinutes(5);

    /**
     * Edit a message's content. Only the original sender can edit, and only
     * within EDIT_WINDOW of the original send time. We fail loudly with a
     * clear message in both rejection cases so the frontend can show a toast.
     */
    @Transactional
    public Map<String, Object> editMessage(Integer messageId, Integer callerId, String newContent) {
        if (newContent == null || newContent.isBlank()) {
            throw new IllegalArgumentException("Message content can't be empty.");
        }
        ChatMessage m = messageRepo.findById(messageId)
            .orElseThrow(() -> new RuntimeException("Message not found"));
        if (m.isDeleted()) throw new RuntimeException("Message not found");
        if (!m.getSender().getUserId().equals(callerId)) {
            throw new SecurityException("You can only edit your own messages.");
        }
        // Edit window check. We use sentAt rather than editedAt as the anchor,
        // so users can't repeatedly bump the deadline by editing.
        if (m.getSentAt() != null
                && java.time.Duration.between(m.getSentAt(), LocalDateTime.now())
                    .compareTo(EDIT_WINDOW) > 0) {
            throw new IllegalArgumentException(
                "You can only edit messages within " + EDIT_WINDOW.toMinutes() + " minutes of sending.");
        }

        m.setContent(newContent.trim());
        m.setEditedAt(LocalDateTime.now());

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("message_id", m.getMessageId());
        r.put("channel_id", m.getChannel().getChannelId());
        r.put("sender_id",  m.getSender().getUserId());
        r.put("sender_name", m.getSender().getFullName());
        r.put("content",   m.getContent());
        r.put("sent_at",   m.getSentAt());
        r.put("edited_at", m.getEditedAt());
        return r;
    }

    /**
     * Hard-delete a message. Only the sender can delete their own message;
     * unlike edit, there is no time window — you can always retract.
     * "Hard delete" means the row is removed entirely; the frontend just
     * stops showing it. (Soft-delete with a tombstone was an option but
     * we picked clean removal for privacy.)
     */
    @Transactional
    public void deleteMessage(Integer messageId, Integer callerId) {
        ChatMessage m = messageRepo.findById(messageId)
            .orElseThrow(() -> new RuntimeException("Message not found"));
        if (!m.getSender().getUserId().equals(callerId)) {
            throw new SecurityException("You can only delete your own messages.");
        }
        messageRepo.delete(m);
    }

    /**
     * Send a text message to a channel (no attachment). Kept as a thin wrapper
     * over the multipart variant so existing JSON callers don't break.
     */
    @Transactional
    public Map<String, Object> sendMessage(Integer channelId, Integer senderId, String content) {
        return sendMessage(channelId, senderId, content, null);
    }

    /**
     * Core send: text and/or attachment. Either content or file must be present.
     * Membership check happens once, file validation/save happens before the
     * row is persisted so a bad upload never leaves a half-written message.
     */
    @Transactional
    public Map<String, Object> sendMessage(Integer channelId, Integer senderId,
                                           String content, MultipartFile file) {
        boolean hasFile = file != null && !file.isEmpty();
        String text = content == null ? "" : content.trim();
        if (text.isEmpty() && !hasFile) {
            throw new IllegalArgumentException("Message must have text or an attachment.");
        }

        // Verify membership
        memberRepo.findByChannelChannelIdAndUserUserId(channelId, senderId)
            .orElseThrow(() -> new RuntimeException("Not a member of this channel"));

        ChatChannel channel = channelRepo.findById(channelId)
            .orElseThrow(() -> new RuntimeException("Channel not found"));
        User sender = userRepo.getReferenceById(senderId);

        ChatMessage msg = new ChatMessage();
        msg.setChannel(channel);
        msg.setSender(sender);
        msg.setContent(text);   // empty string is fine for attachment-only messages
        msg.setSentAt(LocalDateTime.now());

        if (hasFile) {
            String[] saved = validateAndSaveAttachment(file);
            msg.setAttachmentUrl(saved[0]);
            msg.setAttachmentName(saved[1]);
        }
        messageRepo.save(msg);

        // Notify other channel members. For a DM that's the one peer; for a
        // group it's everyone except the sender. We do this AFTER save so
        // the message exists by the time the recipient navigates to it.
        // Failures here shouldn't break sending — wrapped in try/catch.
        try {
            var members = memberRepo.findByChannelChannelId(channelId);

            // Pull mute rows for this channel in one query so we don't N+1
            // the existsBy check inside the per-member loop.
            Set<Integer> mutedUserIds = muteRepo
                    .findByChannelChannelIdAndUserUserIdIn(
                            channelId,
                            members.stream()
                                .map(m -> m.getUser().getUserId())
                                .collect(Collectors.toList()))
                    .stream()
                    .map(m -> m.getUser().getUserId())
                    .collect(Collectors.toSet());

            String preview = !text.isEmpty()
                ? text
                : (msg.getAttachmentName() != null ? "📎 " + msg.getAttachmentName() : "Sent an attachment");
            String senderName = sender.getFullName() != null ? sender.getFullName() : "Someone";
            for (var member : members) {
                Integer recipientId = member.getUser().getUserId();
                if (recipientId.equals(senderId)) continue;       // don't self-notify
                if (mutedUserIds.contains(recipientId)) continue; // user muted this channel
                notificationService.create(
                    recipientId,
                    "New message from " + senderName,
                    preview,
                    "MESSAGE_RECEIVED",
                    "/messages.html?channel_id=" + channelId
                );
            }
        } catch (Exception ignored) {
            // Notifications are best-effort — never let them break a send.
        }

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("message_id", msg.getMessageId());
        r.put("channel_id", channelId);
        r.put("sender_id", senderId);
        r.put("sender_name", sender.getFullName());
        r.put("content", msg.getContent());
        r.put("attachment_url",  msg.getAttachmentUrl());
        r.put("attachment_name", msg.getAttachmentName());
        r.put("sent_at", msg.getSentAt());
        r.put("edited_at", null);   // brand-new message — never edited
        return r;
    }

    /** Open or retrieve an existing DM channel between two users. */
    @Transactional
    public Map<String, Object> getOrCreateDM(Integer userId1, Integer userId2) {
        // Look for existing DM between these two users
        List<ChatMember> user1Channels = memberRepo.findByUserUserId(userId1);
        for (ChatMember m : user1Channels) {
            if (!m.getChannel().isGroup()) {
                boolean otherIsMember = memberRepo
                    .findByChannelChannelIdAndUserUserId(m.getChannel().getChannelId(), userId2)
                    .isPresent();
                if (otherIsMember) {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("channel_id", m.getChannel().getChannelId());
                    r.put("is_group", false);
                    return r;
                }
            }
        }

        // Create new DM channel.
        // Load BOTH users up front so we (a) validate they exist and aren't
        // soft-deleted before creating any channel rows, and (b) can name the
        // channel after the participants instead of the meaningless "DM".
        User user1 = userRepo.findById(userId1)
            .orElseThrow(() -> new RuntimeException("Current user not found"));
        User user2 = userRepo.findById(userId2)
            .orElseThrow(() -> new RuntimeException("Target user not found"));

        ChatChannel ch = new ChatChannel();
        ch.setGroup(false);
        ch.setName(buildDmName(user1, user2));
        ch.setCreatedBy(user1);
        ch.setCreatedAt(LocalDateTime.now());
        channelRepo.save(ch);

        for (User u : List.of(user1, user2)) {
            ChatMember member = new ChatMember();
            member.setId(new ChatMemberId(ch.getChannelId(), u.getUserId()));
            member.setChannel(ch);
            member.setUser(u);
            member.setJoinedAt(LocalDateTime.now());
            memberRepo.save(member);
        }

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("channel_id", ch.getChannelId());
        r.put("is_group", false);
        return r;
    }

    /**
     * Channel name for a 1:1 DM. We store both names so the channel list can
     * show "Alice ↔ Bob" without an extra join. The frontend is still expected
     * to show "the other person's name" from the current user's perspective.
     */
    private String buildDmName(User a, User b) {
        String an = a.getFullName() != null ? a.getFullName() : a.getUsername();
        String bn = b.getFullName() != null ? b.getFullName() : b.getUsername();
        return an + " ↔ " + bn;
    }

    /**
     * Validate + persist an uploaded attachment under /uploads/messages/.
     * Returns {public-url, original-filename}. Mirrors DiscussionService's
     * helper — kept independent because chat attachments may diverge later
     * (e.g. different size limits).
     */
    private String[] validateAndSaveAttachment(MultipartFile file) {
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
            Path dir = Paths.get("uploads", "messages");
            Files.createDirectories(dir);
            Files.copy(file.getInputStream(), dir.resolve(filename));
            return new String[] { "/uploads/messages/" + filename, original };
        } catch (IOException e) {
            throw new RuntimeException("Failed to store file: " + e.getMessage(), e);
        }
    }

    // ─── Mutes ──────────────────────────────────────────────────

    /**
     * Mute message notifications for this user on this channel. Idempotent.
     * Caller must be a member — non-members can't mute a channel they don't see.
     */
    @Transactional
    public void muteChannel(Integer channelId, Integer userId) {
        memberRepo.findByChannelChannelIdAndUserUserId(channelId, userId)
                .orElseThrow(() -> new RuntimeException("Not a member of this channel"));
        if (muteRepo.existsByChannelChannelIdAndUserUserId(channelId, userId)) return;

        ChatChannel ch = channelRepo.findById(channelId)
                .orElseThrow(() -> new RuntimeException("Channel not found"));
        User u = userRepo.findById(userId)
                .orElseThrow(() -> new RuntimeException("User not found"));
        muteRepo.save(ChatChannelMute.builder()
                .channel(ch)
                .user(u)
                .mutedAt(LocalDateTime.now())
                .build());
    }

    /** Unmute. Idempotent — no-op if no mute row exists. */
    @Transactional
    public void unmuteChannel(Integer channelId, Integer userId) {
        if (muteRepo.existsByChannelChannelIdAndUserUserId(channelId, userId)) {
            muteRepo.deleteByChannelChannelIdAndUserUserId(channelId, userId);
        }
    }

    @Transactional(readOnly = true)
    public boolean isMuted(Integer channelId, Integer userId) {
        return muteRepo.existsByChannelChannelIdAndUserUserId(channelId, userId);
    }
}