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
public class ObsBucketVO {

    private Long id;
    private Long userId;
    private String ownerUsername;
    private String bucketName;
    private String region;
    private String storageClass;
    private String acl;
    private Integer objectCount;
    private Long totalSizeBytes;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
