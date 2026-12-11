package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CloudAccountBalanceVO {

    public static final String STATUS_AVAILABLE = "AVAILABLE";
    public static final String STATUS_UNAVAILABLE = "UNAVAILABLE";
    public static final String STATUS_PERMISSION_DENIED = "PERMISSION_DENIED";
    public static final String STATUS_MOCK_MODE = "MOCK_MODE";

    private String status;
    private BigDecimal availableAmount;
    private String currency;
    private String message;
    private boolean fromCache;
    private LocalDateTime updatedAt;
}
