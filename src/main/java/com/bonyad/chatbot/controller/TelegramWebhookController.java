package com.bonyad.chatbot.controller;

import com.bonyad.chatbot.model.dto.TelegramUpdate;
import com.bonyad.chatbot.service.FlowService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Slf4j
@RestController
@RequestMapping("/telegram")
@RequiredArgsConstructor
public class TelegramWebhookController {
    
    private final FlowService flowService;
    
    // Simple in-memory cache to track processed update IDs (max 1000 entries)
    private final Set<Long> processedUpdates = Collections.newSetFromMap(
        new LinkedHashMap<Long, Boolean>(1000, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Boolean> eldest) {
                return size() > 1000;
            }
        }
    );
    
    @PostMapping("/webhook")
    public ResponseEntity<String> handleWebhook(@RequestBody TelegramUpdate update) {
        // Always return OK immediately to prevent Telegram from retrying
        Long updateId = update.getUpdateId();
        
        // Check for duplicate update
        if (updateId != null && processedUpdates.contains(updateId)) {
            log.debug("Skipping duplicate update: {}", updateId);
            return ResponseEntity.ok("OK");
        }
        
        // Mark as processed
        if (updateId != null) {
            processedUpdates.add(updateId);
        }
        
        try {
            flowService.processUpdate(update);
        } catch (Exception e) {
            log.error("Error handling webhook for update {}: {}", updateId, e.getMessage());
        }
        
        // Always return OK to prevent Telegram from retrying
        return ResponseEntity.ok("OK");
    }
    
    @GetMapping("/health")
    public ResponseEntity<String> health() {
        return ResponseEntity.ok("OK");
    }
}

