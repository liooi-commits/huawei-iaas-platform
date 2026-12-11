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
public class ObsPresignVO {

    private Long bucketId;
    private Long objectId;
    private String objectKey;
    private String url;
    private int expireSeconds;
    private LocalDateTime expiresAt;
    private String mode;
}
