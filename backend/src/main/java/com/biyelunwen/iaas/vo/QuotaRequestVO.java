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
public class QuotaRequestVO {

    private Long id;
    private Long userId;
    private String username;
    private String nickname;

    private Integer currentMaxEcsCount;
    private Integer currentMaxVcpu;
    private Integer currentMaxMemoryGb;
    private Integer currentMaxEvsGb;
    private Integer currentMaxEipCount;

    private Integer requestedMaxEcsCount;
    private Integer requestedMaxVcpu;
    private Integer requestedMaxMemoryGb;
    private Integer requestedMaxEvsGb;
    private Integer requestedMaxEipCount;

    private String reason;
    private String status;
    private Long reviewerId;
    private String reviewerUsername;
    private String reviewComment;
    private LocalDateTime reviewedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
