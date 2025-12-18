package com.bonyad.chatbot.service;

import com.bonyad.chatbot.model.dto.*;
import com.bonyad.chatbot.model.entity.ChatSession;
import com.bonyad.chatbot.model.enums.ConversationStep;
import com.bonyad.chatbot.model.enums.Language;
import com.bonyad.chatbot.model.enums.UserRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.File;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

@Slf4j
@Service
@RequiredArgsConstructor
public class FlowService {
    
    // Lock per user to prevent race conditions
    private final ConcurrentHashMap<Long, ReentrantLock> userLocks = new ConcurrentHashMap<>();
    
    // Track last processed message timestamp per user to skip old messages
    private final ConcurrentHashMap<Long, Long> lastProcessedTime = new ConcurrentHashMap<>();
    
    private ReentrantLock getUserLock(Long userId) {
        return userLocks.computeIfAbsent(userId, k -> new ReentrantLock());
    }
    
    /**
     * Clear user lock (for cleanup)
     */
    public void clearUserLock(Long userId) {
        userLocks.remove(userId);
        lastProcessedTime.remove(userId);
    }
    
    private final SessionService sessionService;
    private final TelegramService telegramService;
    private final BonyadApiService bonyadApiService;
    private final AnalyticsService analyticsService;
    
    @Value("${file.upload.temp-dir}")
    private String tempDir;
    
    /**
     * Process incoming Telegram update
     */
    @Transactional
    public void processUpdate(TelegramUpdate update) {
        TelegramMessage message = update.getMessage();
        TelegramCallbackQuery callbackQuery = update.getCallbackQuery();
        
        // Get user ID for locking
        Long userId = null;
        if (message != null && message.getFrom() != null) {
            userId = message.getFrom().getId();
        } else if (callbackQuery != null && callbackQuery.getFrom() != null) {
            userId = callbackQuery.getFrom().getId();
        }
        
        if (userId == null) {
            log.warn("Cannot process update without user ID");
            return;
        }
        
        // Skip old TEXT messages (older than 30 seconds) - happens when user deletes chat
        // NOTE: Don't skip callback queries - they reference old messages but the click is recent
        if (message != null && callbackQuery == null && message.getDate() != null) {
            long messageTimestamp = message.getDate() * 1000L; // Convert to milliseconds
            long currentTime = System.currentTimeMillis();
            long messageAge = currentTime - messageTimestamp;
            
            if (messageAge > 30000) { // 30 seconds
                log.debug("Skipping old text message (age: {}ms) for user {}", messageAge, userId);
                return;
            }
        }
        
        // Lock per user to prevent race conditions
        ReentrantLock lock = getUserLock(userId);
        if (!lock.tryLock()) {
            log.debug("Skipping update - another update is being processed for user {}", userId);
            return;
        }
        
        try {
            
            TelegramUser user = null;
            Long chatId = null;
            String text = null;
            String callbackData = null;
            String callbackQueryId = null;
            
            if (message != null) {
                user = message.getFrom();
                if (message.getChat() != null) {
                    chatId = message.getChat().getId();
                }
                text = message.getText();
                log.info("Received MESSAGE from user {}: '{}'", user != null ? user.getId() : "unknown", text);
            } else if (callbackQuery != null) {
                user = callbackQuery.getFrom();
                callbackQueryId = callbackQuery.getId();
                if (callbackQuery.getMessage() != null && callbackQuery.getMessage().getChat() != null) {
                    chatId = callbackQuery.getMessage().getChat().getId();
                }
                // Fallback: if chat is null in message, use user ID as chat ID (for private chats they're the same)
                if (chatId == null && user != null) {
                    chatId = user.getId();
                }
                callbackData = callbackQuery.getData();
                log.info("Received CALLBACK from user {}: '{}', callbackQueryId: {}", 
                    user != null ? user.getId() : "unknown", callbackData, callbackQueryId);
            }
            
            if (user == null || chatId == null) {
                log.warn("Invalid update: missing user or chat ID. User: {}, ChatId: {}", user, chatId);
                return;
            }
            
            // Get or create session
            ChatSession session = sessionService.getOrCreateSession(
                user.getId(), 
                user.getUsername()
            );
            
            log.info("Session state - ID: {}, currentStep: {}, language: {}, role: {}", 
                session.getId(), session.getCurrentStep(), session.getLanguage(), session.getRole());
            
            // Process based on current step
            if (callbackData != null && callbackQueryId != null) {
                // Answer the callback query first to remove loading indicator
                telegramService.answerCallbackQuery(callbackQueryId, null);
                handleCallback(session, chatId, callbackData);
            } else if (text != null) {
                handleTextMessage(session, chatId, text, message);
            } else if (message != null && message.getPhoto() != null && !message.getPhoto().isEmpty()) {
                handlePhoto(session, chatId, message);
            } else if (message != null && message.getDocument() != null) {
                handleDocument(session, chatId, message);
            } else {
                log.warn("Unhandled update type for session {}", session.getId());
            }
            
        } catch (Exception e) {
            log.error("Error processing update: {}", e.getMessage());
        } finally {
            lock.unlock();
        }
    }
    
