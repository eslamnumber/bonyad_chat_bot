package com.bonyad.chatbot.service;

import com.bonyad.chatbot.model.dto.WhatsAppIncomingMessage;
import com.bonyad.chatbot.model.entity.ChatSession;
import com.bonyad.chatbot.model.enums.ConversationStep;
import com.bonyad.chatbot.model.enums.Language;
import com.bonyad.chatbot.model.enums.Platform;
import com.bonyad.chatbot.model.enums.UserRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Service for handling WhatsApp conversation flow.
 * Similar to FlowService but adapted for WhatsApp's text-based interface.
 * WhatsApp doesn't support inline keyboards, so we use numbered options.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WhatsAppFlowService {
    
    private final SessionService sessionService;
    private final WhatsAppService whatsAppService;
    private final BonyadApiService bonyadApiService;
    private final AnalyticsService analyticsService;
    
    /**
     * Process incoming WhatsApp message
     */
    @Transactional
    public void processMessage(ChatSession session, WhatsAppIncomingMessage message) {
        String phoneNumber = message.getFrom();
        String text = message.getBody() != null ? message.getBody().trim() : "";
        
        log.info("Processing WhatsApp message for session {}, step: {}, text: '{}'", 
            session.getId(), session.getCurrentStep(), text);
        
        // Handle restart command
        if (text.equalsIgnoreCase("/start") || text.equalsIgnoreCase("start") || 
            text.equalsIgnoreCase("ابدأ") || text.equals("0")) {
            sessionService.resetSession(session);
            session.setCurrentStep(ConversationStep.WELCOME);
            // Re-populate phone number since we reset
            sessionService.saveCollectedData(session, "phone", phoneNumber);
        }
        
        // Handle media if present
        if (message.getNumMedia() > 0 && message.getMediaUrl() != null) {
            handleMedia(session, phoneNumber, message);
            return;
        }
        
        // Process based on current step
        ConversationStep currentStep = session.getCurrentStep();
        
        switch (currentStep) {
            case WELCOME -> handleWelcome(session, phoneNumber);
            case ASK_LANGUAGE -> handleLanguageSelection(session, phoneNumber, text);
            case ASK_ROLE -> handleRoleSelection(session, phoneNumber, text);
            case ASK_NAME -> handleNameInput(session, phoneNumber, text);
            case ASK_PHONE -> handlePhoneInput(session, phoneNumber, text);
            case ASK_PASSWORD -> handlePasswordInput(session, phoneNumber, text);
            case ASK_EMAIL -> handleEmailInput(session, phoneNumber, text);
            case ASK_EXPERIENCE -> handleExperienceInput(session, phoneNumber, text);
            case ASK_REGION -> handleRegionSelection(session, phoneNumber, text);
            case ASK_PROFILE_IMAGE -> handleProfileImagePrompt(session, phoneNumber, text);
            case ASK_CERTIFICATES -> handleCertificatesPrompt(session, phoneNumber, text);
            case VERIFY_OTP -> handleOTPInput(session, phoneNumber, text);
            case COMPLETE -> handleComplete(session, phoneNumber);
            default -> {
                log.warn("Unhandled step: {}", currentStep);
                sendMessage(phoneNumber, session.getLanguage() == Language.AR 
                    ? "عذراً، حدث خطأ. أرسل 'ابدأ' للبدء من جديد." 
                    : "Sorry, an error occurred. Send 'start' to begin again.");
            }
        }
    }
    
    private void handleWelcome(ChatSession session, String phoneNumber) {
        sessionService.updateSessionStep(session, ConversationStep.ASK_LANGUAGE);
        session.setCurrentStep(ConversationStep.ASK_LANGUAGE);
        
        String message = """
            مرحباً بك في بُنْياد! 🏗️
            Welcome to Bonyad!
            
            اختر اللغة / Choose language:
            1. العربية
            2. English
            
            أرسل رقم الخيار / Send option number""";
        
        sendMessage(phoneNumber, message);
    }
    
    private void handleLanguageSelection(ChatSession session, String phoneNumber, String text) {
        Language selectedLanguage;
        
        if (text.equals("1") || text.contains("عربي") || text.equalsIgnoreCase("arabic")) {
            selectedLanguage = Language.AR;
        } else if (text.equals("2") || text.equalsIgnoreCase("english") || text.equalsIgnoreCase("en")) {
            selectedLanguage = Language.EN;
        } else {
            // Invalid selection, repeat
            sendMessage(phoneNumber, """
                يرجى اختيار رقم صحيح:
                Please choose a valid number:
                1. العربية
                2. English""");
            return;
        }
        
        sessionService.updateSessionLanguage(session, selectedLanguage);
        session.setLanguage(selectedLanguage);
        
        try {
            analyticsService.trackStepCompletion(session, ConversationStep.ASK_LANGUAGE);
        } catch (Exception e) {
            log.warn("Analytics tracking failed: {}", e.getMessage());
        }
        
        // Move to role selection
        sessionService.updateSessionStep(session, ConversationStep.ASK_ROLE);
        session.setCurrentStep(ConversationStep.ASK_ROLE);
        
        String message = selectedLanguage == Language.AR 
            ? """
                اختر نوع حسابك:
                1. مستخدم (صاحب منزل)
                2. فني (مقدم خدمات)
                
                أرسل رقم الخيار"""
            : """
                Choose your account type:
                1. User (Homeowner)
                2. Technician (Service Provider)
                
                Send option number""";
        
        sendMessage(phoneNumber, message);
    }
    
    private void handleRoleSelection(ChatSession session, String phoneNumber, String text) {
        UserRole selectedRole;
        
        if (text.equals("1") || text.contains("مستخدم") || text.equalsIgnoreCase("user")) {
            selectedRole = UserRole.USER;
        } else if (text.equals("2") || text.contains("فني") || text.equalsIgnoreCase("technician")) {
            selectedRole = UserRole.TECHNICIAN;
        } else {
            // Invalid selection, repeat
            String errorMsg = session.getLanguage() == Language.AR 
                ? "يرجى اختيار رقم صحيح:\n1. مستخدم\n2. فني"
                : "Please choose a valid number:\n1. User\n2. Technician";
            sendMessage(phoneNumber, errorMsg);
            return;
        }
        
        sessionService.updateSessionRole(session, selectedRole);
        session.setRole(selectedRole);
        
        try {
            analyticsService.trackStepCompletion(session, ConversationStep.ASK_ROLE);
        } catch (Exception e) {
            log.warn("Analytics tracking failed: {}", e.getMessage());
        }
        
        // Move to name input
        sessionService.updateSessionStep(session, ConversationStep.ASK_NAME);
        session.setCurrentStep(ConversationStep.ASK_NAME);
        
        String message = session.getLanguage() == Language.AR 
            ? "ما اسمك الكامل؟" 
            : "What is your full name?";
        
        sendMessage(phoneNumber, message);
    }
    
    private void handleNameInput(ChatSession session, String phoneNumber, String text) {
        if (text.isEmpty() || text.length() < 2) {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "يرجى إدخال اسم صحيح (على الأقل حرفين)." 
                : "Please enter a valid name (at least 2 characters).";
            sendMessage(phoneNumber, errorMsg);
            return;
        }
        
        sessionService.saveCollectedData(session, "name", text);
        
        try {
            analyticsService.trackStepCompletion(session, ConversationStep.ASK_NAME);
        } catch (Exception e) {
            log.warn("Analytics tracking failed: {}", e.getMessage());
        }
        
        // WhatsApp already has phone number - skip to password
        // The phone number was pre-populated when session was created
        sessionService.updateSessionStep(session, ConversationStep.ASK_PASSWORD);
        session.setCurrentStep(ConversationStep.ASK_PASSWORD);
        
        String message = session.getLanguage() == Language.AR 
            ? "أدخل كلمة مرور (6 أحرف على الأقل):" 
            : "Enter a password (at least 6 characters):";
        
        sendMessage(phoneNumber, message);
    }
    
    private void handlePhoneInput(ChatSession session, String phoneNumber, String text) {
        // This step is typically skipped for WhatsApp since we already have the phone
        // But in case we need it...
        sessionService.saveCollectedData(session, "phone", phoneNumber);
        
        sessionService.updateSessionStep(session, ConversationStep.ASK_PASSWORD);
        session.setCurrentStep(ConversationStep.ASK_PASSWORD);
        
        String message = session.getLanguage() == Language.AR 
            ? "أدخل كلمة مرور (6 أحرف على الأقل):" 
            : "Enter a password (at least 6 characters):";
        
        sendMessage(phoneNumber, message);
    }
    
    private void handlePasswordInput(ChatSession session, String phoneNumber, String text) {
        if (text.length() < 6) {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "كلمة المرور يجب أن تكون 6 أحرف على الأقل." 
                : "Password must be at least 6 characters.";
            sendMessage(phoneNumber, errorMsg);
            return;
        }
        
        sessionService.saveCollectedData(session, "password", text);
        
        try {
            analyticsService.trackStepCompletion(session, ConversationStep.ASK_PASSWORD);
        } catch (Exception e) {
            log.warn("Analytics tracking failed: {}", e.getMessage());
        }
        
        // Check if technician needs additional info
        if (session.getRole() == UserRole.TECHNICIAN) {
            sessionService.updateSessionStep(session, ConversationStep.ASK_EMAIL);
            session.setCurrentStep(ConversationStep.ASK_EMAIL);
            
            String message = session.getLanguage() == Language.AR 
                ? "أدخل بريدك الإلكتروني:" 
                : "Enter your email address:";
            sendMessage(phoneNumber, message);
        } else {
            // For regular users, proceed to registration
            proceedToRegistration(session, phoneNumber);
        }
    }
    
    private void handleEmailInput(ChatSession session, String phoneNumber, String text) {
        if (!text.matches("^[A-Za-z0-9+_.-]+@(.+)$")) {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "يرجى إدخال بريد إلكتروني صحيح." 
                : "Please enter a valid email address.";
            sendMessage(phoneNumber, errorMsg);
            return;
        }
        
        sessionService.saveCollectedData(session, "email", text);
        
        try {
            analyticsService.trackStepCompletion(session, ConversationStep.ASK_EMAIL);
        } catch (Exception e) {
            log.warn("Analytics tracking failed: {}", e.getMessage());
        }
        
        sessionService.updateSessionStep(session, ConversationStep.ASK_EXPERIENCE);
        session.setCurrentStep(ConversationStep.ASK_EXPERIENCE);
        
        String message = session.getLanguage() == Language.AR 
            ? "كم سنة من الخبرة لديك؟" 
            : "How many years of experience do you have?";
        sendMessage(phoneNumber, message);
    }
    
    private void handleExperienceInput(ChatSession session, String phoneNumber, String text) {
        try {
            int years = Integer.parseInt(text);
            sessionService.saveCollectedData(session, "experience", years);
            
            try {
                analyticsService.trackStepCompletion(session, ConversationStep.ASK_EXPERIENCE);
            } catch (Exception e) {
                log.warn("Analytics tracking failed: {}", e.getMessage());
            }
            
            // Move to region selection
            sessionService.updateSessionStep(session, ConversationStep.ASK_REGION);
            session.setCurrentStep(ConversationStep.ASK_REGION);
            
            showRegionSelection(session, phoneNumber);
            
        } catch (NumberFormatException e) {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "يرجى إدخال رقم صحيح." 
                : "Please enter a valid number.";
            sendMessage(phoneNumber, errorMsg);
        }
    }
    
    private void showRegionSelection(ChatSession session, String phoneNumber) {
        Map<String, Object> regionsResult = bonyadApiService.getRegions();
        
        if (Boolean.TRUE.equals(regionsResult.get("success"))) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> regions = (List<Map<String, Object>>) regionsResult.get("regions");
            
            if (regions != null && !regions.isEmpty()) {
                StringBuilder message = new StringBuilder();
                message.append(session.getLanguage() == Language.AR 
                    ? "اختر منطقة العمل:\n\n" 
                    : "Select your work region:\n\n");
                
                int i = 1;
                for (Map<String, Object> region : regions) {
                    String regionName = session.getLanguage() == Language.AR 
                        ? (String) region.get("nameAr") 
                        : (String) region.get("nameEn");
                    Long regionId = ((Number) region.get("id")).longValue();
                    message.append(i).append(". ").append(regionName).append(" (").append(regionId).append(")\n");
                    i++;
                }
                
                message.append("\n").append(session.getLanguage() == Language.AR 
                    ? "أرسل رقم المنطقة" 
                    : "Send region number");
                
                sendMessage(phoneNumber, message.toString());
            } else {
                // No regions available, skip to profile image
                moveToProfileImageStep(session, phoneNumber);
            }
        } else {
            // Error getting regions, skip to profile image
            log.warn("Failed to get regions, skipping to profile image");
            moveToProfileImageStep(session, phoneNumber);
        }
    }
    
    private void handleRegionSelection(ChatSession session, String phoneNumber, String text) {
        try {
            int selection = Integer.parseInt(text);
            
            // Get regions to map selection to ID
            Map<String, Object> regionsResult = bonyadApiService.getRegions();
            
            if (Boolean.TRUE.equals(regionsResult.get("success"))) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> regions = (List<Map<String, Object>>) regionsResult.get("regions");
                
                if (regions != null && selection > 0 && selection <= regions.size()) {
                    Map<String, Object> selectedRegion = regions.get(selection - 1);
                    Long regionId = ((Number) selectedRegion.get("id")).longValue();
                    
                    sessionService.saveCollectedData(session, "regionIds", List.of(regionId));
                    
                    try {
                        analyticsService.trackStepCompletion(session, ConversationStep.ASK_REGION);
                    } catch (Exception e) {
                        log.warn("Analytics tracking failed: {}", e.getMessage());
                    }
                    
                    moveToProfileImageStep(session, phoneNumber);
                    return;
                }
            }
            
            // Invalid selection
            String errorMsg = session.getLanguage() == Language.AR 
                ? "يرجى اختيار رقم صحيح من القائمة." 
                : "Please choose a valid number from the list.";
            sendMessage(phoneNumber, errorMsg);
            showRegionSelection(session, phoneNumber);
            
        } catch (NumberFormatException e) {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "يرجى إدخال رقم صحيح." 
                : "Please enter a valid number.";
            sendMessage(phoneNumber, errorMsg);
        }
    }
    
    private void moveToProfileImageStep(ChatSession session, String phoneNumber) {
        sessionService.updateSessionStep(session, ConversationStep.ASK_PROFILE_IMAGE);
        session.setCurrentStep(ConversationStep.ASK_PROFILE_IMAGE);
        
        String message = session.getLanguage() == Language.AR 
            ? """
                أرسل صورة الملف الشخصي (اختياري)
                
                أرسل صورة أو اكتب 'تخطي' للمتابعة"""
            : """
                Send your profile photo (optional)
                
                Send a photo or type 'skip' to continue""";
        
        sendMessage(phoneNumber, message);
    }
    
    private void handleProfileImagePrompt(ChatSession session, String phoneNumber, String text) {
        // Check for skip
        if (text.equalsIgnoreCase("skip") || text.equalsIgnoreCase("تخطي")) {
            log.info("User skipped profile image");
            
            if (session.getRole() == UserRole.TECHNICIAN) {
                sessionService.updateSessionStep(session, ConversationStep.ASK_CERTIFICATES);
                session.setCurrentStep(ConversationStep.ASK_CERTIFICATES);
                
                String message = session.getLanguage() == Language.AR 
                    ? "أرسل شهاداتك (اختياري)\n\nأرسل صور الشهادات أو اكتب 'تخطي' للمتابعة"
                    : "Send your certificates (optional)\n\nSend certificate photos or type 'skip' to continue";
                sendMessage(phoneNumber, message);
            } else {
                proceedToRegistration(session, phoneNumber);
            }
        } else {
            // Prompt again
            String message = session.getLanguage() == Language.AR 
                ? "أرسل صورة أو اكتب 'تخطي'"
                : "Send a photo or type 'skip'";
            sendMessage(phoneNumber, message);
        }
    }
    
    private void handleCertificatesPrompt(ChatSession session, String phoneNumber, String text) {
        // Check for skip/done
        if (text.equalsIgnoreCase("skip") || text.equalsIgnoreCase("تخطي") ||
            text.equalsIgnoreCase("done") || text.equalsIgnoreCase("تم")) {
            log.info("User finished certificates upload");
            proceedToRegistration(session, phoneNumber);
        } else {
            // Prompt again
            String message = session.getLanguage() == Language.AR 
                ? "أرسل صورة شهادة أخرى أو اكتب 'تم' للمتابعة"
                : "Send another certificate photo or type 'done' to continue";
            sendMessage(phoneNumber, message);
        }
    }
    
    private void handleMedia(ChatSession session, String phoneNumber, WhatsAppIncomingMessage message) {
        ConversationStep currentStep = session.getCurrentStep();
        String mediaType = message.getMediaContentType();
        String mediaUrl = message.getMediaUrl();
        
        log.info("Handling media: type={}, url={}, currentStep={}", mediaType, mediaUrl, currentStep);
        
        if (currentStep == ConversationStep.ASK_PROFILE_IMAGE) {
            if (mediaType != null && mediaType.startsWith("image/")) {
                // Download and save the image
                byte[] imageData = whatsAppService.downloadMedia(mediaUrl);
                if (imageData != null) {
                    // For now, just log success. In production, save to storage
                    log.info("Downloaded profile image, size: {} bytes", imageData.length);
                    sessionService.saveCollectedData(session, "profileImageUrl", mediaUrl);
                    
                    try {
                        analyticsService.trackStepCompletion(session, ConversationStep.ASK_PROFILE_IMAGE);
                    } catch (Exception e) {
                        log.warn("Analytics tracking failed: {}", e.getMessage());
                    }
                    
                    String confirmMsg = session.getLanguage() == Language.AR 
                        ? "✅ تم استلام صورة الملف الشخصي."
                        : "✅ Profile image received.";
                    sendMessage(phoneNumber, confirmMsg);
                    
                    if (session.getRole() == UserRole.TECHNICIAN) {
                        sessionService.updateSessionStep(session, ConversationStep.ASK_CERTIFICATES);
                        session.setCurrentStep(ConversationStep.ASK_CERTIFICATES);
                        
                        String message2 = session.getLanguage() == Language.AR 
                            ? "أرسل شهاداتك (اختياري)\n\nأرسل صور الشهادات أو اكتب 'تخطي' للمتابعة"
                            : "Send your certificates (optional)\n\nSend certificate photos or type 'skip' to continue";
                        sendMessage(phoneNumber, message2);
                    } else {
                        proceedToRegistration(session, phoneNumber);
                    }
                } else {
                    String errorMsg = session.getLanguage() == Language.AR 
                        ? "فشل تحميل الصورة. يرجى المحاولة مرة أخرى."
                        : "Failed to download image. Please try again.";
                    sendMessage(phoneNumber, errorMsg);
                }
            } else {
                String errorMsg = session.getLanguage() == Language.AR 
                    ? "يرجى إرسال صورة."
                    : "Please send an image.";
                sendMessage(phoneNumber, errorMsg);
            }
        } else if (currentStep == ConversationStep.ASK_CERTIFICATES) {
            // Download and save certificate
            byte[] certData = whatsAppService.downloadMedia(mediaUrl);
            if (certData != null) {
                log.info("Downloaded certificate, size: {} bytes", certData.length);
                
                // Get existing certificates or create new list
                @SuppressWarnings("unchecked")
                List<String> certificates = (List<String>) sessionService.getCollectedDataValue(
                    session, "certificateUrls", List.class);
                if (certificates == null) {
                    certificates = new java.util.ArrayList<>();
                }
                certificates.add(mediaUrl);
                sessionService.saveCollectedData(session, "certificateUrls", certificates);
                
                String message2 = session.getLanguage() == Language.AR 
                    ? "✅ تم استلام الشهادة. أرسل شهادة أخرى أو اكتب 'تم' للمتابعة."
                    : "✅ Certificate received. Send another or type 'done' to continue.";
                sendMessage(phoneNumber, message2);
            } else {
                String errorMsg = session.getLanguage() == Language.AR 
                    ? "فشل تحميل المستند. يرجى المحاولة مرة أخرى."
                    : "Failed to download document. Please try again.";
                sendMessage(phoneNumber, errorMsg);
            }
        } else {
            String errorMsg = session.getLanguage() == Language.AR 
                ? "لا يمكن استلام ملفات في هذه المرحلة."
                : "Cannot receive files at this step.";
            sendMessage(phoneNumber, errorMsg);
        }
    }
    
    private void proceedToRegistration(ChatSession session, String phoneNumber) {
        Map<String, Object> collectedData = sessionService.getCollectedData(session);
        log.info("Proceeding to registration for WhatsApp user: {}", phoneNumber);
        
        // Prepare registration data
        Map<String, Object> registrationData = new HashMap<>();
        registrationData.put("name", collectedData.get("name"));
        registrationData.put("phone", collectedData.get("phone"));
        registrationData.put("password", collectedData.get("password"));
        registrationData.put("role", session.getRole().name());
        
        if (session.getRole() == UserRole.TECHNICIAN) {
            registrationData.put("email", collectedData.get("email"));
            registrationData.put("experience", collectedData.get("experience"));
            
            if (collectedData.containsKey("regionIds")) {
                registrationData.put("regionIds", collectedData.get("regionIds"));
            }
        }
        
        // Send "processing" message
        String processingMsg = session.getLanguage() == Language.AR 
            ? "جاري التسجيل... ⏳"
            : "Registering... ⏳";
        sendMessage(phoneNumber, processingMsg);
        
        // Call Bonyad API
        Map<String, Object> registerResult = bonyadApiService.registerUser(registrationData);
        
        if (Boolean.TRUE.equals(registerResult.get("success"))) {
            sessionService.updateSessionStep(session, ConversationStep.VERIFY_OTP);
            session.setCurrentStep(ConversationStep.VERIFY_OTP);
            
            String message = session.getLanguage() == Language.AR 
                ? "✅ تم التسجيل بنجاح!\n\nتم إرسال رمز التحقق إلى هاتفك.\nيرجى إدخال الرمز:"
                : "✅ Registration successful!\n\nVerification code sent to your phone.\nPlease enter the code:";
            sendMessage(phoneNumber, message);
            
            log.info("WhatsApp user registered successfully, waiting for OTP");
        } else {
            String errorCode = registerResult.getOrDefault("errorCode", "UNKNOWN").toString();
            String errorEn = registerResult.getOrDefault("errorEn", "Registration failed").toString();
            String errorAr = registerResult.getOrDefault("errorAr", "فشل التسجيل").toString();
            
            log.error("Registration failed - code: {}, error: {}", errorCode, errorEn);
            
            String errorMsg = session.getLanguage() == Language.AR 
                ? "❌ " + errorAr + "\n\nأرسل 'ابدأ' للمحاولة مرة أخرى."
                : "❌ " + errorEn + "\n\nSend 'start' to try again.";
            sendMessage(phoneNumber, errorMsg);
            
            try {
                analyticsService.trackError(session, "REGISTRATION_FAILED", errorCode);
            } catch (Exception e) {
                log.warn("Analytics tracking failed: {}", e.getMessage());
            }
        }
    }
    
    private void handleOTPInput(ChatSession session, String phoneNumber, String otp) {
        String phone = sessionService.getCollectedDataValue(session, "phone", String.class);
        String role = session.getRole() != null ? session.getRole().name() : "USER";
        
        log.info("Verifying OTP for WhatsApp user: {}", phoneNumber);
        
        Map<String, Object> verifyResult = bonyadApiService.verifyOTP(phone, otp, role);
        
        if (Boolean.TRUE.equals(verifyResult.get("success"))) {
            try {
                analyticsService.trackOTPVerification(session, true);
                analyticsService.trackStepCompletion(session, ConversationStep.VERIFY_OTP);
            } catch (Exception e) {
                log.warn("Analytics tracking failed: {}", e.getMessage());
            }
            
            // Save auth token
            if (verifyResult.containsKey("token")) {
                sessionService.saveAuthToken(session, (String) verifyResult.get("token"));
            }
            if (verifyResult.containsKey("userId")) {
                sessionService.saveBonyadUserId(session, ((Number) verifyResult.get("userId")).longValue());
            }
            
            sessionService.completeSession(session);
            
            try {
                analyticsService.trackRegistrationComplete(session);
            } catch (Exception e) {
                log.warn("Analytics tracking failed: {}", e.getMessage());
            }
            
            String message = session.getLanguage() == Language.AR 
                ? "🎉 تم التسجيل بنجاح!\n\nمرحباً بك في بُنْياد.\nيمكنك الآن استخدام التطبيق."
                : "🎉 Registration successful!\n\nWelcome to Bonyad.\nYou can now use the app.";
            sendMessage(phoneNumber, message);
            
            log.info("WhatsApp user registration complete: {}", phoneNumber);
        } else {
            try {
                analyticsService.trackOTPVerification(session, false);
            } catch (Exception e) {
                log.warn("Analytics tracking failed: {}", e.getMessage());
            }
            
            String errorMsg = session.getLanguage() == Language.AR 
                ? "❌ رمز التحقق غير صحيح. يرجى المحاولة مرة أخرى."
                : "❌ Invalid verification code. Please try again.";
            sendMessage(phoneNumber, errorMsg);
        }
    }
    
    private void handleComplete(ChatSession session, String phoneNumber) {
        String message = session.getLanguage() == Language.AR 
            ? "لقد أكملت التسجيل بالفعل! 🎉\n\nأرسل 'ابدأ' لبدء تسجيل جديد."
            : "You have already completed registration! 🎉\n\nSend 'start' to begin a new registration.";
        sendMessage(phoneNumber, message);
    }
    
    private void sendMessage(String phoneNumber, String text) {
        whatsAppService.sendMessage(phoneNumber, text);
    }
}

