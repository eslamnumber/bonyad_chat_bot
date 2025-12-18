package com.bonyad.chatbot.model.entity;

import com.bonyad.chatbot.model.enums.ConversationStep;
import com.bonyad.chatbot.model.enums.Language;
import com.bonyad.chatbot.model.enums.Platform;
import com.bonyad.chatbot.model.enums.UserRole;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "chatbot_sessions")
@Data
public class ChatSession {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    
    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false)
    private Platform platform = Platform.TELEGRAM;
    
    @Column(name = "telegram_user_id")
    private Long telegramUserId;
    
    @Column(name = "telegram_username")
    private String telegramUsername;
    
    @Column(name = "whatsapp_phone_number")
    private String whatsappPhoneNumber;
    
    @Enumerated(EnumType.STRING)
    @Column(name = "current_step", nullable = false)
    private ConversationStep currentStep;
    
    @Enumerated(EnumType.STRING)
    private UserRole role;
    
    @Enumerated(EnumType.STRING)
    private Language language = Language.AR;
    
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "collected_data", columnDefinition = "jsonb")
    private String collectedData;  // JSON string
    
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "temp_files", columnDefinition = "jsonb")
    private String tempFiles;  // JSON array of file paths
    
    @Column(name = "auth_token", columnDefinition = "text")
    private String authToken;
    
    @Column(name = "bonyad_user_id")
    private Long bonyadUserId;
    
    @Column(name = "created_at")
    private LocalDateTime createdAt;
    
    @Column(name = "last_activity_at")
    private LocalDateTime lastActivityAt;
    
    @Column(name = "completed_at")
    private LocalDateTime completedAt;
    
    @Column(name = "abandoned_at")
    private LocalDateTime abandonedAt;
    
    @PrePersist
    public void prePersist() {
        createdAt = LocalDateTime.now();
        lastActivityAt = LocalDateTime.now();
    }
    
    @PreUpdate
    public void preUpdate() {
        lastActivityAt = LocalDateTime.now();
    }
}

