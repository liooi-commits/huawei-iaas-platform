package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.biyelunwen.iaas.util.HuaweiFlavorCatalog;
import com.biyelunwen.iaas.vo.CloudAccountBalanceVO;
import com.huaweicloud.sdk.bss.v2.BssClient;
import com.huaweicloud.sdk.bss.v2.model.AccountBalanceV3;
import com.huaweicloud.sdk.bss.v2.model.DemandDiscountRatingResult;
import com.huaweicloud.sdk.bss.v2.model.DemandProductInfo;
import com.huaweicloud.sdk.bss.v2.model.DemandProductRatingResult;
import com.huaweicloud.sdk.bss.v2.model.ListOnDemandResourceRatingsRequest;
import com.huaweicloud.sdk.bss.v2.model.ListOnDemandResourceRatingsResponse;
import com.huaweicloud.sdk.bss.v2.model.RateOnDemandReq;
import com.huaweicloud.sdk.bss.v2.model.ShowCustomerAccountBalancesRequest;
import com.huaweicloud.sdk.bss.v2.model.ShowCustomerAccountBalancesResponse;
import com.huaweicloud.sdk.bss.v2.region.BssRegion;
import com.huaweicloud.sdk.core.auth.GlobalCredentials;
import com.huaweicloud.sdk.core.exception.SdkException;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "huaweicloud")
public class HuaweiCloudPricingClient implements CloudPricingClient {

    private static final String LIVE_BSS_NOTE = "已对接华为云费用中心按需实时询价（按小时计费，实际账单以控制台为准）";
    private static final String FALLBACK_NOTE = "当前按本地公开按需参考单价估算（实际账单以华为云控制台为准）";

    private final CloudProperties cloudProperties;
    private final CloudProjectResolver cloudProjectResolver;
    private final HuaweiCloudHttpConfigFactory httpConfigFactory;
    private final CloudCallExecutor cloudCallExecutor;
    private volatile BssClient bssClient;

    @Autowired
    public HuaweiCloudPricingClient(CloudProperties cloudProperties,
                                    @Autowired(required = false) CloudProjectResolver cloudProjectResolver,
                                    @Autowired(required = false) HuaweiCloudHttpConfigFactory httpConfigFactory,
                                    @Autowired(required = false) CloudCallExecutor cloudCallExecutor) {
        this.cloudProperties = cloudProperties;
        this.cloudProjectResolver = cloudProjectResolver;
        this.httpConfigFactory = httpConfigFactory != null ? httpConfigFactory : new HuaweiCloudHttpConfigFactory();
        this.cloudCallExecutor = cloudCallExecutor;
    }

    public HuaweiCloudPricingClient(CloudProperties cloudProperties) {
        this(cloudProperties, null, null, null);
    }

    HuaweiCloudPricingClient(CloudProperties cloudProperties, BssClient bssClient) {
        this(cloudProperties, null, null, null);
        this.bssClient = bssClient;
    }

    @Override
    public PriceQuoteResult quoteEcsComputeHourly(String flavorId, int vcpu, int memoryGb, String region) {
        Supplier<BigDecimal> fallback = () -> BigDecimal.valueOf(
                MockCloudPricingClient.resolveEcsComputePrice(flavorId, vcpu, memoryGb));

        if (!StringUtils.hasText(flavorId) || flavorId.trim().toLowerCase(Locale.ROOT).startsWith("custom-")) {
            return PriceQuoteResult.localReference(
                    fallback.get(),
                    FALLBACK_NOTE,
                    "非常规自定义规格暂不支持官方 BSS 询价，已自动降级为本地参考价估算"
            );
        }

        String resourceSpec = normalizeEcsResourceSpec(flavorId);

        DemandProductInfo productInfo = new DemandProductInfo()
                .withId("ecs-compute-1")
                .withCloudServiceType("hws.service.type.ec2")
                .withResourceType("hws.resource.type.vm")
                .withResourceSpec(resourceSpec)
                .withRegion(resolveRegion(region))
                .withUsageFactor("Duration")
                .withUsageValue(BigDecimal.ONE)
                .withUsageMeasureId(4)
                .withSubscriptionNum(1);

        return queryBssHourlyRating(productInfo, fallback);
    }

