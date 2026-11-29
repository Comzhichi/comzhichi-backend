package com.comzhichi.repository;

import com.comzhichi.model.AgentMessage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AgentMessageRepository extends JpaRepository<AgentMessage, Long> {
    Page<AgentMessage> findByConversationIdOrderByCreatedAtDesc(String conversationId, Pageable pageable);
}
