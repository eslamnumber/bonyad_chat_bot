package com.bonyad.chatbot.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO for incoming WhatsApp messages from Twilio webhook
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WhatsAppIncomingMessage {
    private String from;              // Phone number (without whatsapp: prefix)
    private String body;              // Text content
    private int numMedia;             // Number of media files
    private String mediaUrl;          // URL of first media file
    private String mediaContentType;  // MIME type of first media
    private String messageSid;        // Twilio message ID
}