    /**
     * Handle callback query (button clicks)
     */
    private void handleCallback(ChatSession session, Long chatId, String callbackData) {
        ConversationStep currentStep = session.getCurrentStep();
        log.info("handleCallback - currentStep: {}, callbackData: {}", currentStep, callbackData);
        
        // Handle callback data directly based on prefix, regardless of current step
        // This is more robust than relying solely on session state
        if (callbackData.startsWith("LANG_")) {
            log.info("Processing language selection callback: {}", callbackData);
            handleLanguageSelection(session, chatId, callbackData);
            return;
        }
        
        if (callbackData.startsWith("ROLE_")) {
            log.info("Processing role selection callback: {}", callbackData);
            handleRoleSelection(session, chatId, callbackData);
            return;
        }
        
        if (callbackData.equals("SKIP_PROFILE_IMAGE")) {
            log.info("Processing skip profile image callback");
            handleSkipProfileImage(session, chatId);
            return;
        }
        
        if (callbackData.equals("SKIP_CERTIFICATES")) {
            log.info("Processing skip certificates callback");
            handleCertificatesDone(session, chatId);
            return;
        }
        
        if (callbackData.startsWith("REGION_")) {
            log.info("Processing region selection callback: {}", callbackData);
            handleRegionSelection(session, chatId, callbackData);
            return;
        }
        
        // Fallback to step-based handling
        switch (currentStep) {
            case ASK_LANGUAGE -> {
                Map<String, String> keyboard = new HashMap<>();
                keyboard.put("العربية", "LANG_AR");
                keyboard.put("English", "LANG_EN");
                telegramService.sendMessage(chatId, 
                    "Please choose your language:\n\nيرجى اختيار لغتك:", keyboard);
            }
            case ASK_ROLE -> {
                Map<String, String> keyboard = new HashMap<>();
                if (session.getLanguage() == Language.AR) {
                    keyboard.put("مستخدم", "ROLE_USER");
                    keyboard.put("فني", "ROLE_TECHNICIAN");
                    telegramService.sendMessage(chatId, "اختر نوع حسابك:", keyboard);
                } else {
                    keyboard.put("User", "ROLE_USER");
                    keyboard.put("Technician", "ROLE_TECHNICIAN");
                    telegramService.sendMessage(chatId, "Choose your account type:", keyboard);
                }
            }
            default -> {
                log.warn("Unexpected callback '{}' for step: {}", callbackData, currentStep);
                telegramService.sendMessage(chatId, 
                    session.getLanguage() == Language.AR 
                        ? "يرجى استخدام الأزرار المقدمة." 
                        : "Please use the buttons provided.");
            }
        }
    }
    
    /**
     * Handle text message
     */
    private void handleTextMessage(ChatSession session, Long chatId, String text, TelegramMessage message) {
        // Check for /start command - always resets the session completely
        if (text != null && (text.equalsIgnoreCase("/start") || text.equalsIgnoreCase("start"))) {
            log.info("Received /start command - fully resetting session for user {}", session.getTelegramUserId());
            // Clear any stale state
            lastProcessedTime.put(chatId, System.currentTimeMillis());
            sessionService.resetSession(session);
            // Update local reference
            session.setCurrentStep(ConversationStep.WELCOME);
            session.setRole(null);
            session.setLanguage(Language.AR);
            handleWelcome(session, chatId);
            return;
        }
        
        ConversationStep currentStep = session.getCurrentStep();
        log.info("handleTextMessage - currentStep: {}, text: '{}'", currentStep, text);
        
        switch (currentStep) {
            case WELCOME -> handleWelcome(session, chatId);
            case ASK_LANGUAGE -> {
                // User sent text instead of clicking button - show buttons again
                Map<String, String> keyboard = new HashMap<>();
                keyboard.put("العربية", "LANG_AR");
                keyboard.put("English", "LANG_EN");
                String langMessage = session.getLanguage() == Language.AR 
                    ? "يرجى استخدام الأزرار أدناه لاختيار اللغة:\n\nPlease use the buttons below to choose your language:"
                    : "Please use the buttons below to choose your language:\n\nيرجى استخدام الأزرار أدناه لاختيار اللغة:";
                telegramService.sendMessage(chatId, langMessage, keyboard);
            }
            case ASK_ROLE -> {
                // User sent text instead of clicking button - show buttons again
                Map<String, String> keyboard = new HashMap<>();
                if (session.getLanguage() == Language.AR) {
                    keyboard.put("مستخدم", "ROLE_USER");
                    keyboard.put("فني", "ROLE_TECHNICIAN");
                    telegramService.sendMessage(chatId, "يرجى استخدام الأزرار أدناه لاختيار نوع الحساب:", keyboard);
                } else {
                    keyboard.put("User", "ROLE_USER");
                    keyboard.put("Technician", "ROLE_TECHNICIAN");
                    telegramService.sendMessage(chatId, "Please use the buttons below to choose your account type:", keyboard);
                }
            }
            case ASK_NAME -> handleNameInput(session, chatId, text);
            case ASK_PHONE -> handlePhoneInput(session, chatId, text);
            case ASK_PASSWORD -> handlePasswordInput(session, chatId, text);
            case ASK_EMAIL -> handleEmailInput(session, chatId, text);
            case ASK_EXPERIENCE -> handleExperienceInput(session, chatId, text);
            case ASK_REGION -> {
                // User sent text instead of clicking button - show region buttons again
                String regionPrompt = session.getLanguage() == Language.AR 
                    ? "يرجى اختيار منطقة من الأزرار أدناه:" 
                    : "Please select a region from the buttons below:";
                telegramService.sendMessage(chatId, regionPrompt);
                showRegionSelection(session, chatId);
            }
            case ASK_PROFILE_IMAGE -> {
                // Allow text "skip" to skip profile image
                if (text != null && (text.equalsIgnoreCase("skip") || text.equalsIgnoreCase("تخطي"))) {
                    handleSkipProfileImage(session, chatId);
                } else {
                    // Re-show the prompt with skip button
                    Map<String, String> keyboard = new HashMap<>();
                    if (session.getLanguage() == Language.AR) {
                        keyboard.put("تخطي ➡️", "SKIP_PROFILE_IMAGE");
                        telegramService.sendMessage(chatId, 
                            "يرجى إرسال صورة أو اضغط 'تخطي' للمتابعة.", keyboard);
                    } else {
                        keyboard.put("Skip ➡️", "SKIP_PROFILE_IMAGE");
                        telegramService.sendMessage(chatId, 
                            "Please send an image or press 'Skip' to continue.", keyboard);
                    }
                }
            }
            case VERIFY_OTP -> handleOTPInput(session, chatId, text);
            case ASK_CERTIFICATES -> {
                if (text != null && (text.equalsIgnoreCase("done") || text.equalsIgnoreCase("تم") ||
                                     text.equalsIgnoreCase("skip") || text.equalsIgnoreCase("تخطي"))) {
                    handleCertificatesDone(session, chatId);
                } else {
                    // Re-show the prompt with skip button
                    Map<String, String> keyboard = new HashMap<>();
                    if (session.getLanguage() == Language.AR) {
                        keyboard.put("تخطي ➡️", "SKIP_CERTIFICATES");
                        telegramService.sendMessage(chatId, 
                            "يرجى إرسال شهادة أو اكتب 'تم' أو اضغط 'تخطي' للمتابعة.", keyboard);
                    } else {
                        keyboard.put("Skip ➡️", "SKIP_CERTIFICATES");
                        telegramService.sendMessage(chatId, 
                            "Please send a certificate, type 'done', or press 'Skip' to continue.", keyboard);
                    }
                }
            }
            default -> {
                log.warn("Unexpected text message for step: {}", currentStep);
                // For unknown steps, try to show welcome again
                if (currentStep == null || currentStep == ConversationStep.WELCOME) {
                    handleWelcome(session, chatId);
                } else {
                    telegramService.sendMessage(chatId, 
                        session.getLanguage() == Language.AR 
                            ? "يرجى استخدام الأزرار المقدمة." 
                            : "Please use the buttons provided.");
                }
            }
        }
    }
    
