package com.bonyad.chatbot.repository;

import com.bonyad.chatbot.model.entity.ChatSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface ChatSessionRepository extends JpaRepository<ChatSession, UUID> {
    Optional<ChatSession> findByTelegramUserId(Long telegramUserId);
    
    Optional<ChatSession> findByWhatsappPhoneNumber(String whatsappPhoneNumber);
}

