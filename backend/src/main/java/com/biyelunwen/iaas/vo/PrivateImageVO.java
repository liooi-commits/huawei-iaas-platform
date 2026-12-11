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
public class PrivateImageVO {

    private Long id;
    private Long userId;
    private String ownerUsername;
    private Long sourceEcsId;
    private String sourceEcsName;
    private String cloudImageId;
    private String name;
    private String description;
    private String osType;
    private Integer minDiskGb;
    private Long sizeMb;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
