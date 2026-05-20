package com.university.backend.repository;

import com.university.backend.entity.ChatMember;
import com.university.backend.entity.ChatMemberId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ChatMemberRepository extends JpaRepository<ChatMember, ChatMemberId> {

    // FIX: was a plain derived query — Hibernate would lazy-load channel and
    // user for every membership row (N+1). JOIN FETCH loads everything in one
    // SQL statement.
    @Query("SELECT cm FROM ChatMember cm JOIN FETCH cm.channel JOIN FETCH cm.user WHERE cm.user.userId = :userId")
    List<ChatMember> findByUserUserId(@Param("userId") Integer userId);

    // FIX: was a plain derived query that lazy-loaded the user for every
    // member row. JOIN FETCH collapses all of them into a single query.
    @Query("SELECT cm FROM ChatMember cm JOIN FETCH cm.user WHERE cm.channel.channelId = :channelId")
    List<ChatMember> findByChannelChannelId(@Param("channelId") Integer channelId);

    // Used by getMyChannels() to batch-load DM members for ALL channels at
    // once, instead of one query per channel.
    @Query("SELECT cm FROM ChatMember cm JOIN FETCH cm.user WHERE cm.channel.channelId IN :channelIds")
    List<ChatMember> findByChannelChannelIdInWithUser(@Param("channelIds") List<Integer> channelIds);

    Optional<ChatMember> findByChannelChannelIdAndUserUserId(Integer channelId, Integer userId);

    // Single-query check for an existing DM between two users, replacing the
    // loop in getOrCreateDM() that issued one query per channel.
    @Query("""
        SELECT cm.channel.channelId FROM ChatMember cm
        WHERE cm.user.userId = :userId1
          AND cm.channel.group = false
          AND cm.channel.channelId IN (
              SELECT cm2.channel.channelId FROM ChatMember cm2
              WHERE cm2.user.userId = :userId2
                AND cm2.channel.group = false
          )
        """)
    Optional<Integer> findExistingDmChannelId(@Param("userId1") Integer userId1,
                                              @Param("userId2") Integer userId2);
}
