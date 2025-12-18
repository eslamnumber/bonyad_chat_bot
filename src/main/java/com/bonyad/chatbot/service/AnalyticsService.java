package com.bonyad.chatbot.service;

import com.bonyad.chatbot.model.entity.AnalyticsEvent;
import com.bonyad.chatbot.model.entity.ChatSession;
import com.bonyad.chatbot.model.enums.ConversationStep;
import com.bonyad.chatbot.model.enums.UserRole;
import com.bonyad.chatbot.repository.AnalyticsEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * Service for tracking events for completion rate analysis.
 * Uses REQUIRES_NEW propagation to ensure analytics failures don't affect main flow.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalyticsService {
    
    private final AnalyticsEventRepository analyticsRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();
    
    /**
     * Track a generic event.
     * Uses REQUIRES_NEW to isolate analytics from main transaction - 
     * if analytics fails, it won't rollback the main conversation flow.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void trackEvent(ChatSession session, String eventType, Map<String, Object> eventData) {
        try {
            AnalyticsEvent event = new AnalyticsEvent();
            event.setSession(session);
            event.setEventType(eventType);
            event.setStep(session.getCurrentStep() != null ? session.getCurrentStep().name() : null);
            event.setRole(session.getRole());
            
            if (eventData != null && !eventData.isEmpty()) {
                event.setEventData(objectMapper.writeValueAsString(eventData));
            }
            
            analyticsRepository.save(event);
            log.debug("Tracked event: {} for session {}", eventType, session.getId());
        } catch (Exception e) {
            // Log but don't rethrow - analytics should never break the main flow
            log.error("Error tracking event '{}' for session {}: {}", 
                eventType, session != null ? session.getId() : "null", e.getMessage());
        }
    }
    
    /**
     * Track step completion
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void trackStepCompletion(ChatSession session, ConversationStep step) {
        Map<String, Object> eventData = new HashMap<>();
        eventData.put("step", step.name());
        eventData.put("timestamp", LocalDateTime.now().toString());
        
        trackEvent(session, "STEP_COMPLETED", eventData);
    }
    
    /**
     * Track step abandonment
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void trackAbandonment(ChatSession session, ConversationStep abandonedAtStep) {
        Map<String, Object> eventData = new HashMap<>();
        eventData.put("abandoned_at_step", abandonedAtStep != null ? abandonedAtStep.name() : "UNKNOWN");
        eventData.put("timestamp", LocalDateTime.now().toString());
        
        // Calculate session duration
        if (session.getCreatedAt() != null) {
            long durationSeconds = java.time.Duration.between(
                session.getCreatedAt(), 
                LocalDateTime.now()
            ).getSeconds();
            eventData.put("session_duration_seconds", durationSeconds);
        }
        
        trackEvent(session, "SESSION_ABANDONED", eventData);
    }
    
    /**
     * Track session completion
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void trackCompletion(ChatSession session) {
        Map<String, Object> eventData = new HashMap<>();
        eventData.put("timestamp", LocalDateTime.now().toString());
        
        // Calculate total session duration
        if (session.getCreatedAt() != null) {
            long durationSeconds = java.time.Duration.between(
                session.getCreatedAt(), 
                LocalDateTime.now()
            ).getSeconds();
            eventData.put("total_duration_seconds", durationSeconds);
        }
        
        // Add role information
        if (session.getRole() != null) {
            eventData.put("role", session.getRole().name());
        }
        
        trackEvent(session, "SESSION_COMPLETED", eventData);
    }
    
    /**
     * Track registration start
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void trackRegistrationStart(ChatSession session, UserRole role) {
        Map<String, Object> eventData = new HashMap<>();
        eventData.put("role", role != null ? role.name() : "UNKNOWN");
        eventData.put("timestamp", LocalDateTime.now().toString());
        
        trackEvent(session, "REGISTRATION_STARTED", eventData);
    }
    
    /**
     * Track registration completion
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void trackRegistrationComplete(ChatSession session) {
        Map<String, Object> eventData = new HashMap<>();
        eventData.put("timestamp", LocalDateTime.now().toString());
        
        if (session.getBonyadUserId() != null) {
            eventData.put("bonyad_user_id", session.getBonyadUserId());
        }
        
        trackEvent(session, "REGISTRATION_COMPLETED", eventData);
    }
    
    /**
     * Track OTP verification
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void trackOTPVerification(ChatSession session, boolean success) {
        Map<String, Object> eventData = new HashMap<>();
        eventData.put("success", success);
        eventData.put("timestamp", LocalDateTime.now().toString());
        
        trackEvent(session, "OTP_VERIFICATION", eventData);
    }
    
    /**
     * Track error occurrence
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void trackError(ChatSession session, String errorType, String errorMessage) {
        Map<String, Object> eventData = new HashMap<>();
        eventData.put("error_type", errorType);
        eventData.put("error_message", errorMessage);
        eventData.put("timestamp", LocalDateTime.now().toString());
        
        trackEvent(session, "ERROR", eventData);
    }
    
    /**
     * Get completion rate for a specific step
     * This is a basic implementation - can be enhanced with more complex queries
     */
    public double getCompletionRate(ConversationStep step) {
        // TODO: Implement more sophisticated analytics queries
        // This would require custom repository methods or native queries
        // For now, return a placeholder
        return 0.0;
    }
    
    /**
     * Get abandonment rate
     */
    public double getAbandonmentRate() {
        // TODO: Implement abandonment rate calculation
        return 0.0;
    }
}

