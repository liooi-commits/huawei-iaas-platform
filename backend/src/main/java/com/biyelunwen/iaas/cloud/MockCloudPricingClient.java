package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.util.HuaweiFlavorCatalog;
import com.biyelunwen.iaas.vo.CloudAccountBalanceVO;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockCloudPricingClient implements CloudPricingClient {

    private static final String MOCK_NOTE = "当前处于 Mock 沙箱模式，按华为云公开按需参考单价估算";

    @Override
    public PriceQuoteResult quoteEcsComputeHourly(String flavorId, int vcpu, int memoryGb, String region) {
        double price = resolveEcsComputePrice(flavorId, vcpu, memoryGb);
        return PriceQuoteResult.localReference(BigDecimal.valueOf(price), MOCK_NOTE, null);
    }

    @Override
    public PriceQuoteResult quoteDiskHourly(String diskType, int sizeGb, String region) {
        double price = HuaweiFlavorCatalog.diskHourlyCost(sizeGb, diskType);
        return PriceQuoteResult.localReference(BigDecimal.valueOf(price), MOCK_NOTE, null);
    }

    @Override
    public PriceQuoteResult quoteEipHourly(int bandwidthMbps, String region) {
        double price = HuaweiFlavorCatalog.eipHourlyCost(bandwidthMbps);
        return PriceQuoteResult.localReference(BigDecimal.valueOf(price), MOCK_NOTE, null);
    }

    @Override
    public CloudAccountBalanceVO queryAccountBalance() {
        return CloudAccountBalanceVO.builder()
                .status(CloudAccountBalanceVO.STATUS_MOCK_MODE)
                .availableAmount(null)
                .currency(null)
                .message("当前处于 Mock 沙箱模式，未对接真实华为云账户余额")
                .fromCache(false)
                .updatedAt(LocalDateTime.now())
                .build();
    }

    static double resolveEcsComputePrice(String flavorId, int vcpu, int memoryGb) {
        if (StringUtils.hasText(flavorId)) {
            return HuaweiFlavorCatalog.findByFlavorId(flavorId)
                    .map(HuaweiFlavorCatalog.OfficialFlavor::hourlyPrice)
                    .orElseGet(() -> HuaweiFlavorCatalog.computeHourlyCost(vcpu, memoryGb));
        }
        return HuaweiFlavorCatalog.computeHourlyCost(vcpu, memoryGb);
    }
}
