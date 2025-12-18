package com.bonyad.chatbot.controller;

import com.bonyad.chatbot.model.dto.WhatsAppIncomingMessage;
import com.bonyad.chatbot.model.entity.ChatSession;
import com.bonyad.chatbot.service.SessionService;
import com.bonyad.chatbot.service.WhatsAppFlowService;
import com.bonyad.chatbot.service.WhatsAppService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.concurrent.CompletableFuture;

/**
 * Controller for handling WhatsApp webhooks from Twilio
 */
@Slf4j
@RestController
@RequestMapping("/whatsapp")
@RequiredArgsConstructor
public class WhatsAppWebhookController {
    
    private final WhatsAppService whatsAppService;
    private final SessionService sessionService;
    private final WhatsAppFlowService whatsAppFlowService;
    
    /**
     * Handle GET/HEAD requests for webhook verification
     * Twilio sends these to verify the webhook URL is accessible
     */
    @GetMapping("/webhook")
    public ResponseEntity<String> verifyWebhook() {
        log.info("Webhook verification request received");
        return ResponseEntity.ok("Webhook is active");
    }
    
    /**
     * Receives incoming WhatsApp messages from Twilio
     * Twilio sends form-urlencoded data, not JSON
     */
    @PostMapping(value = "/webhook", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<String> handleWebhook(
            @RequestParam("From") String from,
            @RequestParam("To") String to,
            @RequestParam(value = "Body", required = false, defaultValue = "") String body,
            @RequestParam(value = "NumMedia", required = false, defaultValue = "0") int numMedia,
            @RequestParam(value = "MediaUrl0", required = false) String mediaUrl0,
            @RequestParam(value = "MediaContentType0", required = false) String mediaContentType0,
            @RequestParam("MessageSid") String messageSid
    ) {
        log.info("Received WhatsApp message from: {}, body: '{}', numMedia: {}", from, body, numMedia);
        
        // Extract phone number (remove "whatsapp:" prefix)
        String phoneNumber = from.replace("whatsapp:", "");
        
        // Build message object
        WhatsAppIncomingMessage message = WhatsAppIncomingMessage.builder()
                .from(phoneNumber)
                .body(body)
                .numMedia(numMedia)
                .mediaUrl(mediaUrl0)
                .mediaContentType(mediaContentType0)
                .messageSid(messageSid)
                .build();
        
        // Process message asynchronously to respond quickly to Twilio
        CompletableFuture.runAsync(() -> processMessage(message));
        
        // Return empty 200 OK - we send messages via Twilio API, not TwiML
        return ResponseEntity.ok().build();
    }
    
    private void processMessage(WhatsAppIncomingMessage message) {
        try {
            log.info("Processing WhatsApp message from: {}", message.getFrom());
            
            // Get or create session for this WhatsApp user
            ChatSession session = sessionService.getOrCreateWhatsAppSession(message.getFrom());
            
            // Process through WhatsApp flow service
            whatsAppFlowService.processMessage(session, message);
            
        } catch (Exception e) {
            log.error("Error processing WhatsApp message from {}: {}", message.getFrom(), e.getMessage(), e);
            whatsAppService.sendMessage(message.getFrom(), 
                "عذراً، حدث خطأ. الرجاء المحاولة مرة أخرى.\nSorry, an error occurred. Please try again.");
        }
    }
    
    /**
     * Health check endpoint for WhatsApp webhook
     */
    @GetMapping("/health")
    public ResponseEntity<String> health() {
        return ResponseEntity.ok("WhatsApp webhook is running");
    }
}

