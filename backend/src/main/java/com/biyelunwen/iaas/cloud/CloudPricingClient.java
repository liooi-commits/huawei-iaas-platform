package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.vo.CloudAccountBalanceVO;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

public interface CloudPricingClient {

    String SOURCE_HUAWEICLOUD_BSS = "HUAWEICLOUD_BSS";
    String SOURCE_LOCAL_REFERENCE = "LOCAL_REFERENCE";

    String LABEL_HUAWEICLOUD_BSS = "华为云 BSS 实时询价";
    String LABEL_LOCAL_REFERENCE = "本地参考价估算";

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PriceQuoteResult(
            BigDecimal hourlyPrice,
            String pricingSource,
            String pricingSourceLabel,
            String pricingNote,
            String fallbackReason
    ) {
        @JsonIgnore
        public boolean isLiveBss() {
            return SOURCE_HUAWEICLOUD_BSS.equals(pricingSource);
        }

        public static PriceQuoteResult huaweicloudBss(BigDecimal hourlyPrice, String pricingNote) {
            BigDecimal normalized = normalize(hourlyPrice);
            return new PriceQuoteResult(
                    normalized,
                    SOURCE_HUAWEICLOUD_BSS,
                    LABEL_HUAWEICLOUD_BSS,
                    pricingNote,
                    null
            );
        }

        public static PriceQuoteResult localReference(BigDecimal hourlyPrice,
                                                      String pricingNote,
                                                      String fallbackReason) {
            BigDecimal normalized = normalize(hourlyPrice);
            return new PriceQuoteResult(
                    normalized,
                    SOURCE_LOCAL_REFERENCE,
                    LABEL_LOCAL_REFERENCE,
                    pricingNote,
                    fallbackReason
            );
        }

        private static BigDecimal normalize(BigDecimal val) {
            if (val == null) {
                return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
            }
            return val.setScale(4, RoundingMode.HALF_UP);
        }
    }

    PriceQuoteResult quoteEcsComputeHourly(String flavorId, int vcpu, int memoryGb, String region);

    PriceQuoteResult quoteDiskHourly(String diskType, int sizeGb, String region);

    PriceQuoteResult quoteEipHourly(int bandwidthMbps, String region);

    default CloudAccountBalanceVO queryAccountBalance() {
        return CloudAccountBalanceVO.builder()
                .status(CloudAccountBalanceVO.STATUS_UNAVAILABLE)
                .availableAmount(null)
                .currency(null)
                .message("当前定价适配器未实现账户余额查询")
                .fromCache(false)
                .updatedAt(LocalDateTime.now())
                .build();
    }
}
