package com.biyelunwen.iaas.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class QuotaRequestReviewDTO {

    @Size(max = 500, message = "审批意见不能超过 500 个字符")
    private String reviewComment;
}