    /**
     * Handle photo message
     */
    private void handlePhoto(ChatSession session, Long chatId, TelegramMessage message) {
        ConversationStep currentStep = session.getCurrentStep();
        
        if (currentStep == ConversationStep.ASK_PROFILE_IMAGE) {
            // Get the largest photo
            String fileId = message.getPhoto().get(message.getPhoto().size() - 1).getFileId();
            File downloadedFile = telegramService.downloadFile(fileId, tempDir);
            
            if (downloadedFile != null) {
                sessionService.saveCollectedData(session, "profileImageFileId", fileId);
                sessionService.saveTempFiles(session, downloadedFile.getAbsolutePath());
                
                try {
                    analyticsService.trackStepCompletion(session, ConversationStep.ASK_PROFILE_IMAGE);
                } catch (Exception e) {
                    log.warn("Analytics tracking failed: {}", e.getMessage());
                }
                
                // Move to certificates step
                sessionService.updateSessionStep(session, ConversationStep.ASK_CERTIFICATES);
                session.setCurrentStep(ConversationStep.ASK_CERTIFICATES);
                
                // Show certificates prompt with skip option
                Map<String, String> keyboard = new HashMap<>();
                if (session.getLanguage() == Language.AR) {
                    keyboard.put("تخطي ➡️", "SKIP_CERTIFICATES");
                    telegramService.sendMessage(chatId, 
                        "✅ تم استلام صورة الملف الشخصي.\n\nيرجى إرسال شهاداتك (اختياري):\nأو اضغط 'تخطي' للمتابعة.\nاكتب 'تم' عند الانتهاء.", 
                        keyboard);
                } else {
                    keyboard.put("Skip ➡️", "SKIP_CERTIFICATES");
                    telegramService.sendMessage(chatId, 
                        "✅ Profile image received.\n\nPlease send your certificates (optional):\nOr press 'Skip' to continue.\nType 'done' when finished.", 
                        keyboard);
                }
            } else {
                telegramService.sendMessage(chatId, 
                    session.getLanguage() == Language.AR 
                        ? "فشل تحميل الصورة. يرجى المحاولة مرة أخرى." 
                        : "Failed to download image. Please try again.");
            }
        } else {
            telegramService.sendMessage(chatId, 
                session.getLanguage() == Language.AR 
                    ? "يرجى إرسال رسالة نصية أو استخدام الأزرار." 
                    : "Please send a text message or use the buttons.");
        }
    }
    
    /**
     * Handle skipping profile image upload
     */
    private void handleSkipProfileImage(ChatSession session, Long chatId) {
        log.info("User skipped profile image upload");
        
        // Track step as skipped
        try {
            analyticsService.trackStepCompletion(session, ConversationStep.ASK_PROFILE_IMAGE);
        } catch (Exception e) {
            log.warn("Analytics tracking failed: {}", e.getMessage());
        }
        
        // Move to certificates step
        sessionService.updateSessionStep(session, ConversationStep.ASK_CERTIFICATES);
        session.setCurrentStep(ConversationStep.ASK_CERTIFICATES);
        
        // Show certificates prompt with skip option
        Map<String, String> keyboard = new HashMap<>();
        if (session.getLanguage() == Language.AR) {
            keyboard.put("تخطي ➡️", "SKIP_CERTIFICATES");
            telegramService.sendMessage(chatId, 
                "يرجى إرسال شهاداتك (اختياري):\n\nأو اضغط 'تخطي' للمتابعة بدون شهادات.\nاكتب 'تم' عند الانتهاء من إرسال الشهادات.", 
                keyboard);
        } else {
            keyboard.put("Skip ➡️", "SKIP_CERTIFICATES");
            telegramService.sendMessage(chatId, 
                "Please send your certificates (optional):\n\nOr press 'Skip' to continue without certificates.\nType 'done' when finished sending certificates.", 
                keyboard);
        }
    }
    
