package com.university.backend.repository;

import com.university.backend.entity.DiscussionThreadMute;
import com.university.backend.entity.DiscussionThreadMuteId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface DiscussionThreadMuteRepository
        extends JpaRepository<DiscussionThreadMute, DiscussionThreadMuteId> {

    boolean existsByThreadThreadIdAndUserUserId(Integer threadId, Integer userId);

    void deleteByThreadThreadIdAndUserUserId(Integer threadId, Integer userId);

    /** Used in fan-out: which of these candidate user ids muted this thread? */
    List<DiscussionThreadMute> findByThreadThreadIdAndUserUserIdIn(
            Integer threadId, Collection<Integer> userIds);
}
