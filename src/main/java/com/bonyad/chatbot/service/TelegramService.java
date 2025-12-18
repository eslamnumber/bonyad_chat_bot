package com.bonyad.chatbot.service;

import com.bonyad.chatbot.config.TelegramConfig;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class TelegramService {
    
    private final RestTemplate restTemplate;
    private final TelegramConfig telegramConfig;
    
    /**
     * Answer a callback query (required to stop loading indicator on button)
     */
    public boolean answerCallbackQuery(String callbackQueryId, String text) {
        try {
            String url = telegramConfig.getTelegramApiUrl() + "/answerCallbackQuery";
            
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("callback_query_id", callbackQueryId);
            if (text != null) {
                requestBody.put("text", text);
            }
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);
            
            ResponseEntity<JsonNode> response = restTemplate.postForEntity(url, request, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                boolean ok = response.getBody().path("ok").asBoolean(false);
                if (!ok) {
                    log.warn("Failed to answer callback query: {}", response.getBody().path("description").asText());
                }
                return ok;
            }
            return false;
        } catch (Exception e) {
            log.error("Error answering callback query", e);
            return false;
        }
    }
    
    /**
     * Send a text message to a Telegram chat
     */
    public boolean sendMessage(Long chatId, String text) {
        return sendMessage(chatId, text, null);
    }
    
    /**
     * Send a text message with inline keyboard to a Telegram chat
     */
    public boolean sendMessage(Long chatId, String text, Map<String, String> inlineKeyboard) {
        try {
            String url = telegramConfig.getTelegramApiUrl() + "/sendMessage";
            
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("chat_id", chatId);
            requestBody.put("text", text);
            requestBody.put("parse_mode", "HTML");
            
            if (inlineKeyboard != null && !inlineKeyboard.isEmpty()) {
                Map<String, Object> replyMarkup = new HashMap<>();
                List<List<Map<String, String>>> keyboard = inlineKeyboard.entrySet().stream()
                    .map(entry -> {
                        Map<String, String> button = new HashMap<>();
                        button.put("text", entry.getKey());
                        button.put("callback_data", entry.getValue());
                        return List.of(button);
                    })
                    .toList();
                replyMarkup.put("inline_keyboard", keyboard);
                requestBody.put("reply_markup", replyMarkup);
            }
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);
            
            ResponseEntity<JsonNode> response = restTemplate.postForEntity(url, request, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                boolean ok = response.getBody().path("ok").asBoolean(false);
                if (!ok) {
                    log.error("Telegram API error: {}", response.getBody().path("description").asText());
                }
                return ok;
            }
            return false;
        } catch (Exception e) {
            log.error("Error sending message to Telegram", e);
            return false;
        }
    }
    
    /**
     * Send a photo to a Telegram chat
     */
    public boolean sendPhoto(Long chatId, String photoFileId, String caption) {
        try {
            String url = telegramConfig.getTelegramApiUrl() + "/sendPhoto";
            
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("chat_id", chatId);
            requestBody.put("photo", photoFileId);
            if (caption != null) {
                requestBody.put("caption", caption);
            }
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);
            
            ResponseEntity<JsonNode> response = restTemplate.postForEntity(url, request, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return response.getBody().path("ok").asBoolean(false);
            }
            return false;
        } catch (Exception e) {
            log.error("Error sending photo to Telegram", e);
            return false;
        }
    }
    
    /**
     * Send a document to a Telegram chat
     */
    public boolean sendDocument(Long chatId, String documentFileId, String caption) {
        try {
            String url = telegramConfig.getTelegramApiUrl() + "/sendDocument";
            
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("chat_id", chatId);
            requestBody.put("document", documentFileId);
            if (caption != null) {
                requestBody.put("caption", caption);
            }
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);
            
            ResponseEntity<JsonNode> response = restTemplate.postForEntity(url, request, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return response.getBody().path("ok").asBoolean(false);
            }
            return false;
        } catch (Exception e) {
            log.error("Error sending document to Telegram", e);
            return false;
        }
    }
    
    /**
     * Send a message with reply keyboard markup
     */
    public boolean sendKeyboard(Long chatId, String text, List<List<String>> keyboardOptions) {
        try {
            String url = telegramConfig.getTelegramApiUrl() + "/sendMessage";
            
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("chat_id", chatId);
            requestBody.put("text", text);
            requestBody.put("parse_mode", "HTML");
            
            if (keyboardOptions != null && !keyboardOptions.isEmpty()) {
                Map<String, Object> replyMarkup = new HashMap<>();
                List<List<Map<String, String>>> keyboard = keyboardOptions.stream()
                    .map(row -> row.stream()
                        .map(option -> {
                            Map<String, String> button = new HashMap<>();
                            button.put("text", option);
                            return button;
                        })
                        .toList())
                    .toList();
                replyMarkup.put("keyboard", keyboard);
                replyMarkup.put("resize_keyboard", true);
                replyMarkup.put("one_time_keyboard", true);
                requestBody.put("reply_markup", replyMarkup);
            }
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);
            
            ResponseEntity<JsonNode> response = restTemplate.postForEntity(url, request, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return response.getBody().path("ok").asBoolean(false);
            }
            return false;
        } catch (Exception e) {
            log.error("Error sending keyboard to Telegram", e);
            return false;
        }
    }
    
    /**
     * Download a file from Telegram
     */
    public File downloadFile(String fileId, String tempDir) {
        try {
            // Get file path from Telegram
            String getFileUrl = telegramConfig.getTelegramApiUrl() + "/getFile?file_id=" + fileId;
            ResponseEntity<JsonNode> fileResponse = restTemplate.getForEntity(getFileUrl, JsonNode.class);
            
            if (!fileResponse.getStatusCode().is2xxSuccessful() || fileResponse.getBody() == null) {
                log.error("Failed to get file info from Telegram");
                return null;
            }
            
            JsonNode fileNode = fileResponse.getBody().path("result");
            if (fileNode.isMissingNode()) {
                log.error("Invalid file response from Telegram");
                return null;
            }
            
            String filePath = fileNode.path("file_path").asText();
            if (filePath == null || filePath.isEmpty()) {
                log.error("File path is missing in Telegram response");
                return null;
            }
            
            // Download file
            String downloadUrl = "https://api.telegram.org/file/bot" + telegramConfig.getBotToken() + "/" + filePath;
            String fileName = Paths.get(filePath).getFileName().toString();
            Path tempPath = Paths.get(tempDir, fileName);
            
            // Create temp directory if it doesn't exist
            Files.createDirectories(tempPath.getParent());
            
            // Download and save file
            try (InputStream in = URI.create(downloadUrl).toURL().openStream();
                 FileOutputStream out = new FileOutputStream(tempPath.toFile())) {
                in.transferTo(out);
            }
            
            return tempPath.toFile();
        } catch (Exception e) {
            log.error("Error downloading file from Telegram", e);
            return null;
        }
    }
}