    /**
     * Handle document message (including images sent as files)
     */
    private void handleDocument(ChatSession session, Long chatId, TelegramMessage message) {
        ConversationStep currentStep = session.getCurrentStep();
        String mimeType = message.getDocument().getMimeType();
        
        // Handle profile image sent as document/file
        if (currentStep == ConversationStep.ASK_PROFILE_IMAGE) {
            // Check if it's an image
            if (mimeType != null && mimeType.startsWith("image/")) {
                String fileId = message.getDocument().getFileId();
                File downloadedFile = telegramService.downloadFile(fileId, tempDir);
                
                if (downloadedFile != null) {
                    sessionService.saveCollectedData(session, "profileImageFileId", fileId);
                    sessionService.saveTempFiles(session, downloadedFile.getAbsolutePath());
                    
                    try {
                        analyticsService.trackStepCompletion(session, ConversationStep.ASK_PROFILE_IMAGE);
                    } catch (Exception e) {
                        log.warn("Analytics tracking failed: {}", e.getMessage());
                    }
                    
                    // Move to certificates step
                    sessionService.updateSessionStep(session, ConversationStep.ASK_CERTIFICATES);
                    session.setCurrentStep(ConversationStep.ASK_CERTIFICATES);
                    
                    // Show certificates prompt with skip option
                    Map<String, String> keyboard = new HashMap<>();
                    if (session.getLanguage() == Language.AR) {
                        keyboard.put("تخطي ➡️", "SKIP_CERTIFICATES");
                        telegramService.sendMessage(chatId, 
                            "✅ تم استلام صورة الملف الشخصي.\n\nيرجى إرسال شهاداتك (اختياري):\nأو اضغط 'تخطي' للمتابعة.", 
                            keyboard);
                    } else {
                        keyboard.put("Skip ➡️", "SKIP_CERTIFICATES");
                        telegramService.sendMessage(chatId, 
                            "✅ Profile image received.\n\nPlease send your certificates (optional):\nOr press 'Skip' to continue.", 
                            keyboard);
                    }
                } else {
                    telegramService.sendMessage(chatId, 
                        session.getLanguage() == Language.AR 
                            ? "فشل تحميل الصورة. يرجى المحاولة مرة أخرى." 
                            : "Failed to download image. Please try again.");
                }
            } else {
                telegramService.sendMessage(chatId, 
                    session.getLanguage() == Language.AR 
                        ? "يرجى إرسال صورة (jpg, png, etc)." 
                        : "Please send an image file (jpg, png, etc).");
            }
        } else if (currentStep == ConversationStep.ASK_CERTIFICATES) {
            String fileId = message.getDocument().getFileId();
            File downloadedFile = telegramService.downloadFile(fileId, tempDir);
            
            if (downloadedFile != null) {
                // Get existing certificates list or create new one
                @SuppressWarnings("unchecked")
                List<String> certificates = (List<String>) sessionService.getCollectedDataValue(
                    session, "certificates", List.class);
                if (certificates == null) {
                    certificates = new java.util.ArrayList<>();
                }
                certificates.add(downloadedFile.getAbsolutePath());
                sessionService.saveCollectedData(session, "certificates", certificates);
                sessionService.saveTempFiles(session, downloadedFile.getAbsolutePath());
                
                // Show confirmation with skip option
                Map<String, String> keyboard = new HashMap<>();
                if (session.getLanguage() == Language.AR) {
                    keyboard.put("تم ✅", "SKIP_CERTIFICATES");
                    telegramService.sendMessage(chatId, 
                        "✅ تم استلام الشهادة. أرسل شهادة أخرى أو اضغط 'تم' للمتابعة.", keyboard);
                } else {
                    keyboard.put("Done ✅", "SKIP_CERTIFICATES");
                    telegramService.sendMessage(chatId, 
                        "✅ Certificate received. Send another certificate or press 'Done' to continue.", keyboard);
                }
            } else {
                telegramService.sendMessage(chatId, 
                    session.getLanguage() == Language.AR 
                        ? "فشل تحميل المستند. يرجى المحاولة مرة أخرى." 
                        : "Failed to download document. Please try again.");
            }
        } else {
            telegramService.sendMessage(chatId, 
                session.getLanguage() == Language.AR 
                    ? "يرجى إرسال رسالة نصية أو استخدام الأزرار." 
                    : "Please send a text message or use the buttons.");
        }
    }
    
    /**
     * Handle welcome step
     */
    private void handleWelcome(ChatSession session, Long chatId) {
        log.info("handleWelcome - starting welcome flow for session {}", session.getId());
        
        // Track analytics (in separate transaction - won't affect main flow if it fails)
        try {
            analyticsService.trackStepCompletion(session, ConversationStep.WELCOME);
        } catch (Exception e) {
            log.warn("Analytics tracking failed, continuing with flow: {}", e.getMessage());
        }
        
        // Update step to ASK_LANGUAGE
        sessionService.updateSessionStep(session, ConversationStep.ASK_LANGUAGE);
        session.setCurrentStep(ConversationStep.ASK_LANGUAGE); // Also update in-memory
        
        log.info("Updated session step to ASK_LANGUAGE, sending language selection message");
        
        Map<String, String> keyboard = new HashMap<>();
        keyboard.put("العربية", "LANG_AR");
        keyboard.put("English", "LANG_EN");
        
        telegramService.sendMessage(chatId, 
            "Welcome to Bonyad! Please choose your language:\n\nمرحباً بك في بُنْياد! يرجى اختيار لغتك:", 
            keyboard);
    }
    
    /**
     * Handle language selection
     */
    private void handleLanguageSelection(ChatSession session, Long chatId, String callbackData) {
        log.info("handleLanguageSelection - callbackData: {}", callbackData);
        
        Language selectedLanguage = callbackData.equals("LANG_AR") ? Language.AR : Language.EN;
        log.info("Selected language: {}", selectedLanguage);
        
        // Update language
        sessionService.updateSessionLanguage(session, selectedLanguage);
        session.setLanguage(selectedLanguage); // Also update in-memory for immediate use
        
        // Track analytics (in separate transaction - won't affect main flow if it fails)
        try {
            analyticsService.trackStepCompletion(session, ConversationStep.ASK_LANGUAGE);
        } catch (Exception e) {
            log.warn("Analytics tracking failed, continuing with flow: {}", e.getMessage());
        }
        
        // Update step to ASK_ROLE
        sessionService.updateSessionStep(session, ConversationStep.ASK_ROLE);
        session.setCurrentStep(ConversationStep.ASK_ROLE); // Also update in-memory
        
        log.info("Updated session step to ASK_ROLE, sending role selection message");
        
        Map<String, String> keyboard = new HashMap<>();
        if (selectedLanguage == Language.AR) {
            keyboard.put("مستخدم", "ROLE_USER");
            keyboard.put("فني", "ROLE_TECHNICIAN");
            telegramService.sendMessage(chatId, "اختر نوع حسابك:", keyboard);
        } else {
            keyboard.put("User", "ROLE_USER");
            keyboard.put("Technician", "ROLE_TECHNICIAN");
            telegramService.sendMessage(chatId, "Choose your account type:", keyboard);
        }
    }
    
