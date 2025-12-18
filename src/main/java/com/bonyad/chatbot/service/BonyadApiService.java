package com.bonyad.chatbot.service;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Service for calling Bonyad backend APIs.
 * Supports mock mode for testing without the real backend.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BonyadApiService {
    
    private final RestTemplate restTemplate;
    
    @Value("${bonyad.api.base-url}")
    private String baseUrl;
    
    @Value("${bonyad.api.mock-mode:false}")
    private boolean mockMode;
    
    // Mock OTP for testing
    private static final String MOCK_OTP = "123456";
    
    /**
     * Register a new user in the Bonyad platform.
     * If profile image or certificates are provided, uses /register-with-files endpoint.
     * Otherwise, uses /register endpoint.
     * OTP is sent automatically after successful registration.
     */
    public Map<String, Object> registerUser(Map<String, Object> registrationData) {
        // Check if we have files to upload
        String profileImagePath = (String) registrationData.get("profileImagePath");
        @SuppressWarnings("unchecked")
        java.util.List<String> certificatePaths = (java.util.List<String>) registrationData.get("certificatePaths");
        
        boolean hasFiles = (profileImagePath != null && !profileImagePath.isEmpty()) ||
                          (certificatePaths != null && !certificatePaths.isEmpty());
        
        if (hasFiles) {
            return registerUserWithFiles(registrationData);
        }
        
        if (mockMode) {
            log.info("MOCK MODE: Simulating user registration for: {}", registrationData.get("phone"));
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("message", "User registered successfully (MOCK)");
            result.put("userId", System.currentTimeMillis());
            return result;
        }
        
        try {
            // Bonyad backend uses /api/users/register, not /api/auth/register
            String url = baseUrl + "/users/register";
            
            // Build request body matching Bonyad's UserRegistrationRequest
            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("name", registrationData.get("name"));
            requestBody.put("phoneNumber", registrationData.get("phone")); // Bonyad expects "phoneNumber"
            requestBody.put("password", registrationData.get("password"));
            
            // Map role - Bonyad uses UserRole enum (USER, TECHNICIAN, ADMIN)
            String role = (String) registrationData.get("role");
            requestBody.put("role", role); // "USER" or "TECHNICIAN"
            
            // Add optional fields for technicians
            if ("TECHNICIAN".equalsIgnoreCase(role)) {
                if (registrationData.containsKey("email")) {
                    requestBody.put("email", registrationData.get("email"));
                }
                if (registrationData.containsKey("experience")) {
                    requestBody.put("yearsOfExperience", registrationData.get("experience"));
                }
                // Add regionIds if provided
                if (registrationData.containsKey("regionIds")) {
                    requestBody.put("regionIds", registrationData.get("regionIds"));
                    log.info("Including regionIds in request: {}", registrationData.get("regionIds"));
                }
            }
            
            log.info("Calling Bonyad registration API: {} with data: {}", url, requestBody);
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);
            
            ResponseEntity<JsonNode> response = restTemplate.postForEntity(url, request, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                JsonNode body = response.getBody();
                
                // Check if the response body indicates an error (even with 2xx status)
                if (isResponseError(body)) {
                    log.error("Registration error in response body: {}", extractErrorMessage(body));
                    return parseErrorFromJson(body, "REGISTRATION_BODY_ERROR");
                }
                
                // Success!
                log.info("Registration successful");
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("data", body);
                result.put("otpSentAutomatically", true);
                
                if (body.has("id")) {
                    result.put("userId", body.get("id").asLong());
                }
                return result;
            } else {
                log.error("Registration failed with status: {}", response.getStatusCode());
                return createErrorResponse("Registration failed", "REGISTRATION_FAILED");
            }
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            log.error("Registration HTTP error {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            return parseErrorResponse(e.getResponseBodyAsString(), "REGISTRATION_ERROR");
        } catch (org.springframework.web.client.HttpServerErrorException e) {
            log.error("Registration server error {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            return parseErrorResponse(e.getResponseBodyAsString(), "SERVER_ERROR");
        } catch (Exception e) {
            log.error("Registration error: {}", e.getMessage());
            return createErrorResponse("Error registering user: " + e.getMessage(), "REGISTRATION_EXCEPTION");
        }
    }
    
    /**
     * Register a new user with file uploads (profile image, certificates).
     * Endpoint: POST /api/users/register-with-files (multipart/form-data)
     */
    private Map<String, Object> registerUserWithFiles(Map<String, Object> registrationData) {
        if (mockMode) {
            log.info("MOCK MODE: Simulating user registration with files for: {}", registrationData.get("phone"));
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("message", "User registered successfully with files (MOCK)");
            result.put("userId", System.currentTimeMillis());
            return result;
        }
        
        try {
            String url = baseUrl + "/users/register-with-files";
            
            // Build multipart form data
            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("name", registrationData.get("name"));
            body.add("phoneNumber", registrationData.get("phone"));
            body.add("password", registrationData.get("password"));
            
            String role = (String) registrationData.get("role");
            body.add("role", role);
            
            // Add optional fields for technicians
            if ("TECHNICIAN".equalsIgnoreCase(role)) {
                if (registrationData.containsKey("email") && registrationData.get("email") != null) {
                    body.add("email", registrationData.get("email"));
                }
                if (registrationData.containsKey("experience") && registrationData.get("experience") != null) {
                    body.add("yearsOfExperience", registrationData.get("experience"));
                }
                if (registrationData.containsKey("regionIds") && registrationData.get("regionIds") != null) {
                    @SuppressWarnings("unchecked")
                    java.util.List<Long> regionIds = (java.util.List<Long>) registrationData.get("regionIds");
                    for (Long regionId : regionIds) {
                        body.add("regionIds", regionId);
                    }
                }
            }
            
            // Add profile image if provided
            String profileImagePath = (String) registrationData.get("profileImagePath");
            if (profileImagePath != null && !profileImagePath.isEmpty()) {
                File profileImageFile = new File(profileImagePath);
                if (profileImageFile.exists()) {
                    body.add("profileImage", new FileSystemResource(profileImageFile));
                    log.info("Adding profile image: {}", profileImagePath);
                }
            }
            
            // Add certificates if provided
            @SuppressWarnings("unchecked")
            java.util.List<String> certificatePaths = (java.util.List<String>) registrationData.get("certificatePaths");
            if (certificatePaths != null && !certificatePaths.isEmpty()) {
                for (String certPath : certificatePaths) {
                    File certFile = new File(certPath);
                    if (certFile.exists()) {
                        body.add("certificates", new FileSystemResource(certFile));
                        log.info("Adding certificate: {}", certPath);
                    }
                }
            }
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.MULTIPART_FORM_DATA);
            HttpEntity<MultiValueMap<String, Object>> request = new HttpEntity<>(body, headers);
            
            log.info("Calling Bonyad registration-with-files API: {}", url);
            
            ResponseEntity<JsonNode> response = restTemplate.postForEntity(url, request, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                JsonNode responseBody = response.getBody();
                
                // Check if the response body indicates an error
                if (isResponseError(responseBody)) {
                    log.error("Registration error in response body: {}", extractErrorMessage(responseBody));
                    return parseErrorFromJson(responseBody, "REGISTRATION_BODY_ERROR");
                }
                
                log.info("Registration with files successful");
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("data", responseBody);
                result.put("otpSentAutomatically", true);
                
                if (responseBody.has("id")) {
                    result.put("userId", responseBody.get("id").asLong());
                }
                return result;
            } else {
                log.error("Registration with files failed with status: {}", response.getStatusCode());
                return createErrorResponse("Registration failed", "REGISTRATION_FAILED");
            }
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            log.error("Registration with files HTTP error {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            return parseErrorResponse(e.getResponseBodyAsString(), "REGISTRATION_ERROR");
        } catch (org.springframework.web.client.HttpServerErrorException e) {
            log.error("Registration with files server error {}: {}", e.getStatusCode(), e.getResponseBodyAsString());
            return parseErrorResponse(e.getResponseBodyAsString(), "SERVER_ERROR");
        } catch (Exception e) {
            log.error("Registration with files error: {}", e.getMessage());
            return createErrorResponse("Error registering user: " + e.getMessage(), "REGISTRATION_EXCEPTION");
        }
    }
    
    /**
     * Send OTP to user's phone number.
     * Note: In Bonyad backend, OTP is sent automatically after registration.
     * This endpoint is used for resending OTP via /api/auth/resend-otp
     */
    public Map<String, Object> sendOTP(String phoneNumber) {
        return sendOTP(phoneNumber, "USER"); // Default to USER role
    }
    
    /**
     * Send OTP with role specification
     */
    public Map<String, Object> sendOTP(String phoneNumber, String role) {
        if (mockMode) {
            log.info("MOCK MODE: Simulating OTP sent to: {}. Use OTP: {}", phoneNumber, MOCK_OTP);
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("message", "OTP sent successfully (MOCK). Use: " + MOCK_OTP);
            return result;
        }
        
        try {
            // Bonyad uses /api/auth/resend-otp for resending OTP
            String url = baseUrl + "/auth/resend-otp";
            
            Map<String, String> requestBody = new HashMap<>();
            requestBody.put("phoneNumber", phoneNumber);
            requestBody.put("role", role.toUpperCase()); // Bonyad requires role field
            
            log.info("Calling Bonyad resend-otp API: {} with phone: {}, role: {}", url, phoneNumber, role);
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, String>> request = new HttpEntity<>(requestBody, headers);
            
            ResponseEntity<JsonNode> response = restTemplate.postForEntity(url, request, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                JsonNode body = response.getBody();
                log.info("OTP resend successful: {}", body);
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("data", body);
                return result;
            } else {
                log.error("Send OTP failed with status: {}", response.getStatusCode());
                return createErrorResponse("Failed to send OTP");
            }
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            log.error("Send OTP HTTP error: {} - {}", e.getStatusCode(), e.getResponseBodyAsString());
            return createErrorResponse("Failed to send OTP: " + e.getResponseBodyAsString());
        } catch (Exception e) {
            log.error("Error sending OTP", e);
            return createErrorResponse("Error sending OTP: " + e.getMessage());
        }
    }
    
    /**
     * Verify OTP code.
     * Endpoint: POST /api/auth/verify-otp
     */
    public Map<String, Object> verifyOTP(String phoneNumber, String otpCode) {
        return verifyOTP(phoneNumber, otpCode, "USER"); // Default to USER role
    }
    
    /**
     * Verify OTP with role specification
     */
    public Map<String, Object> verifyOTP(String phoneNumber, String otpCode, String role) {
        if (mockMode) {
            log.info("MOCK MODE: Verifying OTP for: {}, code: {}", phoneNumber, otpCode);
            if (MOCK_OTP.equals(otpCode)) {
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("token", "mock-token-" + UUID.randomUUID().toString());
                result.put("userId", System.currentTimeMillis());
                result.put("message", "OTP verified successfully (MOCK)");
                return result;
            } else {
                log.warn("MOCK MODE: Invalid OTP. Expected: {}, Got: {}", MOCK_OTP, otpCode);
                return createErrorResponse("Invalid OTP code. In mock mode, use: " + MOCK_OTP);
            }
        }
        
        try {
            String url = baseUrl + "/auth/verify-otp";
            
            // Bonyad requires phoneNumber, role, and otpCode
            Map<String, String> requestBody = new HashMap<>();
            requestBody.put("phoneNumber", phoneNumber);
            requestBody.put("role", role.toUpperCase()); // Required by Bonyad
            requestBody.put("otpCode", otpCode);
            
            log.info("Calling Bonyad verify-otp API: {} with phone: {}, role: {}", url, phoneNumber, role);
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, String>> request = new HttpEntity<>(requestBody, headers);
            
            ResponseEntity<JsonNode> response = restTemplate.postForEntity(url, request, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                JsonNode body = response.getBody();
                log.info("OTP verification API response: {}", body);
                
                // Check if the response body indicates an error (even with 2xx status)
                if (isResponseError(body)) {
                    log.error("OTP verification returned error in body: {}", body);
                    return parseErrorFromJson(body, "OTP_BODY_ERROR");
                }
                
                // Success!
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("data", body);
                
                // Extract token if present
                if (body.has("token")) {
                    result.put("token", body.get("token").asText());
                }
                // Extract user info
                if (body.has("user")) {
                    JsonNode userNode = body.get("user");
                    if (userNode.has("id")) {
                        result.put("userId", userNode.get("id").asLong());
                    }
                }
                
                log.info("OTP verification truly successful");
                return result;
            } else {
                log.error("OTP verification failed with status: {}", response.getStatusCode());
                return createErrorResponse("OTP verification failed", "OTP_HTTP_ERROR");
            }
        } catch (org.springframework.web.client.HttpClientErrorException e) {
            log.error("OTP verification HTTP error: {} - {}", e.getStatusCode(), e.getResponseBodyAsString());
            return parseErrorResponse(e.getResponseBodyAsString(), "OTP_VERIFICATION_ERROR");
        } catch (Exception e) {
            log.error("Error verifying OTP", e);
            return createErrorResponse("Error verifying OTP: " + e.getMessage(), "OTP_EXCEPTION");
        }
    }
    
    /**
     * Update user profile
     */
    public Map<String, Object> updateUserProfile(String authToken, Map<String, Object> profileData) {
        if (mockMode) {
            log.info("MOCK MODE: Simulating profile update");
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("message", "Profile updated successfully (MOCK)");
            return result;
        }
        
        try {
            String url = baseUrl + "/users/profile";
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(authToken);
            HttpEntity<Map<String, Object>> request = new HttpEntity<>(profileData, headers);
            
            ResponseEntity<JsonNode> response = restTemplate.exchange(
                url, HttpMethod.PUT, request, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("data", response.getBody());
                return result;
            } else {
                log.error("Update profile failed with status: {}", response.getStatusCode());
                return createErrorResponse("Failed to update profile");
            }
        } catch (Exception e) {
            log.error("Error updating user profile", e);
            return createErrorResponse("Error updating profile: " + e.getMessage());
        }
    }
    
    /**
     * Upload a file to Bonyad platform
     */
    public Map<String, Object> uploadFile(String authToken, File file, String fileType) {
        if (mockMode) {
            log.info("MOCK MODE: Simulating file upload for: {}", file.getName());
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("fileUrl", "https://mock.bonyad.com/files/" + UUID.randomUUID());
            result.put("fileId", UUID.randomUUID().toString());
            result.put("message", "File uploaded successfully (MOCK)");
            return result;
        }
        
        try {
            String url = baseUrl + "/files/upload";
            
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.MULTIPART_FORM_DATA);
            headers.setBearerAuth(authToken);
            
            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("file", new FileSystemResource(file));
            body.add("type", fileType);
            
            HttpEntity<MultiValueMap<String, Object>> request = new HttpEntity<>(body, headers);
            
            ResponseEntity<JsonNode> response = restTemplate.postForEntity(url, request, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("data", response.getBody());
                
                // Extract file URL if present
                if (response.getBody().has("url")) {
                    result.put("fileUrl", response.getBody().get("url").asText());
                }
                if (response.getBody().has("fileId")) {
                    result.put("fileId", response.getBody().get("fileId").asText());
                }
                
                return result;
            } else {
                log.error("File upload failed with status: {}", response.getStatusCode());
                return createErrorResponse("Failed to upload file");
            }
        } catch (Exception e) {
            log.error("Error uploading file", e);
            return createErrorResponse("Error uploading file: " + e.getMessage());
        }
    }
    
    /**
     * Get available regions from Bonyad backend.
     * Endpoint: GET /api/regions
     * Returns: [{id, nameAr, nameEn, techniciansCount}, ...]
     */
    public Map<String, Object> getRegions() {
        if (mockMode) {
            log.info("MOCK MODE: Returning mock regions");
            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("regions", java.util.List.of(
                Map.of("id", 1L, "nameAr", "الرياض", "nameEn", "Riyadh", "techniciansCount", 10),
                Map.of("id", 2L, "nameAr", "جدة", "nameEn", "Jeddah", "techniciansCount", 8),
                Map.of("id", 3L, "nameAr", "الدمام", "nameEn", "Dammam", "techniciansCount", 5),
                Map.of("id", 4L, "nameAr", "مكة المكرمة", "nameEn", "Makkah", "techniciansCount", 7),
                Map.of("id", 5L, "nameAr", "المدينة المنورة", "nameEn", "Madinah", "techniciansCount", 4)
            ));
            return result;
        }
        
        try {
            String url = baseUrl + "/regions";
            
            ResponseEntity<JsonNode> response = restTemplate.getForEntity(url, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                JsonNode body = response.getBody();
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("data", body);
                
                // Parse regions into a more usable format
                if (body.isArray()) {
                    java.util.List<Map<String, Object>> regions = new java.util.ArrayList<>();
                    for (JsonNode regionNode : body) {
                        Map<String, Object> region = new HashMap<>();
                        region.put("id", regionNode.has("id") ? regionNode.get("id").asLong() : 0L);
                        region.put("nameAr", regionNode.has("nameAr") ? regionNode.get("nameAr").asText() : "");
                        region.put("nameEn", regionNode.has("nameEn") ? regionNode.get("nameEn").asText() : "");
                        region.put("techniciansCount", regionNode.has("techniciansCount") ? regionNode.get("techniciansCount").asLong() : 0L);
                        regions.add(region);
                    }
                    result.put("regions", regions);
                }
                
                return result;
            } else {
                log.error("Get regions failed with status: {}", response.getStatusCode());
                return createErrorResponse("Failed to get regions");
            }
        } catch (Exception e) {
            log.error("Error getting regions", e);
            return createErrorResponse("Error getting regions: " + e.getMessage());
        }
    }
    
    /**
     * Get available services
     */
    public Map<String, Object> getServices() {
        
        
        try {
            String url = baseUrl + "/services";
            
            ResponseEntity<JsonNode> response = restTemplate.getForEntity(url, JsonNode.class);
            
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("data", response.getBody());
                return result;
            } else {
                log.error("Get services failed with status: {}", response.getStatusCode());
                return createErrorResponse("Failed to get services");
            }
        } catch (Exception e) {
            log.error("Error getting services", e);
            return createErrorResponse("Error getting services: " + e.getMessage());
        }
    }
    
    /**
     * Helper method to create error response
     */
    private Map<String, Object> createErrorResponse(String message) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", false);
        result.put("error", message);
        return result;
    }
    
    /**
     * Helper method to create error response with error code
     */
    private Map<String, Object> createErrorResponse(String message, String errorCode) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", false);
        result.put("error", message);
        result.put("errorCode", errorCode);
        return result;
    }
    
    /**
     * Check if response body indicates an error (even with 2xx status code).
     * Bonyad backend error format: {messageEn, messageAr, errorCode}
     */
    private boolean isResponseError(JsonNode body) {
        if (body == null) return false;
        
        // Check for Bonyad error format - if it has errorCode, it's an error
        if (body.has("errorCode") && !body.get("errorCode").isNull() && 
            !body.get("errorCode").asText().isEmpty()) {
            return true;
        }
        
        // Check for Bonyad error format with messageEn/messageAr but no success indicator
        if ((body.has("messageEn") || body.has("messageAr")) && !body.has("token") && !body.has("id")) {
            String messageEn = body.has("messageEn") ? body.get("messageEn").asText("") : "";
            String messageAr = body.has("messageAr") ? body.get("messageAr").asText("") : "";
            if (!messageEn.isEmpty() || !messageAr.isEmpty()) {
                return true;
            }
        }
        
        // Check for explicit success=false
        if (body.has("success") && !body.get("success").asBoolean(true)) {
            return true;
        }
        
        // Check for error field
        if (body.has("error") && !body.get("error").isNull() && !body.get("error").asText().isEmpty()) {
            return true;
        }
        
        // Check for status field indicating error (4xx, 5xx)
        if (body.has("status")) {
            int status = body.get("status").asInt(200);
            if (status >= 400) {
                return true;
            }
        }
        
        // Check for common error message patterns in message field
        if (body.has("message")) {
            String message = body.get("message").asText("").toLowerCase();
            if (message.contains("already exist") || 
                message.contains("duplicate") || 
                message.contains("failed") ||
                message.contains("invalid") ||
                message.contains("error") ||
                message.contains("not found") ||
                message.contains("unauthorized") ||
                message.contains("forbidden")) {
                return true;
            }
        }
        
        return false;
    }
    
    /**
     * Extract error message from response body
     */
    private String extractErrorMessage(JsonNode body) {
        if (body == null) return "Unknown error";
        
        // Try different fields where error message might be
        if (body.has("message") && !body.get("message").isNull()) {
            return body.get("message").asText();
        }
        if (body.has("error") && !body.get("error").isNull()) {
            JsonNode errorNode = body.get("error");
            if (errorNode.isTextual()) {
                return errorNode.asText();
            } else if (errorNode.isObject() && errorNode.has("message")) {
                return errorNode.get("message").asText();
            }
        }
        if (body.has("detail") && !body.get("detail").isNull()) {
            return body.get("detail").asText();
        }
        if (body.has("errors") && body.get("errors").isArray() && body.get("errors").size() > 0) {
            return body.get("errors").get(0).asText();
        }
        
        return body.toString();
    }
    
    /**
     * Parse error from JSON response body (Bonyad format)
     */
    private Map<String, Object> parseErrorFromJson(JsonNode body, String defaultErrorCode) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", false);
        
        String errorMessageEn = null;
        String errorMessageAr = null;
        String errorCode = defaultErrorCode;
        
        // Bonyad backend uses messageEn, messageAr, errorCode format
        if (body.has("messageEn") && !body.get("messageEn").isNull()) {
            errorMessageEn = body.get("messageEn").asText();
        }
        if (body.has("messageAr") && !body.get("messageAr").isNull()) {
            errorMessageAr = body.get("messageAr").asText();
        }
        if (body.has("errorCode") && !body.get("errorCode").isNull()) {
            errorCode = body.get("errorCode").asText();
        }
        
        // Fallback to extractErrorMessage if Bonyad format not found
        if (errorMessageEn == null) {
            errorMessageEn = extractErrorMessage(body);
            errorMessageAr = errorMessageEn;
        }
        if (errorMessageAr == null) {
            errorMessageAr = errorMessageEn;
        }
        
        result.put("error", errorMessageEn);
        result.put("errorEn", errorMessageEn);
        result.put("errorAr", errorMessageAr);
        result.put("errorCode", errorCode);
        result.put("rawResponse", body.toString());
        
        log.info("Parsed error from JSON - errorCode: {}, messageEn: {}, messageAr: {}", 
            errorCode, errorMessageEn, errorMessageAr);
        
        return result;
    }
    
    /**
     * Parse error response from Bonyad backend.
     * Bonyad backend returns errors in format:
     * {
     *   "messageEn": "English error message",
     *   "messageAr": "Arabic error message",
     *   "errorCode": "ERROR_CODE"
     * }
     */
    private Map<String, Object> parseErrorResponse(String responseBody, String defaultErrorCode) {
        Map<String, Object> result = new HashMap<>();
        result.put("success", false);
        
        try {
            // Try to parse as JSON
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            JsonNode errorJson = mapper.readTree(responseBody);
            
            String errorMessageEn = null;
            String errorMessageAr = null;
            String errorCode = defaultErrorCode;
            
            // Bonyad backend uses messageEn, messageAr, errorCode format
            if (errorJson.has("messageEn")) {
                errorMessageEn = errorJson.get("messageEn").asText();
            }
            if (errorJson.has("messageAr")) {
                errorMessageAr = errorJson.get("messageAr").asText();
            }
            if (errorJson.has("errorCode") && !errorJson.get("errorCode").isNull()) {
                errorCode = errorJson.get("errorCode").asText();
            }
            
            // Fallback to other common fields if Bonyad format not found
            if (errorMessageEn == null) {
                if (errorJson.has("message")) {
                    errorMessageEn = errorJson.get("message").asText();
                    errorMessageAr = errorMessageEn; // Use same for Arabic as fallback
                } else if (errorJson.has("error")) {
                    errorMessageEn = errorJson.get("error").asText();
                    errorMessageAr = errorMessageEn;
                } else if (errorJson.has("detail")) {
                    errorMessageEn = errorJson.get("detail").asText();
                    errorMessageAr = errorMessageEn;
                }
            }
            
            // Check for error code in other fields
            if (errorCode.equals(defaultErrorCode)) {
                if (errorJson.has("code") && !errorJson.get("code").isNull()) {
                    errorCode = errorJson.get("code").asText();
                } else if (errorJson.has("status") && !errorJson.get("status").isNull()) {
                    errorCode = "HTTP_" + errorJson.get("status").asText();
                }
            }
            
            result.put("errorEn", errorMessageEn != null ? errorMessageEn : responseBody);
            result.put("errorAr", errorMessageAr != null ? errorMessageAr : responseBody);
            result.put("error", errorMessageEn != null ? errorMessageEn : responseBody); // Default to English
            result.put("errorCode", errorCode);
            result.put("rawResponse", responseBody);
            
            log.info("Parsed Bonyad error response - errorCode: {}, messageEn: {}, messageAr: {}", 
                errorCode, errorMessageEn, errorMessageAr);
            
        } catch (Exception e) {
            // If JSON parsing fails, use raw response
            log.warn("Failed to parse error response as JSON: {}", responseBody);
            result.put("error", responseBody);
            result.put("errorEn", responseBody);
            result.put("errorAr", responseBody);
            result.put("errorCode", defaultErrorCode);
            result.put("rawResponse", responseBody);
        }
        
        return result;
    }
}

