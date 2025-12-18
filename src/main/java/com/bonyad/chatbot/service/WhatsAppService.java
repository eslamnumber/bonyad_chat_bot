package com.bonyad.chatbot.service;

import com.bonyad.chatbot.config.TwilioConfig;
import com.twilio.rest.api.v2010.account.Message;
import com.twilio.type.PhoneNumber;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Service for sending WhatsApp messages via Twilio
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WhatsAppService {
    
    private final TwilioConfig twilioConfig;
    private final RestTemplate restTemplate;
    
    /**
     * Send a text message via WhatsApp
     */
    public void sendMessage(String toPhoneNumber, String messageText) {
        try {
            if (twilioConfig.getWhatsapp() == null || twilioConfig.getWhatsapp().getFromNumber() == null) {
                log.error("Twilio WhatsApp configuration is missing");
                return;
            }
            
            String from = "whatsapp:" + twilioConfig.getWhatsapp().getFromNumber();
            String to = "whatsapp:" + toPhoneNumber;
            
            Message message = Message.creator(
                    new PhoneNumber(to),
                    new PhoneNumber(from),
                    messageText
            ).create();
            
            log.info("Sent WhatsApp message to {}, SID: {}", toPhoneNumber, message.getSid());
            
        } catch (Exception e) {
            log.error("Failed to send WhatsApp message to {}: {}", toPhoneNumber, e.getMessage());
        }
    }
    
    /**
     * Send a message with inline buttons (using numbered list format for WhatsApp)
     * WhatsApp doesn't support inline keyboards like Telegram, so we format as numbered options
     */
    public void sendMessageWithOptions(String toPhoneNumber, String messageText, Map<String, String> options) {
        StringBuilder sb = new StringBuilder(messageText);
        sb.append("\n\n");
        
        int i = 1;
        for (Map.Entry<String, String> option : options.entrySet()) {
            sb.append(i).append(". ").append(option.getKey()).append("\n");
            i++;
        }
        
        sb.append("\nارسل رقم الخيار / Send option number");
        
        sendMessage(toPhoneNumber, sb.toString());
    }
    
    /**
     * Send a message with media (image, document)
     */
    public void sendMessageWithMedia(String toPhoneNumber, String messageText, String mediaUrl) {
        try {
            if (twilioConfig.getWhatsapp() == null || twilioConfig.getWhatsapp().getFromNumber() == null) {
                log.error("Twilio WhatsApp configuration is missing");
                return;
            }
            
            String from = "whatsapp:" + twilioConfig.getWhatsapp().getFromNumber();
            String to = "whatsapp:" + toPhoneNumber;
            
            Message message = Message.creator(
                    new PhoneNumber(to),
                    new PhoneNumber(from),
                    messageText
            )
            .setMediaUrl(List.of(URI.create(mediaUrl)))
            .create();
            
            log.info("Sent WhatsApp message with media to {}, SID: {}", toPhoneNumber, message.getSid());
            
        } catch (Exception e) {
            log.error("Failed to send WhatsApp message with media to {}: {}", toPhoneNumber, e.getMessage());
        }
    }
    
    /**
     * Download media file from Twilio URL
     * Twilio URLs require authentication
     */
    public byte[] downloadMedia(String mediaUrl) {
        try {
            HttpHeaders headers = new HttpHeaders();
            String auth = twilioConfig.getAccountSid() + ":" + twilioConfig.getAuthToken();
            String encodedAuth = Base64.getEncoder().encodeToString(auth.getBytes());
            headers.set("Authorization", "Basic " + encodedAuth);
            
            HttpEntity<String> entity = new HttpEntity<>(headers);
            
            ResponseEntity<byte[]> response = restTemplate.exchange(
                    mediaUrl,
                    HttpMethod.GET,
                    entity,
                    byte[].class
            );
            
            return response.getBody();
            
        } catch (Exception e) {
            log.error("Failed to download media from {}: {}", mediaUrl, e.getMessage());
            return null;
        }
    }
}