    /**
     * Handle role selection
     */
    private void handleRoleSelection(ChatSession session, Long chatId, String callbackData) {
        log.info("handleRoleSelection - callbackData: {}", callbackData);
        
        UserRole selectedRole = callbackData.equals("ROLE_USER") ? UserRole.USER : UserRole.TECHNICIAN;
        log.info("Selected role: {}", selectedRole);
        
        // Update role
        sessionService.updateSessionRole(session, selectedRole);
        session.setRole(selectedRole); // Also update in-memory
        
        // Save role to collected data
        try {
            sessionService.saveCollectedData(session, "role", selectedRole.name());
        } catch (Exception e) {
            log.warn("Failed to save collected data, continuing: {}", e.getMessage());
        }
        
        // Track analytics (in separate transaction)
        try {
            analyticsService.trackRegistrationStart(session, selectedRole);
            analyticsService.trackStepCompletion(session, ConversationStep.ASK_ROLE);
        } catch (Exception e) {
            log.warn("Analytics tracking failed, continuing with flow: {}", e.getMessage());
        }
        
        // Update step to ASK_NAME
        sessionService.updateSessionStep(session, ConversationStep.ASK_NAME);
        session.setCurrentStep(ConversationStep.ASK_NAME); // Also update in-memory
        
        log.info("Updated session step to ASK_NAME, sending name prompt");
        
        String message = session.getLanguage() == Language.AR 
            ? "ما اسمك؟" 
            : "What is your name?";
        telegramService.sendMessage(chatId, message);
    }
    
    /**
     * Handle name input
     */
    private void handleNameInput(ChatSession session, Long chatId, String name) {
        if (name == null || name.trim().isEmpty()) {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "يرجى إدخال اسم صحيح." 
                : "Please enter a valid name.";
            telegramService.sendMessage(chatId, errorMsg);
            return;
        }
        
        sessionService.saveCollectedData(session, "name", name.trim());
        analyticsService.trackStepCompletion(session, ConversationStep.ASK_NAME);
        
        sessionService.updateSessionStep(session, ConversationStep.ASK_PHONE);
        
        String message = session.getLanguage() == Language.AR 
            ? "ما رقم هاتفك؟" 
            : "What is your phone number?";
        telegramService.sendMessage(chatId, message);
    }
    
    /**
     * Handle phone input
     */
    private void handlePhoneInput(ChatSession session, Long chatId, String phone) {
        // Basic phone validation
        String cleanPhone = phone.replaceAll("[^0-9+]", "");
        if (cleanPhone.length() < 10) {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "يرجى إدخال رقم هاتف صحيح." 
                : "Please enter a valid phone number.";
            telegramService.sendMessage(chatId, errorMsg);
            return;
        }
        
        sessionService.saveCollectedData(session, "phone", cleanPhone);
        analyticsService.trackStepCompletion(session, ConversationStep.ASK_PHONE);
        
        sessionService.updateSessionStep(session, ConversationStep.ASK_PASSWORD);
        
        String message = session.getLanguage() == Language.AR 
            ? "اختر كلمة مرورك:" 
            : "Choose your password:";
        telegramService.sendMessage(chatId, message);
    }
    
    /**
     * Handle password input
     */
    private void handlePasswordInput(ChatSession session, Long chatId, String password) {
        if (password == null || password.length() < 6) {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "كلمة المرور يجب أن تكون 6 أحرف على الأقل." 
                : "Password must be at least 6 characters.";
            telegramService.sendMessage(chatId, errorMsg);
            return;
        }
        
        sessionService.saveCollectedData(session, "password", password);
        analyticsService.trackStepCompletion(session, ConversationStep.ASK_PASSWORD);
        
        // If technician, ask for email next
        if (session.getRole() == UserRole.TECHNICIAN) {
            sessionService.updateSessionStep(session, ConversationStep.ASK_EMAIL);
            String message = session.getLanguage() == Language.AR 
                ? "ما بريدك الإلكتروني؟" 
                : "What is your email?";
            telegramService.sendMessage(chatId, message);
        } else {
            // For regular users, proceed to registration
            proceedToRegistration(session, chatId);
        }
    }
    
    /**
     * Handle email input
     */
    private void handleEmailInput(ChatSession session, Long chatId, String email) {
        // Basic email validation
        if (email == null || !email.matches("^[A-Za-z0-9+_.-]+@(.+)$")) {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "يرجى إدخال بريد إلكتروني صحيح." 
                : "Please enter a valid email address.";
            telegramService.sendMessage(chatId, errorMsg);
            return;
        }
        
        sessionService.saveCollectedData(session, "email", email);
        analyticsService.trackStepCompletion(session, ConversationStep.ASK_EMAIL);
        
        sessionService.updateSessionStep(session, ConversationStep.ASK_EXPERIENCE);
        session.setCurrentStep(ConversationStep.ASK_EXPERIENCE);
        
        String message = session.getLanguage() == Language.AR 
            ? "كم سنة من الخبرة لديك؟" 
            : "How many years of experience do you have?";
        telegramService.sendMessage(chatId, message);
    }
    
    /**
     * Handle experience input
     */
    private void handleExperienceInput(ChatSession session, Long chatId, String experience) {
        try {
            int years = Integer.parseInt(experience);
            sessionService.saveCollectedData(session, "experience", years);
            analyticsService.trackStepCompletion(session, ConversationStep.ASK_EXPERIENCE);
            
            // Move to region selection
            sessionService.updateSessionStep(session, ConversationStep.ASK_REGION);
            session.setCurrentStep(ConversationStep.ASK_REGION);
            
            // Fetch regions from Bonyad and show as buttons
            showRegionSelection(session, chatId);
            
        } catch (NumberFormatException e) {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "يرجى إدخال رقم صحيح." 
                : "Please enter a valid number.";
            telegramService.sendMessage(chatId, errorMsg);
        }
    }
    
