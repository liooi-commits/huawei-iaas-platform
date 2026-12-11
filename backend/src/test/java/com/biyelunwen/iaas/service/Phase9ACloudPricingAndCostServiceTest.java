package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudPricingClient;
import com.biyelunwen.iaas.cloud.CloudPricingClient.PriceQuoteResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.CostEstimateRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.CostEstimateVO;
import com.biyelunwen.iaas.vo.CostOverviewVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Phase9ACloudPricingAndCostServiceTest {

    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private CloudEvsVolumeMapper cloudEvsVolumeMapper;
    @Mock
    private CloudEipMapper cloudEipMapper;

    private CloudProperties cloudProperties;
    private IaasProperties iaasProperties;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        cloudProperties = new CloudProperties();
        cloudProperties.setMode("huaweicloud");
        cloudProperties.getHuaweicloud().setRegion("cn-north-4");
        iaasProperties = new IaasProperties();
        iaasProperties.getCache().setCloudPricingTtlSeconds(1800L);
        objectMapper = new ObjectMapper();
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void cachesLiveBssQuotesInRedisAndBypassesCacheForFallbackQuotes() {
        CloudPricingClient client = mock(CloudPricingClient.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        AtomicReference<String> storedJson = new AtomicReference<>();
        when(valueOps.get(anyString())).thenAnswer(inv -> storedJson.get());
        doAnswer(inv -> {
            storedJson.set(inv.getArgument(1, String.class));
            return null;
        }).when(valueOps).set(anyString(), anyString(), anyLong(), eq(TimeUnit.SECONDS));

        PriceQuoteResult liveQuote = PriceQuoteResult.huaweicloudBss(
                new BigDecimal("0.3100"),
                "已对接华为云费用中心按需实时询价（按小时计费，实际账单以控制台为准）"
        );
        when(client.quoteEcsComputeHourly("s6.large.2", 2, 4, "cn-north-4")).thenReturn(liveQuote);

        CloudPricingService service = new CloudPricingService(
                client, redisTemplate, objectMapper, cloudProperties, iaasProperties);

        PriceQuoteResult first = service.quoteEcsComputeHourly("s6.large.2", 2, 4);
        PriceQuoteResult second = service.quoteEcsComputeHourly("s6.large.2", 2, 4);

        assertThat(first.hourlyPrice()).isEqualByComparingTo("0.3100");
        assertThat(second.hourlyPrice()).isEqualByComparingTo("0.3100");
        assertThat(second.pricingSource()).isEqualTo(CloudPricingClient.SOURCE_HUAWEICLOUD_BSS);
        verify(client, times(1)).quoteEcsComputeHourly("s6.large.2", 2, 4, "cn-north-4");
        verify(valueOps, times(1)).set(
                eq("iaas:cloud:pricing:huaweicloud:cn-north-4:ecs:s6.large.2"),
                anyString(),
                eq(1800L),
                eq(TimeUnit.SECONDS)
        );

        // Fallback quote should NOT be written to Redis cache
        AtomicReference<String> fallbackStored = new AtomicReference<>();
        when(valueOps.get("iaas:cloud:pricing:huaweicloud:cn-north-4:disk:SSD:80")).thenAnswer(inv -> fallbackStored.get());
        when(client.quoteDiskHourly("SSD", 80, "cn-north-4")).thenReturn(
                PriceQuoteResult.localReference(new BigDecimal("0.1200"), "本地估算", "BSS 限流")
        );
        PriceQuoteResult disk1 = service.quoteDiskHourly("SSD", 80);
        PriceQuoteResult disk2 = service.quoteDiskHourly("SSD", 80);
        assertThat(disk1.pricingSource()).isEqualTo(CloudPricingClient.SOURCE_LOCAL_REFERENCE);
        assertThat(disk2.fallbackReason()).isEqualTo("BSS 限流");
        verify(client, times(2)).quoteDiskHourly("SSD", 80, "cn-north-4");
    }

    @Test
    void costAnalyticsPopulatesLiveBssMetadataAndFallsBackHonestlyOnPartialFallback() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudPricingClient liveClient = mock(CloudPricingClient.class);
        when(liveClient.quoteEcsComputeHourly("s6.large.2", 2, 4, "cn-north-4"))
                .thenReturn(PriceQuoteResult.huaweicloudBss(new BigDecimal("0.3000"), "BSS 实时询价"));
        when(liveClient.quoteDiskHourly("GPSSD", 40, "cn-north-4"))
                .thenReturn(PriceQuoteResult.huaweicloudBss(new BigDecimal("0.0450"), "BSS 实时询价"));
        when(liveClient.quoteEipHourly(5, "cn-north-4"))
                .thenReturn(PriceQuoteResult.huaweicloudBss(new BigDecimal("0.0950"), "BSS 实时询价"));

        CloudPricingService pricingService = new CloudPricingService(liveClient, cloudProperties);
        CostAnalyticsService analyticsService = new CostAnalyticsService(
                cloudEcsInstanceMapper, cloudEvsVolumeMapper, cloudEipMapper, cloudProperties, pricingService);

        CostEstimateRequest req = new CostEstimateRequest();
        req.setVcpu(2);
        req.setMemoryGb(4);
        req.setSystemDiskGb(40);
        req.setSystemDiskType("GPSSD");

        CostEstimateVO est = analyticsService.estimateCost(req);
        assertThat(est.getPricingSource()).isEqualTo(CloudPricingClient.SOURCE_HUAWEICLOUD_BSS);
        assertThat(est.getPricingSourceLabel()).isEqualTo("华为云 BSS 实时询价");
        assertThat(est.getFallbackReason()).isNull();
        assertThat(est.getHourlyCost()).isEqualTo(0.345);

        CloudEcsInstance ecs = new CloudEcsInstance();
        ecs.setId(1L);
        ecs.setUserId(2L);
        ecs.setInstanceName("web-01");
        ecs.setFlavorId("s6.large.2");
        ecs.setVcpu(2);
        ecs.setMemoryGb(4);
        ecs.setSystemDiskGb(40);
        ecs.setSystemDiskType("GPSSD");
        ecs.setStatus("RUNNING");
        ecs.setSavedIdleHours(2);

        CloudEip eip = new CloudEip();
        eip.setId(5L);
        eip.setUserId(2L);
        eip.setBandwidthMbps(5);
        eip.setStatus("BOUND");

        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of(ecs));
        when(cloudEvsVolumeMapper.selectList(any())).thenReturn(List.of());
        when(cloudEipMapper.selectList(any())).thenReturn(List.of(eip));

        CostOverviewVO liveOverview = analyticsService.getCostOverview();
        assertThat(liveOverview.getPricingSource()).isEqualTo(CloudPricingClient.SOURCE_HUAWEICLOUD_BSS);
        assertThat(liveOverview.getCurrentHourlyCost()).isEqualTo(0.44);
        assertThat(liveOverview.getFallbackReason()).isNull();

        // If any component falls back to LOCAL_REFERENCE, aggregate pricingSource honestly as LOCAL_REFERENCE
        when(liveClient.quoteEipHourly(5, "cn-north-4")).thenReturn(
                PriceQuoteResult.localReference(
                        new BigDecimal("0.0950"),
                        "部分降级本地参考价",
                        "BSS 实时询价暂不可用（当前 IAM 账号缺少 BSS 询价权限），已自动降级为本地参考价估算"
                )
        );
        CostOverviewVO mixedOverview = analyticsService.getCostOverview();
        assertThat(mixedOverview.getPricingSource()).isEqualTo(CloudPricingClient.SOURCE_LOCAL_REFERENCE);
        assertThat(mixedOverview.getPricingSourceLabel()).isEqualTo("本地参考价估算");
        assertThat(mixedOverview.getFallbackReason()).contains("BSS 询价权限");
    }
}