    @Override
    public PriceQuoteResult quoteDiskHourly(String diskType, int sizeGb, String region) {
        Supplier<BigDecimal> fallback = () -> BigDecimal.valueOf(
                HuaweiFlavorCatalog.diskHourlyCost(sizeGb, diskType));

        if (sizeGb <= 0) {
            return PriceQuoteResult.localReference(BigDecimal.ZERO, FALLBACK_NOTE, null);
        }

        String normalizedType = StringUtils.hasText(diskType)
                ? diskType.trim().toUpperCase(Locale.ROOT)
                : "GPSSD";

        DemandProductInfo productInfo = new DemandProductInfo()
                .withId("evs-disk-1")
                .withCloudServiceType("hws.service.type.evs")
                .withResourceType("hws.resource.type.volume")
                .withResourceSpec(normalizedType)
                .withRegion(resolveRegion(region))
                .withResourceSize(sizeGb)
                .withSizeMeasureId(17)
                .withUsageFactor("Duration")
                .withUsageValue(BigDecimal.ONE)
                .withUsageMeasureId(4)
                .withSubscriptionNum(1);

        return queryBssHourlyRating(productInfo, fallback);
    }

    @Override
    public PriceQuoteResult quoteEipHourly(int bandwidthMbps, String region) {
        int bw = Math.max(1, bandwidthMbps);
        Supplier<BigDecimal> fallback = () -> BigDecimal.valueOf(
                HuaweiFlavorCatalog.eipHourlyCost(bw));

        DemandProductInfo productInfo = new DemandProductInfo()
                .withId("eip-bw-1")
                .withCloudServiceType("hws.service.type.vpc")
                .withResourceType("hws.resource.type.bandwidth")
                .withResourceSpec("19_bgp")
                .withRegion(resolveRegion(region))
                .withResourceSize(bw)
                .withSizeMeasureId(15)
                .withUsageFactor("Duration")
                .withUsageValue(BigDecimal.ONE)
                .withUsageMeasureId(4)
                .withSubscriptionNum(1);

        return queryBssHourlyRating(productInfo, fallback);
    }

    private PriceQuoteResult queryBssHourlyRating(DemandProductInfo productInfo,
                                                  Supplier<BigDecimal> localFallbackSupplier) {
        if (!hasValidCredentials()) {
            return PriceQuoteResult.localReference(
                    localFallbackSupplier.get(),
                    FALLBACK_NOTE,
                    "未配置有效华为云 AK/SK，已自动降级为本地参考价估算"
            );
        }

        try {
            RateOnDemandReq body = new RateOnDemandReq()
                    .withInquiryPrecision(1)
                    .withProductInfos(List.of(productInfo));
            String projectId = cloudProjectResolver != null
                    ? cloudProjectResolver.resolveProjectId(productInfo.getRegion())
                    : (cloudProperties.getHuaweicloud() != null ? cloudProperties.getHuaweicloud().getProjectId() : null);
            if (StringUtils.hasText(projectId) && !isPlaceholder(projectId)) {
                body.withProjectId(projectId.trim());
            }

            ListOnDemandResourceRatingsRequest request = new ListOnDemandResourceRatingsRequest().withBody(body);
            ListOnDemandResourceRatingsResponse response = cloudCallExecutor != null
                    ? cloudCallExecutor.execute("BSS", "listOnDemandResourceRatings", productInfo.getRegion(), true,
                    () -> getBssClient().listOnDemandResourceRatings(request))
                    : getBssClient().listOnDemandResourceRatings(request);
            BigDecimal amount = extractPositiveHourlyAmount(response);
            if (amount != null && amount.compareTo(BigDecimal.ZERO) > 0) {
                return PriceQuoteResult.huaweicloudBss(amount, LIVE_BSS_NOTE);
            }

            log.warn("Huawei Cloud BSS returned empty or zero rating for spec={}, falling back to local reference",
                    productInfo.getResourceSpec());
            return PriceQuoteResult.localReference(
                    localFallbackSupplier.get(),
                    FALLBACK_NOTE,
                    "华为云 BSS 返回空报价或零元报价，已自动降级为本地参考价估算"
            );
        } catch (ServiceResponseException ex) {
            HuaweiCloudErrorTranslator.DiagnosticResult diag = HuaweiCloudErrorTranslator.classifyError(ex);
            String shortReason = conciseCategoryReason(diag.diagnosticCategory());
            log.warn("Huawei Cloud BSS rating call failed (status={}, code={}, category={}): {}",
                    ex.getHttpStatusCode(), ex.getErrorCode(), diag.diagnosticCategory(), ex.getErrorMsg());
            return PriceQuoteResult.localReference(
                    localFallbackSupplier.get(),
                    FALLBACK_NOTE,
                    "BSS 实时询价暂不可用（" + shortReason + "），已自动降级为本地参考价估算"
            );
        } catch (SdkException ex) {
            log.warn("Huawei Cloud BSS SDK error while querying rating: {}", ex.getMessage());
            return PriceQuoteResult.localReference(
                    localFallbackSupplier.get(),
                    FALLBACK_NOTE,
                    "BSS 实时询价暂不可用（云端网络连接或 SDK 调用异常），已自动降级为本地参考价估算"
            );
        } catch (Exception ex) {
            log.warn("Unexpected error during Huawei Cloud BSS rating lookup: {}", ex.getMessage());
            return PriceQuoteResult.localReference(
                    localFallbackSupplier.get(),
                    FALLBACK_NOTE,
                    "BSS 实时询价暂不可用（服务异常），已自动降级为本地参考价估算"
            );
        }
    }

