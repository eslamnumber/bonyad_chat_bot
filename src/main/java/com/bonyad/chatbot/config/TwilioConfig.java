package com.bonyad.chatbot.config;

import com.twilio.Twilio;
import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Slf4j
@Configuration
@ConfigurationProperties(prefix = "twilio")
@Data
public class TwilioConfig {
    
    private String accountSid;
    private String authToken;
    private WhatsAppConfig whatsapp;
    
    @Data
    public static class WhatsAppConfig {
        private String fromNumber;
    }
    
    @PostConstruct
    public void init() {
        if (accountSid != null && !accountSid.startsWith("your-") && 
            authToken != null && !authToken.startsWith("your-")) {
            Twilio.init(accountSid, authToken);
            log.info("Twilio SDK initialized successfully");
        } else {
            log.warn("Twilio credentials not configured. WhatsApp messaging will not work.");
        }
    }
}

