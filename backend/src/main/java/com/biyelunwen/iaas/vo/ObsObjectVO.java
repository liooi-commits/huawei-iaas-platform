package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ObsObjectVO {

    private Long id;
    private Long bucketId;
    private Long userId;
    private String objectKey;
    private Long sizeBytes;
    private String contentType;
    private String etag;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
