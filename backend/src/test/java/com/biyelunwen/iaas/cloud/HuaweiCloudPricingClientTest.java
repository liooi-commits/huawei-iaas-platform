package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.cloud.CloudPricingClient.PriceQuoteResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.huaweicloud.sdk.bss.v2.BssClient;
import com.huaweicloud.sdk.bss.v2.model.ListOnDemandResourceRatingsRequest;
import com.huaweicloud.sdk.bss.v2.model.ListOnDemandResourceRatingsResponse;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class HuaweiCloudPricingClientTest {

    private CloudProperties cloudProperties;
    private BssClient bssClient;
    private HuaweiCloudPricingClient pricingClient;

    @BeforeEach
    void setUp() {
        cloudProperties = new CloudProperties();
        cloudProperties.setMode("huaweicloud");
        cloudProperties.getHuaweicloud().setAk("TEST_REAL_AK_001");
        cloudProperties.getHuaweicloud().setSk("TEST_REAL_SK_001");
        cloudProperties.getHuaweicloud().setProjectId("proj-001");
        cloudProperties.getHuaweicloud().setRegion("cn-north-4");

        bssClient = mock(BssClient.class);
        pricingClient = new HuaweiCloudPricingClient(cloudProperties, bssClient);
    }

    @Test
    void quotesLiveBssOnDemandHourlyPricesForEcsDiskAndEip() {
        ListOnDemandResourceRatingsResponse ecsResp = new ListOnDemandResourceRatingsResponse()
                .withAmount(new BigDecimal("0.3125"))
                .withCurrency("CNY");
        ListOnDemandResourceRatingsResponse diskResp = new ListOnDemandResourceRatingsResponse()
                .withOfficialWebsiteAmount(new BigDecimal("0.0480"))
                .withCurrency("CNY");
        ListOnDemandResourceRatingsResponse eipResp = new ListOnDemandResourceRatingsResponse()
                .withAmount(new BigDecimal("0.1050"))
                .withCurrency("CNY");

        when(bssClient.listOnDemandResourceRatings(any()))
                .thenReturn(ecsResp)
                .thenReturn(diskResp)
                .thenReturn(eipResp);

        PriceQuoteResult ecsQuote = pricingClient.quoteEcsComputeHourly("s6.large.2", 2, 4, "cn-north-4");
        assertThat(ecsQuote.pricingSource()).isEqualTo(CloudPricingClient.SOURCE_HUAWEICLOUD_BSS);
        assertThat(ecsQuote.pricingSourceLabel()).isEqualTo("华为云 BSS 实时询价");
        assertThat(ecsQuote.hourlyPrice()).isEqualByComparingTo("0.3125");
        assertThat(ecsQuote.fallbackReason()).isNull();

        PriceQuoteResult diskQuote = pricingClient.quoteDiskHourly("GPSSD", 40, "cn-north-4");
        assertThat(diskQuote.pricingSource()).isEqualTo(CloudPricingClient.SOURCE_HUAWEICLOUD_BSS);
        assertThat(diskQuote.hourlyPrice()).isEqualByComparingTo("0.0480");
        assertThat(diskQuote.fallbackReason()).isNull();

        PriceQuoteResult eipQuote = pricingClient.quoteEipHourly(5, "cn-north-4");
        assertThat(eipQuote.pricingSource()).isEqualTo(CloudPricingClient.SOURCE_HUAWEICLOUD_BSS);
        assertThat(eipQuote.hourlyPrice()).isEqualByComparingTo("0.1050");
        assertThat(eipQuote.fallbackReason()).isNull();

        ArgumentCaptor<ListOnDemandResourceRatingsRequest> captor =
                ArgumentCaptor.forClass(ListOnDemandResourceRatingsRequest.class);
        verify(bssClient, org.mockito.Mockito.times(3)).listOnDemandResourceRatings(captor.capture());
        assertThat(captor.getAllValues().get(0).getBody().getProductInfos().get(0).getResourceSpec())
                .isEqualTo("s6.large.2.linux");
        assertThat(captor.getAllValues().get(1).getBody().getProductInfos().get(0).getResourceSize())
                .isEqualTo(40);
        assertThat(captor.getAllValues().get(2).getBody().getProductInfos().get(0).getResourceSize())
                .isEqualTo(5);
    }

    @Test
    void fallsBackGracefullyWhenBssDeniesAccessOrCredentialsArePlaceholders() {
        ServiceResponseException forbidden = mock(ServiceResponseException.class);
        when(forbidden.getHttpStatusCode()).thenReturn(403);
        when(forbidden.getErrorCode()).thenReturn("AccessDenied");
        when(forbidden.getErrorMsg()).thenReturn("No BSS permission");
        when(bssClient.listOnDemandResourceRatings(any())).thenThrow(forbidden);

        PriceQuoteResult deniedFallback = pricingClient.quoteEcsComputeHourly("c6.xlarge.2", 4, 8, "cn-north-4");
        assertThat(deniedFallback.pricingSource()).isEqualTo(CloudPricingClient.SOURCE_LOCAL_REFERENCE);
        assertThat(deniedFallback.pricingSourceLabel()).isEqualTo("本地参考价估算");
        assertThat(deniedFallback.hourlyPrice()).isEqualByComparingTo("0.5800");
        assertThat(deniedFallback.fallbackReason()).contains("BSS 询价权限");

        // Custom flavor skips BSS and uses local reference
        PriceQuoteResult customFallback = pricingClient.quoteEcsComputeHourly("custom-2c16g", 2, 16, "cn-north-4");
        assertThat(customFallback.pricingSource()).isEqualTo(CloudPricingClient.SOURCE_LOCAL_REFERENCE);
        assertThat(customFallback.fallbackReason()).contains("非常规自定义规格");

        // Placeholder AK/SK returns graceful fallback without calling BSS SDK
        BssClient untouchedClient = mock(BssClient.class);
        cloudProperties.getHuaweicloud().setAk("<your-ak>");
        cloudProperties.getHuaweicloud().setSk("mock-sk");
        HuaweiCloudPricingClient placeholderClient = new HuaweiCloudPricingClient(cloudProperties, untouchedClient);

        PriceQuoteResult placeholderFallback = placeholderClient.quoteDiskHourly("SSD", 80, "cn-north-4");
        assertThat(placeholderFallback.pricingSource()).isEqualTo(CloudPricingClient.SOURCE_LOCAL_REFERENCE);
        assertThat(placeholderFallback.hourlyPrice()).isEqualByComparingTo("0.1200");
        assertThat(placeholderFallback.fallbackReason()).contains("未配置有效华为云 AK/SK");
        verifyNoInteractions(untouchedClient);
    }
}
