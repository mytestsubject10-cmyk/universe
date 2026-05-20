package com.university.backend.repository;

import com.university.backend.entity.DiscussionReplyLike;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Map;

public interface DiscussionReplyLikeRepository
        extends JpaRepository<DiscussionReplyLike, DiscussionReplyLike.PK> {

    boolean existsByReplyIdAndUserId(Integer replyId, Integer userId);

    void deleteByReplyIdAndUserId(Integer replyId, Integer userId);

    long countByReplyId(Integer replyId);

    /**
     * Bulk-fetch like counts for a list of replies in one query, avoiding the
     * N+1 problem when rendering a thread with many replies.
     * Returns rows like { reply_id: Integer, n: Long }.
     */
    @Query("""
        select l.replyId as reply_id, count(l) as n
          from DiscussionReplyLike l
         where l.replyId in :replyIds
         group by l.replyId
    """)
    List<Map<String, Object>> countsByReplyIds(java.util.Collection<Integer> replyIds);

    /** Reply-ids the given user has liked, scoped to a list of candidates. */
    @Query("""
        select l.replyId from DiscussionReplyLike l
         where l.userId = :userId and l.replyId in :replyIds
    """)
    List<Integer> likedReplyIdsByUser(Integer userId, java.util.Collection<Integer> replyIds);
}
