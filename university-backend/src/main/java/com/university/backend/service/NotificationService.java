package com.university.backend.service;

import com.university.backend.dto.response.NotificationResponse;
import com.university.backend.entity.Notification;
import com.university.backend.entity.User;
import com.university.backend.repository.NotificationRepository;
import com.university.backend.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;

    public NotificationService(NotificationRepository notificationRepository, UserRepository userRepository) {
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
    }


    public List<NotificationResponse> getMy(Integer userId) {
        return notificationRepository.findByUserUserId(userId)
                .stream().map(this::map).collect(Collectors.toList());
    }

    /**
     * Create a single notification for one user. Silently no-ops if the
     * userId is null — callers often pass the result of "find recipient"
     * lookups that may legitimately be empty (e.g. self-message skipped).
     *
     * IMPORTANT: runs in a NEW transaction (REQUIRES_NEW). If creating the
     * notification fails (e.g. a DB constraint violation, a stale FK, etc.),
     * the failure is contained — the caller's transaction is NOT marked
     * rollback-only. Without this, a notification insert error inside a
     * "send message" or "post grade" transaction would silently undo the
     * primary action, which is much worse than missing a notification.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void create(Integer userId, String title, String body, String type, String link) {
        if (userId == null) return;
        try {
            User user = userRepository.findById(userId).orElse(null);
            if (user == null) return;

            Notification n = new Notification();
            n.setUser(user);
            n.setTitle(safe(title));
            n.setBody(safe(body));
            n.setType(type);
            n.setLink(link);
            n.setCreatedAt(LocalDateTime.now());
            notificationRepository.save(n);
        } catch (RuntimeException ignored) {
            // Notification creation is best-effort. Swallow errors here so
            // a constraint violation or transient DB issue can't bubble up
            // and corrupt the caller's flow.
        }
    }

    /**
     * Fan out a notification to many users at once. Used by announcements
     * where one post can reach a whole specialty. We deduplicate the input
     * (so a user that appears twice doesn't get spammed), drop nulls, and
     * batch-insert via saveAll for one DB round trip instead of N.
     *
     * Same isolation guarantee as create() — failures are contained.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void createMany(Collection<Integer> userIds, String title, String body,
                           String type, String link) {
        if (userIds == null || userIds.isEmpty()) return;
        try {
            Set<Integer> unique = new HashSet<>();
            for (Integer id : userIds) if (id != null) unique.add(id);
            if (unique.isEmpty()) return;

            // Load all users in one query rather than findById in a loop.
            List<User> users = userRepository.findAllById(unique);
            LocalDateTime now = LocalDateTime.now();

            List<Notification> rows = new ArrayList<>(users.size());
            for (User u : users) {
                Notification n = new Notification();
                n.setUser(u);
                n.setTitle(safe(title));
                n.setBody(safe(body));
                n.setType(type);
                n.setLink(link);
                n.setCreatedAt(now);
                rows.add(n);
            }
            notificationRepository.saveAll(rows);
        } catch (RuntimeException ignored) {
            // see create() — best-effort.
        }
    }

    /** Truncate to the column's max length so we never blow up on long inputs. */
    private static String safe(String s) {
        if (s == null) return "";
        return s.length() > 100 ? s.substring(0, 97) + "..." : s;
    }

    @Transactional
    public void markRead(Integer notifId, Integer userId) {
        notificationRepository.findById(notifId).ifPresent(n -> {
            if (n.getUser().getUserId().equals(userId)) {
                n.setRead(true);
                notificationRepository.save(n);
            }
        });
    }

    @Transactional
    public void markAllRead(Integer userId) {
        List<Notification> unread = notificationRepository.findByUserUserIdAndReadFalse(userId);
        unread.forEach(n -> n.setRead(true));
        notificationRepository.saveAll(unread);
    }

    private NotificationResponse map(Notification n) {
        return NotificationResponse.builder()
                .notificationId(n.getNotificationId())
                .userId(n.getUser() != null ? n.getUser().getUserId() : null)
                .title(n.getTitle())
                .body(n.getBody())
                .type(n.getType())
                .link(n.getLink())
                .isRead(n.isRead())
                .createdAt(n.getCreatedAt())
                .build();
    }
}
