package com.bonyad.chatbot.service;

import com.bonyad.chatbot.model.entity.ChatSession;
import com.bonyad.chatbot.model.enums.ConversationStep;
import com.bonyad.chatbot.model.enums.Language;
import com.bonyad.chatbot.model.enums.Platform;
import com.bonyad.chatbot.model.enums.UserRole;
import com.bonyad.chatbot.repository.ChatSessionRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class SessionService {
    
    private final ChatSessionRepository sessionRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();
    
    /**
     * Get existing session or create a new one for the Telegram user.
     * User can send /start to reset session manually.
     */
    @Transactional
    public ChatSession getOrCreateSession(Long telegramUserId, String telegramUsername) {
        Optional<ChatSession> existingSession = sessionRepository.findByTelegramUserId(telegramUserId);
        
        if (existingSession.isPresent()) {
            ChatSession session = existingSession.get();
            // Update username if it changed
            if (telegramUsername != null && !telegramUsername.equals(session.getTelegramUsername())) {
                session.setTelegramUsername(telegramUsername);
                sessionRepository.save(session);
            }
            return session;
        }
        
        // Create new session for Telegram
        ChatSession newSession = new ChatSession();
        newSession.setPlatform(Platform.TELEGRAM);
        newSession.setTelegramUserId(telegramUserId);
        newSession.setTelegramUsername(telegramUsername);
        newSession.setCurrentStep(ConversationStep.WELCOME);
        newSession.setLanguage(Language.AR); // Default to Arabic
        newSession.setCollectedData("{}"); // Initialize empty JSON
        
        return sessionRepository.save(newSession);
    }
    
    /**
     * Get or create session for WhatsApp user (identified by phone number)
     */
    @Transactional
    public ChatSession getOrCreateWhatsAppSession(String phoneNumber) {
        Optional<ChatSession> existingSession = sessionRepository.findByWhatsappPhoneNumber(phoneNumber);
        
        if (existingSession.isPresent()) {
            return existingSession.get();
        }
        
        // Create new session for WhatsApp
        ChatSession newSession = new ChatSession();
        newSession.setPlatform(Platform.WHATSAPP);
        newSession.setWhatsappPhoneNumber(phoneNumber);
        newSession.setCurrentStep(ConversationStep.WELCOME);
        newSession.setLanguage(Language.AR); // Default to Arabic
        
        // For WhatsApp, we already have the phone number! Pre-populate it
        Map<String, Object> collectedData = new HashMap<>();
        collectedData.put("phone", phoneNumber);
        try {
            newSession.setCollectedData(objectMapper.writeValueAsString(collectedData));
        } catch (Exception e) {
            newSession.setCollectedData("{}");
        }
        
        log.info("Created new WhatsApp session for phone: {}", phoneNumber);
        return sessionRepository.save(newSession);
    }
    
    /**
     * Update the current step of a session
     */
    @Transactional
    public void updateSessionStep(ChatSession session, ConversationStep newStep) {
        session.setCurrentStep(newStep);
        sessionRepository.save(session);
        log.debug("Updated session {} to step {}", session.getId(), newStep);
    }
    
    /**
     * Save collected data to session
     */
    @Transactional
    public void saveCollectedData(ChatSession session, String key, Object value) {
        try {
            Map<String, Object> data = getCollectedData(session);
            data.put(key, value);
            session.setCollectedData(objectMapper.writeValueAsString(data));
            sessionRepository.save(session);
        } catch (Exception e) {
            log.error("Error saving collected data", e);
        }
    }
    
    /**
     * Get collected data as a map
     */
    public Map<String, Object> getCollectedData(ChatSession session) {
        try {
            if (session.getCollectedData() == null || session.getCollectedData().isEmpty()) {
                return new HashMap<>();
            }
            return objectMapper.readValue(session.getCollectedData(), 
                new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.error("Error parsing collected data", e);
            return new HashMap<>();
        }
    }
    
    /**
     * Get a specific value from collected data
     */
    public <T> T getCollectedDataValue(ChatSession session, String key, Class<T> type) {
        Map<String, Object> data = getCollectedData(session);
        Object value = data.get(key);
        if (value == null) {
            return null;
        }
        try {
            if (type.isInstance(value)) {
                return type.cast(value);
            }
            // Try to convert if it's a compatible type
            return objectMapper.convertValue(value, type);
        } catch (Exception e) {
            log.error("Error converting collected data value", e);
            return null;
        }
    }
    
    /**
     * Resume a session that was abandoned or incomplete
     */
    @Transactional
    public ChatSession resumeSession(Long telegramUserId) {
        Optional<ChatSession> sessionOpt = sessionRepository.findByTelegramUserId(telegramUserId);
        
        if (sessionOpt.isEmpty()) {
            return null;
        }
        
        ChatSession session = sessionOpt.get();
        
        // If session was abandoned, clear the abandoned timestamp
        if (session.getAbandonedAt() != null) {
            session.setAbandonedAt(null);
        }
        
        // If session was completed, start from welcome again
        if (session.getCompletedAt() != null) {
            session.setCurrentStep(ConversationStep.WELCOME);
            session.setCompletedAt(null);
        }
        
        return sessionRepository.save(session);
    }
    
    /**
     * Mark session as completed
     */
    @Transactional
    public void completeSession(ChatSession session) {
        session.setCurrentStep(ConversationStep.COMPLETE);
        session.setCompletedAt(LocalDateTime.now());
        sessionRepository.save(session);
        log.info("Session {} completed", session.getId());
    }
    
    /**
     * Mark session as abandoned
     */
    @Transactional
    public void abandonSession(ChatSession session) {
        session.setAbandonedAt(LocalDateTime.now());
        sessionRepository.save(session);
        log.info("Session {} abandoned", session.getId());
    }
    
    /**
     * Update session role
     */
    @Transactional
    public void updateSessionRole(ChatSession session, UserRole role) {
        session.setRole(role);
        sessionRepository.save(session);
    }
    
    /**
     * Update session language
     */
    @Transactional
    public void updateSessionLanguage(ChatSession session, Language language) {
        session.setLanguage(language);
        sessionRepository.save(session);
    }
    
    /**
     * Save temporary file paths
     */
    @Transactional
    public void saveTempFiles(ChatSession session, String filePath) {
        try {
            Map<String, Object> tempFiles = getTempFiles(session);
            String key = "file_" + System.currentTimeMillis();
            tempFiles.put(key, filePath);
            session.setTempFiles(objectMapper.writeValueAsString(tempFiles));
            sessionRepository.save(session);
        } catch (Exception e) {
            log.error("Error saving temp files", e);
        }
    }
    
    /**
     * Get temporary file paths
     */
    public Map<String, Object> getTempFiles(ChatSession session) {
        try {
            if (session.getTempFiles() == null || session.getTempFiles().isEmpty()) {
                return new HashMap<>();
            }
            return objectMapper.readValue(session.getTempFiles(), 
                new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.error("Error parsing temp files", e);
            return new HashMap<>();
        }
    }
    
    /**
     * Save authentication token
     */
    @Transactional
    public void saveAuthToken(ChatSession session, String authToken) {
        session.setAuthToken(authToken);
        sessionRepository.save(session);
    }
    
    /**
     * Save Bonyad user ID
     */
    @Transactional
    public void saveBonyadUserId(ChatSession session, Long bonyadUserId) {
        session.setBonyadUserId(bonyadUserId);
        sessionRepository.save(session);
    }
    
    /**
     * Reset session to initial state (for /start command)
     */
    @Transactional
    public void resetSession(ChatSession session) {
        session.setCurrentStep(ConversationStep.WELCOME);
        session.setRole(null);
        session.setLanguage(Language.AR);
        session.setCollectedData("{}");
        session.setTempFiles(null);
        session.setCompletedAt(null);
        session.setAbandonedAt(null);
        session.setAuthToken(null);
        session.setBonyadUserId(null);
        sessionRepository.save(session);
        log.info("Session {} reset to WELCOME state", session.getId());
    }
}