    /**
     * Show region selection buttons
     */
    private void showRegionSelection(ChatSession session, Long chatId) {
        Map<String, Object> regionsResult = bonyadApiService.getRegions();
        
        if (Boolean.TRUE.equals(regionsResult.get("success"))) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> regions = (List<Map<String, Object>>) regionsResult.get("regions");
            
            if (regions != null && !regions.isEmpty()) {
                Map<String, String> keyboard = new LinkedHashMap<>(); // LinkedHashMap to preserve order
                
                for (Map<String, Object> region : regions) {
                    Long regionId = (Long) region.get("id");
                    String nameAr = (String) region.get("nameAr");
                    String nameEn = (String) region.get("nameEn");
                    
                    // Use Arabic or English name based on user's language
                    String displayName = session.getLanguage() == Language.AR ? nameAr : nameEn;
                    String callbackData = "REGION_" + regionId;
                    
                    keyboard.put(displayName, callbackData);
                }
                
                String message = session.getLanguage() == Language.AR 
                    ? "اختر منطقة عملك:" 
                    : "Select your working region:";
                
                telegramService.sendMessage(chatId, message, keyboard);
            } else {
                // No regions available, skip to profile image
                log.warn("No regions returned from Bonyad, skipping region selection");
                moveToProfileImageStep(session, chatId);
            }
        } else {
            // Error fetching regions, log and skip
            String errorMsg = regionsResult.getOrDefault("error", "Unknown error").toString();
            log.error("Failed to fetch regions: {}", errorMsg);
            
            // Show error but continue with registration
            String message = session.getLanguage() == Language.AR 
                ? "لم نتمكن من تحميل المناطق. سنستمر بدون اختيار منطقة." 
                : "Could not load regions. We'll continue without region selection.";
            telegramService.sendMessage(chatId, message);
            
            moveToProfileImageStep(session, chatId);
        }
    }
    
    /**
     * Handle region selection callback
     */
    private void handleRegionSelection(ChatSession session, Long chatId, String callbackData) {
        // Extract region ID from callback data (e.g., "REGION_1" -> 1)
        String regionIdStr = callbackData.replace("REGION_", "");
        
        try {
            Long regionId = Long.parseLong(regionIdStr);
            log.info("User selected region ID: {}", regionId);
            
            // Save selected region as a list (Bonyad expects regionIds as array)
            List<Long> regionIds = List.of(regionId);
            sessionService.saveCollectedData(session, "regionIds", regionIds);
            
            analyticsService.trackStepCompletion(session, ConversationStep.ASK_REGION);
            
            // Move to profile image step
            moveToProfileImageStep(session, chatId);
            
        } catch (NumberFormatException e) {
            log.error("Invalid region ID in callback: {}", callbackData);
            showRegionSelection(session, chatId); // Re-show region selection
        }
    }
    
    /**
     * Move to profile image step
     */
    private void moveToProfileImageStep(ChatSession session, Long chatId) {
        sessionService.updateSessionStep(session, ConversationStep.ASK_PROFILE_IMAGE);
        session.setCurrentStep(ConversationStep.ASK_PROFILE_IMAGE);
        
        // Show profile image prompt with skip option
        Map<String, String> keyboard = new HashMap<>();
        if (session.getLanguage() == Language.AR) {
            keyboard.put("تخطي ➡️", "SKIP_PROFILE_IMAGE");
            telegramService.sendMessage(chatId, 
                "يرجى إرسال صورة ملفك الشخصي (اختياري):\n\nأو اضغط 'تخطي' للمتابعة بدون صورة.", 
                keyboard);
        } else {
            keyboard.put("Skip ➡️", "SKIP_PROFILE_IMAGE");
            telegramService.sendMessage(chatId, 
                "Please send your profile image (optional):\n\nOr press 'Skip' to continue without an image.", 
                keyboard);
        }
    }
    
    /**
     * Handle certificates done
     */
    private void handleCertificatesDone(ChatSession session, Long chatId) {
        analyticsService.trackStepCompletion(session, ConversationStep.ASK_CERTIFICATES);
        proceedToRegistration(session, chatId);
    }
    
    /**
     * Handle OTP input
     */
    private void handleOTPInput(ChatSession session, Long chatId, String otp) {
        String phone = sessionService.getCollectedDataValue(session, "phone", String.class);
        
        if (phone == null) {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "خطأ: لم يتم العثور على رقم الهاتف. يرجى البدء من جديد بإرسال /start" 
                : "Error: Phone number not found. Please start over by sending /start";
            telegramService.sendMessage(chatId, errorMsg);
            return;
        }
        
        // Get role for OTP verification - Bonyad backend requires role
        String role = session.getRole() != null ? session.getRole().name() : "USER";
        log.info("Verifying OTP for phone: {}, role: {}", phone, role);
        
        Map<String, Object> verifyResult = bonyadApiService.verifyOTP(phone, otp, role);
        
        if (Boolean.TRUE.equals(verifyResult.get("success"))) {
            analyticsService.trackOTPVerification(session, true);
            analyticsService.trackStepCompletion(session, ConversationStep.VERIFY_OTP);
            
            // Save auth token and user ID
            if (verifyResult.containsKey("token")) {
                sessionService.saveAuthToken(session, (String) verifyResult.get("token"));
            }
            if (verifyResult.containsKey("userId")) {
                sessionService.saveBonyadUserId(session, ((Number) verifyResult.get("userId")).longValue());
            }
            
            analyticsService.trackRegistrationComplete(session);
            
            // If technician, proceed to onboarding
            if (session.getRole() == UserRole.TECHNICIAN) {
                sessionService.updateSessionStep(session, ConversationStep.ONBOARDING_REGIONS);
                String message = session.getLanguage() == Language.AR 
                    ? "✅ تم التسجيل بنجاح! الآن دعنا نكمل ملفك الشخصي." 
                    : "✅ Registration successful! Now let's complete your profile.";
                telegramService.sendMessage(chatId, message);
                // TODO: Continue with technician onboarding flow
            } else {
                sessionService.completeSession(session);
                analyticsService.trackCompletion(session);
                
                String message = session.getLanguage() == Language.AR 
                    ? "✅ تم التسجيل بنجاح! مرحباً بك في بُنْياد." 
                    : "✅ Registration successful! Welcome to Bonyad.";
                telegramService.sendMessage(chatId, message);
            }
        } else {
            analyticsService.trackOTPVerification(session, false);
            
            String errorCode = verifyResult.getOrDefault("errorCode", "UNKNOWN").toString();
            String errorEn = verifyResult.getOrDefault("errorEn", verifyResult.getOrDefault("error", "Unknown error")).toString();
            String errorAr = verifyResult.getOrDefault("errorAr", errorEn).toString();
            log.error("OTP verification failed - code: {}, errorEn: {}, errorAr: {}", errorCode, errorEn, errorAr);
            
            String errorMsg = getOTPErrorMessage(session, errorCode, errorEn, errorAr);
            telegramService.sendMessage(chatId, errorMsg);
        }
    }
    
    /**
     * Get user-friendly error message for OTP verification errors
     */
    private String getOTPErrorMessage(ChatSession session, String errorCode, String errorEn, String errorAr) {
        boolean isArabic = session.getLanguage() == Language.AR;
        String lowerDetails = errorEn.toLowerCase();
        
        // Use Bonyad error message if it's a known error code with message
        if (!errorCode.equals("UNKNOWN") && !errorCode.startsWith("HTTP_") && 
            errorEn != null && !errorEn.equals("Unknown error")) {
            return isArabic 
                ? "❌ " + errorAr 
                : "❌ " + errorEn;
        }
        
        // Check for expired OTP
        if (lowerDetails.contains("expired") || lowerDetails.contains("منتهية")) {
            return isArabic 
                ? "⏰ انتهت صلاحية رمز التحقق. يرجى طلب رمز جديد." 
                : "⏰ Verification code has expired. Please request a new code.";
        }
        
        // Check for invalid OTP
        if (lowerDetails.contains("invalid") || lowerDetails.contains("incorrect") || 
            lowerDetails.contains("wrong") || lowerDetails.contains("غير صحيح")) {
            return isArabic 
                ? "❌ رمز التحقق غير صحيح. يرجى التحقق من الرمز والمحاولة مرة أخرى." 
                : "❌ Invalid verification code. Please check the code and try again.";
        }
        
        // Check for too many attempts
        if (lowerDetails.contains("too many") || lowerDetails.contains("attempts") || 
            lowerDetails.contains("blocked") || lowerDetails.contains("محاولات")) {
            return isArabic 
                ? "🚫 تم تجاوز الحد الأقصى للمحاولات. يرجى الانتظار قليلاً ثم المحاولة مرة أخرى." 
                : "🚫 Too many attempts. Please wait a moment and try again.";
        }
        
        // Check for user not found
        if (lowerDetails.contains("not found") || lowerDetails.contains("does not exist") || 
            lowerDetails.contains("غير موجود")) {
            return isArabic 
                ? "❌ المستخدم غير موجود. يرجى التسجيل أولاً." 
                : "❌ User not found. Please register first.";
        }
        
        // Generic fallback
        return isArabic 
            ? "❌ رمز التحقق غير صحيح. يرجى المحاولة مرة أخرى." 
            : "❌ Invalid verification code. Please try again.";
    }
    
    /**
     * Proceed to registration after collecting basic data.
     * Note: Bonyad backend sends OTP automatically after successful registration.
     */
    private void proceedToRegistration(ChatSession session, Long chatId) {
        Map<String, Object> collectedData = sessionService.getCollectedData(session);
        log.info("Proceeding to registration for user {}", session.getTelegramUserId());
        
        // Prepare registration data
        Map<String, Object> registrationData = new HashMap<>();
        registrationData.put("name", collectedData.get("name"));
        registrationData.put("phone", collectedData.get("phone"));
        registrationData.put("password", collectedData.get("password"));
        registrationData.put("role", session.getRole().name());
        
        if (session.getRole() == UserRole.TECHNICIAN) {
            registrationData.put("email", collectedData.get("email"));
            registrationData.put("experience", collectedData.get("experience"));
            
            // Add regionIds if selected
            if (collectedData.containsKey("regionIds")) {
                registrationData.put("regionIds", collectedData.get("regionIds"));
                log.info("Including regionIds in registration: {}", collectedData.get("regionIds"));
            }
        }
        
        // Add profile image path if uploaded (from temp files)
        String tempFilesJson = session.getTempFiles();
        if (tempFilesJson != null && !tempFilesJson.isEmpty() && !tempFilesJson.equals("{}")) {
            try {
                // Get the first temp file as profile image
                @SuppressWarnings("unchecked")
                java.util.List<String> tempFiles = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(tempFilesJson, java.util.List.class);
                if (tempFiles != null && !tempFiles.isEmpty()) {
                    registrationData.put("profileImagePath", tempFiles.get(0));
                    log.info("Including profile image: {}", tempFiles.get(0));
                    
                    // If there are more files, they are certificates
                    if (tempFiles.size() > 1) {
                        registrationData.put("certificatePaths", tempFiles.subList(1, tempFiles.size()));
                        log.info("Including {} certificates", tempFiles.size() - 1);
                    }
                }
            } catch (Exception e) {
                log.warn("Could not parse temp files: {}", e.getMessage());
            }
        }
        
        // Also check for certificates list in collected data
        if (collectedData.containsKey("certificates")) {
            @SuppressWarnings("unchecked")
            java.util.List<String> certificates = (java.util.List<String>) collectedData.get("certificates");
            if (certificates != null && !certificates.isEmpty()) {
                registrationData.put("certificatePaths", certificates);
                log.info("Including {} certificates from collected data", certificates.size());
            }
        }
        
        // Call Bonyad API to register
        // Note: Bonyad backend sends OTP automatically after successful registration
        Map<String, Object> registerResult = bonyadApiService.registerUser(registrationData);
        
        if (Boolean.TRUE.equals(registerResult.get("success"))) {
            // Registration successful - OTP is sent automatically by Bonyad backend
            sessionService.updateSessionStep(session, ConversationStep.VERIFY_OTP);
            session.setCurrentStep(ConversationStep.VERIFY_OTP);
            
            String message = session.getLanguage() == Language.AR 
                ? "تم التسجيل بنجاح! تم إرسال رمز التحقق إلى هاتفك. يرجى إدخال الرمز:" 
                : "Registration successful! Verification code sent to your phone. Please enter the code:";
            telegramService.sendMessage(chatId, message);
            
            log.info("User registered successfully, waiting for OTP verification");
        } else {
            String errorCode = registerResult.getOrDefault("errorCode", "UNKNOWN").toString();
            String errorEn = registerResult.getOrDefault("errorEn", registerResult.getOrDefault("error", "Unknown error")).toString();
            String errorAr = registerResult.getOrDefault("errorAr", errorEn).toString();
            log.error("Registration failed - code: {}, errorEn: {}, errorAr: {}", errorCode, errorEn, errorAr);
            
            // Use Bonyad's error message if available, otherwise fall back to our messages
            String errorMsg = getRegistrationErrorMessage(session, errorCode, errorEn, errorAr);
            
            telegramService.sendMessage(chatId, errorMsg);
            analyticsService.trackError(session, "REGISTRATION_FAILED", errorCode + ": " + errorEn);
        }
    }
    
    /**
     * Get user-friendly error message for registration errors.
     * Uses Bonyad backend's bilingual error messages when available.
     */
    private String getRegistrationErrorMessage(ChatSession session, String errorCode, String errorEn, String errorAr) {
        boolean isArabic = session.getLanguage() == Language.AR;
        
        // Use Bonyad's error messages for known error codes
        return switch (errorCode) {
            // Bonyad backend error codes
            case "USER_ALREADY_EXISTS" -> isArabic 
                ? "❌ " + errorAr 
                : "❌ " + errorEn;
                
            case "USER_ALREADY_EXISTS_PENDING" -> isArabic 
                ? "⏳ " + errorAr 
                : "⏳ " + errorEn;
                
            case "EMAIL_ALREADY_EXISTS" -> isArabic 
                ? "❌ " + errorAr 
                : "❌ " + errorEn;
                
            case "EMAIL_ALREADY_EXISTS_PENDING" -> isArabic 
                ? "⏳ " + errorAr 
                : "⏳ " + errorEn;
                
            case "NAME_REQUIRED" -> isArabic 
                ? "❌ " + errorAr 
                : "❌ " + errorEn;
                
            case "PHONE_NUMBER_REQUIRED" -> isArabic 
                ? "❌ " + errorAr 
                : "❌ " + errorEn;
                
            case "PASSWORD_REQUIRED" -> isArabic 
                ? "❌ " + errorAr 
                : "❌ " + errorEn;
                
            case "ROLE_REQUIRED" -> isArabic 
                ? "❌ " + errorAr 
                : "❌ " + errorEn;
                
            case "EMAIL_REQUIRED" -> isArabic 
                ? "❌ " + errorAr 
                : "❌ " + errorEn;
                
            case "INVALID_ROLE" -> isArabic 
                ? "❌ " + errorAr 
                : "❌ " + errorEn;
                
            case "REGIONS_NOT_FOUND" -> isArabic 
                ? "❌ " + errorAr 
                : "❌ " + errorEn;
                
            case "REGISTRATION_ERROR" -> isArabic 
                ? "❌ " + errorAr 
                : "❌ " + errorEn;
                
            // Generic fallback cases
            case "PHONE_ALREADY_EXISTS" -> isArabic 
                ? "❌ رقم الهاتف مسجل بالفعل. يرجى استخدام رقم آخر أو تسجيل الدخول." 
                : "❌ This phone number is already registered. Please use a different number or login.";
                
            case "PENDING_VERIFICATION" -> isArabic 
                ? "⏳ الحساب موجود ولكنه في انتظار التحقق. يرجى إدخال رمز التحقق المرسل سابقاً." 
                : "⏳ Account exists but pending verification. Please enter the verification code sent earlier.";
                
            case "INVALID_PHONE" -> isArabic 
                ? "❌ رقم الهاتف غير صالح. يرجى إدخال رقم هاتف صحيح." 
                : "❌ Invalid phone number. Please enter a valid phone number.";
                
            case "WEAK_PASSWORD" -> isArabic 
                ? "❌ كلمة المرور ضعيفة. يرجى اختيار كلمة مرور أقوى (على الأقل 6 أحرف)." 
                : "❌ Password is too weak. Please choose a stronger password (at least 6 characters).";
                
            case "HTTP_400" -> isArabic 
                ? "❌ البيانات المدخلة غير صحيحة. يرجى المحاولة مرة أخرى." 
                : "❌ Invalid input data. Please try again.";
            
            case "HTTP_409" -> isArabic 
                ? "❌ الحساب موجود بالفعل. يرجى تسجيل الدخول بدلاً من ذلك." 
                : "❌ Account already exists. Please login instead.";
                
            case "HTTP_500", "HTTP_502", "HTTP_503" -> isArabic 
                ? "⚠️ خطأ في الخادم. يرجى المحاولة مرة أخرى لاحقاً." 
                : "⚠️ Server error. Please try again later.";
                
            default -> {
                // Use Bonyad's message if available
                if (errorEn != null && !errorEn.equals("Unknown error") && !errorEn.isEmpty()) {
                    yield isArabic 
                        ? "❌ " + errorAr 
                        : "❌ " + errorEn;
                }
                // Generic fallback
                yield isArabic 
                    ? "❌ فشل التسجيل. يرجى المحاولة مرة أخرى." 
                    : "❌ Registration failed. Please try again.";
            }
        };
    }
    
}