    @Override
    public CloudAccountBalanceVO queryAccountBalance() {
        if (!hasValidCredentials()) {
            return CloudAccountBalanceVO.builder()
                    .status(CloudAccountBalanceVO.STATUS_UNAVAILABLE)
                    .availableAmount(null)
                    .currency(null)
                    .message("未配置有效华为云 AK/SK，无法查询账户余额")
                    .fromCache(false)
                    .updatedAt(LocalDateTime.now())
                    .build();
        }
        try {
            ShowCustomerAccountBalancesRequest req = new ShowCustomerAccountBalancesRequest();
            ShowCustomerAccountBalancesResponse resp = cloudCallExecutor != null
                    ? cloudCallExecutor.execute("BSS", "showCustomerAccountBalances", resolveRegion(null), true,
                    () -> getBssClient().showCustomerAccountBalances(req))
                    : getBssClient().showCustomerAccountBalances(req);

            AccountBalanceV3 selected = selectPrimaryAccount(resp != null ? resp.getAccountBalances() : null);
            if (selected == null || selected.getAmount() == null) {
                return CloudAccountBalanceVO.builder()
                        .status(CloudAccountBalanceVO.STATUS_UNAVAILABLE)
                        .availableAmount(null)
                        .currency(null)
                        .message("华为云费用中心未返回可用的账户余额明细")
                        .fromCache(false)
                        .updatedAt(LocalDateTime.now())
                        .build();
            }

            Integer measureId = selected.getMeasureId() != null ? selected.getMeasureId() : resp.getMeasureId();
            BigDecimal scaledAmount = scaleBssAmount(selected.getAmount(), measureId)
                    .setScale(2, RoundingMode.HALF_UP);
            String currency = StringUtils.hasText(selected.getCurrency())
                    ? selected.getCurrency().trim()
                    : (StringUtils.hasText(resp.getCurrency()) ? resp.getCurrency().trim() : "CNY");

            return CloudAccountBalanceVO.builder()
                    .status(CloudAccountBalanceVO.STATUS_AVAILABLE)
                    .availableAmount(scaledAmount)
                    .currency(currency)
                    .message("已获取华为云现金账户实时可用余额")
                    .fromCache(false)
                    .updatedAt(LocalDateTime.now())
                    .build();
        } catch (ServiceResponseException ex) {
            HuaweiCloudErrorTranslator.DiagnosticResult diag = HuaweiCloudErrorTranslator.classifyError(ex);
            log.warn("Huawei Cloud BSS account balance query failed (status={}, code={}, category={}): {}",
                    ex.getHttpStatusCode(), ex.getErrorCode(), diag.diagnosticCategory(), ex.getErrorMsg());
            if (HuaweiCloudErrorTranslator.CAT_IAM_PERMISSION_DENIED.equals(diag.diagnosticCategory())
                    || ex.getHttpStatusCode() == 403) {
                return CloudAccountBalanceVO.builder()
                        .status(CloudAccountBalanceVO.STATUS_PERMISSION_DENIED)
                        .availableAmount(null)
                        .currency(null)
                        .message("当前 IAM 子账号缺少 BSS 只读权限（请授予 BSS ReadOnlyAccess），无法查询账户余额")
                        .fromCache(false)
                        .updatedAt(LocalDateTime.now())
                        .build();
            }
            return CloudAccountBalanceVO.builder()
                    .status(CloudAccountBalanceVO.STATUS_UNAVAILABLE)
                    .availableAmount(null)
                    .currency(null)
                    .message("查询华为云账户余额失败（" + conciseCategoryReason(diag.diagnosticCategory()) + "）")
                    .fromCache(false)
                    .updatedAt(LocalDateTime.now())
                    .build();
        } catch (SdkException ex) {
            log.warn("Huawei Cloud BSS account balance SDK error: {}", ex.getMessage());
            return CloudAccountBalanceVO.builder()
                    .status(CloudAccountBalanceVO.STATUS_UNAVAILABLE)
                    .availableAmount(null)
                    .currency(null)
                    .message("华为云账户余额接口暂不可用（网络连接或 SDK 异常）")
                    .fromCache(false)
                    .updatedAt(LocalDateTime.now())
                    .build();
        } catch (Exception ex) {
            log.warn("Unexpected error while querying Huawei Cloud account balance: {}", ex.getMessage());
            return CloudAccountBalanceVO.builder()
                    .status(CloudAccountBalanceVO.STATUS_UNAVAILABLE)
                    .availableAmount(null)
                    .currency(null)
                    .message("查询华为云账户余额异常，请稍后重试")
                    .fromCache(false)
                    .updatedAt(LocalDateTime.now())
                    .build();
        }
    }

