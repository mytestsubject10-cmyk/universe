package com.university.backend.repository;

import com.university.backend.entity.ChatChannel;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ChatChannelRepository extends JpaRepository<ChatChannel, Integer> {
    List<ChatChannel> findByDeletedFalse();
}
