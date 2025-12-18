package com.bonyad.chatbot.model.enums;

public enum ConversationStep {
    // Initial
    WELCOME,
    ASK_LANGUAGE,
    
    // Registration - Common
    ASK_ROLE,
    ASK_NAME,
    ASK_PHONE,
    ASK_PASSWORD,
    
    // Registration - Technician specific
    ASK_EMAIL,
    ASK_EXPERIENCE,
    ASK_REGION,  // Select working region(s)
    ASK_PROFILE_IMAGE,
    ASK_CERTIFICATES,
    
    // Confirmation and verification
    CONFIRM_REGISTRATION,
    VERIFY_OTP,
    
    // Technician onboarding (post-registration)
    ONBOARDING_REGIONS,
    ONBOARDING_SERVICES,
    ONBOARDING_AVAILABILITY,
    ONBOARDING_SUBSCRIPTION,
    
    // Final
    COMPLETE,
    
    // Special states
    AWAITING_RESUME_CONFIRMATION
}