    static String normalizeEcsResourceSpec(String flavorId) {
        String normalized = flavorId.trim();
        String lower = normalized.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".linux") || lower.endsWith(".win")) {
            return normalized;
        }
        return normalized + ".linux";
    }

    static BigDecimal scaleBssAmount(BigDecimal rawAmount, Integer measureId) {
        if (rawAmount == null) {
            return null;
        }
        if (measureId == null || measureId == 1) {
            return rawAmount;
        }
        return switch (measureId) {
            case 2 -> rawAmount.divide(BigDecimal.TEN, 6, RoundingMode.HALF_UP);
            case 3 -> rawAmount.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
            case 4 -> rawAmount.divide(BigDecimal.valueOf(1000), 6, RoundingMode.HALF_UP);
            case 5 -> rawAmount.divide(BigDecimal.valueOf(10000), 6, RoundingMode.HALF_UP);
            default -> rawAmount;
        };
    }

    private AccountBalanceV3 selectPrimaryAccount(List<AccountBalanceV3> balances) {
        if (balances == null || balances.isEmpty()) {
            return null;
        }
        return balances.stream()
                .filter(b -> b != null && b.getAmount() != null && Integer.valueOf(1).equals(b.getAccountType()))
                .findFirst()
                .orElseGet(() -> balances.stream()
                        .filter(b -> b != null && b.getAmount() != null)
                        .findFirst()
                        .orElse(null));
    }

    private BigDecimal extractPositiveHourlyAmount(ListOnDemandResourceRatingsResponse response) {
        if (response == null) {
            return null;
        }
        Integer topMeasureId = response.getMeasureId();
        BigDecimal scaledTop = scaleBssAmount(response.getAmount(), topMeasureId);
        if (scaledTop != null && scaledTop.compareTo(BigDecimal.ZERO) > 0) {
            return scaledTop;
        }
        BigDecimal scaledWebsite = scaleBssAmount(response.getOfficialWebsiteAmount(), topMeasureId);
        if (scaledWebsite != null && scaledWebsite.compareTo(BigDecimal.ZERO) > 0) {
            return scaledWebsite;
        }
        List<DemandProductRatingResult> items = response.getProductRatingResults();
        if (items != null) {
            for (DemandProductRatingResult item : items) {
                if (item == null) {
                    continue;
                }
                Integer itemMeasureId = item.getMeasureId() != null ? item.getMeasureId() : topMeasureId;
                BigDecimal itemAmount = scaleBssAmount(item.getAmount(), itemMeasureId);
                if (itemAmount != null && itemAmount.compareTo(BigDecimal.ZERO) > 0) {
                    return itemAmount;
                }
                BigDecimal itemOfficial = scaleBssAmount(item.getOfficialWebsiteAmount(), itemMeasureId);
                if (itemOfficial != null && itemOfficial.compareTo(BigDecimal.ZERO) > 0) {
                    return itemOfficial;
                }
                if (item.getDiscountRatingResults() != null && !item.getDiscountRatingResults().isEmpty()) {
                    for (DemandDiscountRatingResult dr : item.getDiscountRatingResults()) {
                        if (dr != null && dr.getAmount() != null && dr.getAmount().compareTo(BigDecimal.ZERO) > 0) {
                            Integer drMeasure = dr.getMeasureId() != null ? dr.getMeasureId() : itemMeasureId;
                            BigDecimal drScaled = scaleBssAmount(dr.getAmount(), drMeasure);
                            if (drScaled != null && drScaled.compareTo(BigDecimal.ZERO) > 0) {
                                return drScaled;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private String conciseCategoryReason(String category) {
        if (HuaweiCloudErrorTranslator.CAT_IAM_PERMISSION_DENIED.equals(category)) {
            return "当前 IAM 账号缺少 BSS 询价权限";
        }
        if (HuaweiCloudErrorTranslator.CAT_AUTH_FAILED.equals(category)) {
            return "华为云 AK/SK 鉴权失败";
        }
        if (HuaweiCloudErrorTranslator.CAT_PROJECT_REGION_MISMATCH.equals(category)) {
            return "项目或地域规格参数不匹配";
        }
        if (HuaweiCloudErrorTranslator.CAT_RATE_LIMITED.equals(category)) {
            return "触发华为云接口限流";
        }
        return "华为云费用中心接口返回错误";
    }

    private BssClient getBssClient() {
        if (bssClient == null) {
            synchronized (this) {
                if (bssClient == null) {
                    CloudProperties.HuaweiCloud hc = cloudProperties.getHuaweicloud();
                    GlobalCredentials credentials = new GlobalCredentials()
                            .withAk(hc.getAk().trim())
                            .withSk(hc.getSk().trim());
                    bssClient = BssClient.newBuilder()
                            .withCredential(credentials)
                            .withRegion(BssRegion.CN_NORTH_1)
                            .withHttpConfig(httpConfigFactory.buildHttpConfig())
                            .build();
                }
            }
        }
        return bssClient;
    }

    private boolean hasValidCredentials() {
        if (cloudProperties == null || cloudProperties.getHuaweicloud() == null) {
            return false;
        }
        String ak = cloudProperties.getHuaweicloud().getAk();
        String sk = cloudProperties.getHuaweicloud().getSk();
        return StringUtils.hasText(ak) && StringUtils.hasText(sk)
                && !isPlaceholder(ak) && !isPlaceholder(sk);
    }

    private boolean isPlaceholder(String value) {
        String lower = value.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("<")
                || lower.contains("your-")
                || lower.contains("change_me")
                || lower.equals("mock-ak")
                || lower.equals("mock-sk");
    }

    private String resolveRegion(String region) {
        if (StringUtils.hasText(region)) {
            return region.trim();
        }
        if (cloudProperties != null && cloudProperties.getHuaweicloud() != null
                && StringUtils.hasText(cloudProperties.getHuaweicloud().getRegion())) {
            return cloudProperties.getHuaweicloud().getRegion().trim();
        }
        return "cn-north-4";
    }
}
