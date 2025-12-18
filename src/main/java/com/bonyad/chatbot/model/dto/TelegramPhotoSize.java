package com.bonyad.chatbot.model.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class TelegramPhotoSize {
    @JsonProperty("file_id")
    private String fileId;
    
    @JsonProperty("file_unique_id")
    private String fileUniqueId;
    
    @JsonProperty("width")
    private Integer width;
    
    @JsonProperty("height")
    private Integer height;
    
    @JsonProperty("file_size")
    private Long fileSize;
}

