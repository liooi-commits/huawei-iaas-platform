package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.cloud.PaginationGuard.PageSlice;
import com.biyelunwen.iaas.cloud.PaginationGuard.PaginatedResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.service.CloudPricingService;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.vo.CloudAccountBalanceVO;
import com.biyelunwen.iaas.vo.ImageOptionVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.huaweicloud.sdk.bss.v2.BssClient;
import com.huaweicloud.sdk.bss.v2.model.AccountBalanceV3;
import com.huaweicloud.sdk.bss.v2.model.ListOnDemandResourceRatingsRequest;
import com.huaweicloud.sdk.bss.v2.model.ListOnDemandResourceRatingsResponse;
import com.huaweicloud.sdk.bss.v2.model.ShowCustomerAccountBalancesRequest;
import com.huaweicloud.sdk.bss.v2.model.ShowCustomerAccountBalancesResponse;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.huaweicloud.sdk.ecs.v2.EcsClient;
import com.huaweicloud.sdk.ecs.v2.model.ListServersDetailsRequest;
import com.huaweicloud.sdk.ecs.v2.model.ListServersDetailsResponse;
import com.huaweicloud.sdk.ecs.v2.model.ServerDetail;
import com.huaweicloud.sdk.ims.v2.ImsClient;
import com.huaweicloud.sdk.ims.v2.model.ImageInfo;
import com.huaweicloud.sdk.ims.v2.model.ListImagesRequest;
import com.huaweicloud.sdk.ims.v2.model.ListImagesResponse;
import com.huaweicloud.sdk.ims.v2.model.PageInfo;
import com.obs.services.ObsClient;
import com.obs.services.model.ListBucketsRequest;
import com.obs.services.model.ListBucketsResult;
import com.obs.services.model.ObsBucket;
import com.obs.services.model.Owner;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Phase10BPaginationAndPricingBalanceTest {

    @Test
    void paginationGuardHandlesMultiPageCycleDetectionAndCircuitBreaker() {
        // Multi-page marker stop cleanly when last page < pageSize
        PaginatedResult<String> twoPages = PaginationGuard.paginateByMarker(
                10,
                2,
                marker -> marker == null ? List.of("id-1", "id-2") : List.of("id-3"),
                id -> id
        );
        assertThat(twoPages.items()).containsExactly("id-1", "id-2", "id-3");
        assertThat(twoPages.pagesFetched()).isEqualTo(2);
        assertThat(twoPages.truncated()).isFalse();
        assertThat(PaginationGuard.consumeLastTruncated()).isFalse();

        // Repeated marker cycle guard stops without infinite loop
        AtomicInteger cycleCalls = new AtomicInteger(0);
        PaginatedResult<String> cycled = PaginationGuard.paginateByMarker(
                10,
                2,
                marker -> {
                    cycleCalls.incrementAndGet();
                    return List.of("dup-1", "dup-2");
                },
                id -> "same-marker"
        );
        assertThat(cycleCalls.get()).isEqualTo(2);
        assertThat(cycled.truncated()).isFalse();

        // MaxPages circuit-breaker breaks at limit and marks truncated=true
        AtomicInteger breakerCalls = new AtomicInteger(0);
        PaginatedResult<String> broken = PaginationGuard.paginateByMarker(
                3,
                2,
                marker -> {
                    int page = breakerCalls.incrementAndGet();
                    return List.of("p" + page + "-a", "p" + page + "-b");
                },
                id -> id
        );
        assertThat(breakerCalls.get()).isEqualTo(3);
        assertThat(broken.items()).hasSize(6);
        assertThat(broken.truncated()).isTrue();
        assertThat(PaginationGuard.consumeLastTruncated()).isTrue();
        assertThat(PaginationGuard.consumeLastTruncated()).isFalse();

        // Offset pagination stops on partial page & trips on maxPages
        PaginatedResult<Integer> offsetPaged = PaginationGuard.paginateByOffset(
                2,
                3,
                0,
                offset -> offset == 0 ? List.of(1, 2, 3) : List.of(4, 5, 6)
        );
        assertThat(offsetPaged.items()).containsExactly(1, 2, 3, 4, 5, 6);
        assertThat(offsetPaged.truncated()).isTrue();
    }

    @Test
    void adaptersPaginateAcrossMultiplePagesForEcsImsAndObsBuckets() {
        CloudProperties cloudProps = new CloudProperties();
        cloudProps.setMode("huaweicloud");
        cloudProps.getHuaweicloud().setRegion("cn-north-4");
        cloudProps.getHuaweicloud().setAk("AK_REAL_1234");
        cloudProps.getHuaweicloud().setSk("SK_REAL_1234");
        cloudProps.getHuaweicloud().setProjectId("proj-001");

        IaasProperties iaasProps = new IaasProperties();
        iaasProps.getCloudSync().setMaxPages(10);
        iaasProps.getCloudSync().setPageSize(2);
        HuaweiCloudHttpConfigFactory factory = new HuaweiCloudHttpConfigFactory(iaasProps);

        // ECS multi-page
        EcsClient ecsSdk = mock(EcsClient.class);
        when(ecsSdk.listServersDetails(any(ListServersDetailsRequest.class)))
                .thenAnswer(inv -> {
                    ListServersDetailsRequest req = inv.getArgument(0);
                    if (req.getMarker() == null) {
                        return new ListServersDetailsResponse().withServers(List.of(
                                new ServerDetail().withId("srv-1").withName("ecs-1").withStatus("ACTIVE"),
                                new ServerDetail().withId("srv-2").withName("ecs-2").withStatus("ACTIVE")
                        ));
                    }
                    return new ListServersDetailsResponse().withServers(List.of(
                            new ServerDetail().withId("srv-3").withName("ecs-3").withStatus("SHUTOFF")
                    ));
                });
        HuaweiCloudEcsClient ecsAdapter = new HuaweiCloudEcsClient(cloudProps, null, factory, null);
        // Inject mock SDK client via reflection on volatile field
        setField(ecsAdapter, "ecsClient", ecsSdk);
        List<CloudEcsClient.CloudServerSnapshot> servers = ecsAdapter.listCloudServers();
        assertThat(servers).hasSize(3);
        assertThat(servers).extracting(CloudEcsClient.CloudServerSnapshot::cloudInstanceId)
                .containsExactly("srv-1", "srv-2", "srv-3");

        // IMS multi-page with PageInfo.nextMarker
        ImsClient imsSdk = mock(ImsClient.class);
        when(imsSdk.listImages(any(ListImagesRequest.class)))
                .thenAnswer(inv -> {
                    ListImagesRequest req = inv.getArgument(0);
                    if (req.getMarker() == null) {
                        return new ListImagesResponse()
                                .withImages(List.of(
                                        new ImageInfo().withId("img-1").withName("Ubuntu 22.04"),
                                        new ImageInfo().withId("img-2").withName("EulerOS 2.10")
                                ))
                                .withPageInfo(new PageInfo().withNextMarker("img-next-2"));
                    }
                    return new ListImagesResponse()
                            .withImages(List.of(new ImageInfo().withId("img-3").withName("AlmaLinux 9")))
                            .withPageInfo(new PageInfo().withNextMarker(null));
                });
        HuaweiCloudCatalogClient catalogAdapter = new HuaweiCloudCatalogClient(cloudProps, null, factory, null);
        setField(catalogAdapter, "imsClient", imsSdk);
        List<ImageOptionVO> images = catalogAdapter.listPublicImages();
        assertThat(images).hasSize(3);
        assertThat(images).extracting(ImageOptionVO::getId).containsExactly("img-1", "img-2", "img-3");

        // OBS multi-page via listBucketsV2
        ObsClient obsSdk = mock(ObsClient.class);
        when(obsSdk.listBucketsV2(any(ListBucketsRequest.class)))
                .thenAnswer(inv -> {
                    ListBucketsRequest req = inv.getArgument(0);
                    if (req.getMarker() == null) {
                        return new ListBucketsResult(
                                List.of(new ObsBucket("b-1", "cn-north-4"), new ObsBucket("b-2", "cn-north-4")),
                                new Owner(),
                                true,
                                null,
                                2,
                                "b-2"
                        );
                    }
                    return new ListBucketsResult(
                            List.of(new ObsBucket("b-3", "cn-north-4")),
                            new Owner(),
                            false,
                            "b-2",
                            2,
                            null
                    );
                });
        HuaweiCloudObsClient obsAdapter = new HuaweiCloudObsClient(cloudProps, factory, null);
        setField(obsAdapter, "obsClient", obsSdk);
        List<CloudObsClient.CloudBucketSnapshot> buckets = obsAdapter.listCloudBuckets();
        assertThat(buckets).hasSize(3);
        assertThat(buckets).extracting(CloudObsClient.CloudBucketSnapshot::bucketName)
                .containsExactly("b-1", "b-2", "b-3");
    }

    @Test
    @SuppressWarnings("unchecked")
    void pricingHardensLinuxSuffixResolvesProjectIdAndEnforcesTriStateBalanceContract() {
        assertThat(HuaweiCloudPricingClient.normalizeEcsResourceSpec("s6.large.2")).isEqualTo("s6.large.2.linux");
        assertThat(HuaweiCloudPricingClient.normalizeEcsResourceSpec("s6.large.2.linux")).isEqualTo("s6.large.2.linux");
        assertThat(HuaweiCloudPricingClient.normalizeEcsResourceSpec("c6.large.2.WIN")).isEqualTo("c6.large.2.WIN");

        CloudProperties props = new CloudProperties();
        props.setMode("huaweicloud");
        props.getHuaweicloud().setAk("TEST_AK_UNIT_9999");
        props.getHuaweicloud().setSk("TEST_SK_UNIT_9999");
        props.getHuaweicloud().setRegion("cn-east-3");
        props.getHuaweicloud().setProjectId("");

        CloudIamClient iamClient = mock(CloudIamClient.class);
        when(iamClient.listProjects()).thenReturn(List.of(
                new CloudIamClient.CloudProjectInfo("proj-sh1-discovered", "cn-east-3", "dom-1", true)
        ));
        CloudProjectResolver resolver = new CloudProjectResolver(props, iamClient);

        BssClient bssSdk = mock(BssClient.class);
        when(bssSdk.listOnDemandResourceRatings(any()))
                .thenReturn(new ListOnDemandResourceRatingsResponse().withAmount(new BigDecimal("0.4200")));

        HuaweiCloudPricingClient pricingClient = new HuaweiCloudPricingClient(
                props, resolver, new HuaweiCloudHttpConfigFactory(), null);
        setField(pricingClient, "bssClient", bssSdk);

        pricingClient.quoteEcsComputeHourly("c6.large.2.linux", 2, 4, "cn-east-3");
        ArgumentCaptor<ListOnDemandResourceRatingsRequest> reqCaptor =
                ArgumentCaptor.forClass(ListOnDemandResourceRatingsRequest.class);
        verify(bssSdk).listOnDemandResourceRatings(reqCaptor.capture());
        assertThat(reqCaptor.getValue().getBody().getProjectId()).isEqualTo("proj-sh1-discovered");
        assertThat(reqCaptor.getValue().getBody().getProductInfos().get(0).getResourceSpec())
                .isEqualTo("c6.large.2.linux");

        // Tri-state balance: AVAILABLE with Fen (measureId=3) -> scaled to Yuan 1234.56
        when(bssSdk.showCustomerAccountBalances(any(ShowCustomerAccountBalancesRequest.class)))
                .thenReturn(new ShowCustomerAccountBalancesResponse()
                        .withCurrency("CNY")
                        .withMeasureId(3)
                        .withAccountBalances(List.of(
                                new AccountBalanceV3().withAccountType(2).withAmount(new BigDecimal("50000")),
                                new AccountBalanceV3().withAccountType(1).withAmount(new BigDecimal("123456")).withMeasureId(3).withCurrency("CNY")
                        )));

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        AtomicReference<String> cachedBalance = new AtomicReference<>();
        when(valueOps.get(CloudPricingService.BALANCE_KEY_PREFIX + "huaweicloud")).thenAnswer(inv -> cachedBalance.get());
        doAnswer(inv -> {
            cachedBalance.set(inv.getArgument(1, String.class));
            return null;
        }).when(valueOps).set(eq(CloudPricingService.BALANCE_KEY_PREFIX + "huaweicloud"), anyString(), anyLong(), eq(TimeUnit.SECONDS));

        ObjectMapper om = new ObjectMapper().registerModule(new JavaTimeModule());
        CloudPricingService pricingService = new CloudPricingService(
                pricingClient, redis, om, props, new IaasProperties());

        CloudAccountBalanceVO first = pricingService.getAccountBalance();
        assertThat(first.getStatus()).isEqualTo(CloudAccountBalanceVO.STATUS_AVAILABLE);
        assertThat(first.getAvailableAmount()).isEqualByComparingTo("1234.56");
        assertThat(first.getCurrency()).isEqualTo("CNY");
        assertThat(first.isFromCache()).isFalse();

        CloudAccountBalanceVO second = pricingService.getAccountBalance();
        assertThat(second.isFromCache()).isTrue();
        assertThat(second.getAvailableAmount()).isEqualByComparingTo("1234.56");
        verify(bssSdk, times(1)).showCustomerAccountBalances(any());

        // PERMISSION_DENIED and UNAVAILABLE must keep availableAmount == null and MUST NOT write Redis cache
        cachedBalance.set(null);
        ServiceResponseException sre403 = mock(ServiceResponseException.class);
        when(sre403.getHttpStatusCode()).thenReturn(403);
        when(sre403.getErrorCode()).thenReturn("AccessDenied");
        when(sre403.getErrorMsg()).thenReturn("No BSS balance permission");
        when(bssSdk.showCustomerAccountBalances(any())).thenThrow(sre403);

        CloudAccountBalanceVO denied = pricingService.getAccountBalance();
        assertThat(denied.getStatus()).isEqualTo(CloudAccountBalanceVO.STATUS_PERMISSION_DENIED);
        assertThat(denied.getAvailableAmount()).isNull();
        assertThat(denied.getCurrency()).isNull();
        verify(valueOps, times(1)).set(anyString(), anyString(), anyLong(), eq(TimeUnit.SECONDS));

        // Mock mode -> MOCK_MODE + null amount + never cached
        CloudProperties mockProps = new CloudProperties();
        mockProps.setMode("mock");
        StringRedisTemplate mockRedis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> mockValOps = mock(ValueOperations.class);
        when(mockRedis.opsForValue()).thenReturn(mockValOps);
        CloudPricingService mockService = new CloudPricingService(
                new MockCloudPricingClient(), mockRedis, om, mockProps, new IaasProperties());
        CloudAccountBalanceVO mockBalance = mockService.getAccountBalance();
        assertThat(mockBalance.getStatus()).isEqualTo(CloudAccountBalanceVO.STATUS_MOCK_MODE);
        assertThat(mockBalance.getAvailableAmount()).isNull();
        verify(mockValOps, never()).set(anyString(), anyString(), anyLong(), any());
    }

    private static void setField(Object target, String fieldName, Object value) {
        try {
            var field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }
}
