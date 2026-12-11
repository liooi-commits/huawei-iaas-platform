package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.biyelunwen.iaas.cloud.CloudPricingClient;
import com.biyelunwen.iaas.cloud.CloudPricingClient.PriceQuoteResult;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.CloudEvsSnapshot;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.CloudObsBucket;
import com.biyelunwen.iaas.entity.CloudSecurityGroup;
import com.biyelunwen.iaas.entity.CloudSecurityGroupRule;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.CloudEvsSnapshotMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.CloudObsBucketMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupRuleMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.HuaweiFlavorCatalog;
import com.biyelunwen.iaas.util.SecurityGroupRiskUtils;
import com.biyelunwen.iaas.vo.FinOpsWasteScanVO;
import com.biyelunwen.iaas.vo.SecurityComplianceVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Provides SecOps compliance inspection and FinOps idle waste governance across user-scoped or global resources.
 */
@Service
@RequiredArgsConstructor
public class GovernanceService {

    private static final String SEVERITY_HIGH = "HIGH";
    private static final String SEVERITY_MEDIUM = "MEDIUM";
    private static final String SEVERITY_LOW = "LOW";

    private static final String RULE_SG_HIGH_RISK = "SG_HIGH_RISK_PORT";
    private static final String RULE_OBS_PUBLIC = "OBS_PUBLIC_ACCESS";
    private static final String RULE_ECS_NO_PROTECT = "ECS_NO_DELETION_PROTECTION";
    private static final String RULE_ECS_PASSWORD = "ECS_PASSWORD_AUTH";
    private static final String RULE_ECS_PERMANENT = "ECS_PERMANENT_NO_AUTO_SHUTDOWN";

    private static final String CAT_ORPHAN_EVS = "ORPHAN_EVS";
    private static final String CAT_IDLE_EIP = "IDLE_EIP";
    private static final String CAT_STOPPED_ECS = "STOPPED_ECS";
    private static final String CAT_AGED_SNAPSHOT = "AGED_SNAPSHOT";

    private static final BigDecimal HOURS_PER_MONTH = BigDecimal.valueOf(720);
    private static final BigDecimal MONTHS_PER_YEAR = BigDecimal.valueOf(12);
    private static final BigDecimal SNAPSHOT_HOURLY_RATE_PER_GB = new BigDecimal("0.0002");

    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final CloudSecurityGroupMapper cloudSecurityGroupMapper;
    private final CloudSecurityGroupRuleMapper cloudSecurityGroupRuleMapper;
    private final CloudObsBucketMapper cloudObsBucketMapper;
    private final CloudEvsVolumeMapper cloudEvsVolumeMapper;
    private final CloudEvsSnapshotMapper cloudEvsSnapshotMapper;
    private final CloudEipMapper cloudEipMapper;
    private final SysUserMapper sysUserMapper;
    private final CloudPricingService cloudPricingService;

    /**
     * Evaluates five SecOps baselines against active security groups, OBS buckets, and ECS instances.
     */
    public SecurityComplianceVO securityCheck(Long requestedUserId) {
        Long scopeUserId = resolveTargetUserId(requestedUserId);

        List<CloudSecurityGroup> sgList = safeList(cloudSecurityGroupMapper.selectList(
                scopeUserId == null ? null : new LambdaQueryWrapper<CloudSecurityGroup>().eq(CloudSecurityGroup::getUserId, scopeUserId)
        ));
        List<CloudObsBucket> obsList = safeList(cloudObsBucketMapper.selectList(
                scopeUserId == null ? null : new LambdaQueryWrapper<CloudObsBucket>().eq(CloudObsBucket::getUserId, scopeUserId)
        ));
        LambdaQueryWrapper<CloudEcsInstance> ecsWrapper = new LambdaQueryWrapper<CloudEcsInstance>()
                .notIn(CloudEcsInstance::getStatus, "DELETED", "DELETING");
        if (scopeUserId != null) {
            ecsWrapper.eq(CloudEcsInstance::getUserId, scopeUserId);
        }
        List<CloudEcsInstance> ecsList = safeList(cloudEcsInstanceMapper.selectList(ecsWrapper));

        Map<Long, CloudSecurityGroup> sgMap = sgList.stream()
                .filter(sg -> sg.getId() != null)
                .collect(Collectors.toMap(CloudSecurityGroup::getId, sg -> sg, (a, b) -> a));
        List<CloudSecurityGroupRule> sgRules = sgMap.isEmpty()
                ? List.of()
                : safeList(cloudSecurityGroupRuleMapper.selectList(
                        new LambdaQueryWrapper<CloudSecurityGroupRule>().in(CloudSecurityGroupRule::getSgId, sgMap.keySet())
                ));

        Set<Long> userIds = new HashSet<>();
        sgList.forEach(sg -> collectUserId(userIds, sg.getUserId()));
        obsList.forEach(bucket -> collectUserId(userIds, bucket.getUserId()));
        ecsList.forEach(ecs -> collectUserId(userIds, ecs.getUserId()));
        Map<Long, String> usernameMap = loadUsernameMap(userIds);

        List<SecurityComplianceVO.Finding> findings = new ArrayList<>();
        int sgHighAffected = inspectSecurityGroups(sgRules, sgMap, usernameMap, findings);
        int obsPublicAffected = inspectObsBuckets(obsList, usernameMap, findings);
        int ecsNoProtectAffected = inspectEcsDeletionProtection(ecsList, usernameMap, findings);
        int ecsPasswordAffected = inspectEcsPasswordAuth(ecsList, usernameMap, findings);
        int ecsPermanentAffected = inspectEcsPermanentLease(ecsList, usernameMap, findings);

        List<SecurityComplianceVO.RuleSummary> ruleSummaries = List.of(
                buildRuleSummary(RULE_SG_HIGH_RISK, "安全组高危端口全公网放行检查", SEVERITY_HIGH, sgHighAffected),
                buildRuleSummary(RULE_OBS_PUBLIC, "OBS 对象存储桶公网匿名访问检查", SEVERITY_HIGH, obsPublicAffected),
                buildRuleSummary(RULE_ECS_NO_PROTECT, "云主机防误删保护启用检查", SEVERITY_MEDIUM, ecsNoProtectAffected),
                buildRuleSummary(RULE_ECS_PASSWORD, "云主机 SSH 密钥对免密合规检查", SEVERITY_MEDIUM, ecsPasswordAffected),
                buildRuleSummary(RULE_ECS_PERMANENT, "永久云主机自动关机策略配置检查", SEVERITY_LOW, ecsPermanentAffected)
        );

        int highCount = 0;
        int mediumCount = 0;
        int lowCount = 0;
        for (SecurityComplianceVO.Finding finding : findings) {
            if (SEVERITY_HIGH.equals(finding.getSeverity())) {
                highCount++;
            } else if (SEVERITY_MEDIUM.equals(finding.getSeverity())) {
                mediumCount++;
            } else {
                lowCount++;
            }
        }

        int score = calculateSecurityScore(highCount, mediumCount, lowCount);
        int passedRuleCount = (int) ruleSummaries.stream().filter(SecurityComplianceVO.RuleSummary::isPassed).count();

        findings.sort(Comparator
                .comparingInt((SecurityComplianceVO.Finding f) -> severityRank(f.getSeverity()))
                .thenComparing(SecurityComplianceVO.Finding::getResourceType, Comparator.nullsLast(String::compareTo))
                .thenComparing(SecurityComplianceVO.Finding::getResourceId, Comparator.nullsLast(Long::compareTo)));

        return SecurityComplianceVO.builder()
                .score(score)
                .grade(resolveGrade(score))
                .checkedAt(nowIso())
                .scannedResourceCount(sgList.size() + obsList.size() + ecsList.size())
                .totalRuleCount(ruleSummaries.size())
                .passedRuleCount(passedRuleCount)
                .highRiskCount(highCount)
                .mediumRiskCount(mediumCount)
                .lowRiskCount(lowCount)
                .ruleSummaries(ruleSummaries)
                .findings(findings)
                .build();
    }

    /**
     * Scans idle EVS volumes, unbound EIPs, long-stopped ECS disks, and aged snapshots to estimate waste.
     */
    public FinOpsWasteScanVO wasteScan(Long requestedUserId, int idleDays, int snapshotIdleDays) {
        validateThresholdDays("idleDays", idleDays);
        validateThresholdDays("snapshotIdleDays", snapshotIdleDays);
        Long scopeUserId = resolveTargetUserId(requestedUserId);

        LambdaQueryWrapper<CloudEvsVolume> evsWrapper = new LambdaQueryWrapper<CloudEvsVolume>()
                .ne(CloudEvsVolume::getStatus, "DELETED");
        LambdaQueryWrapper<CloudEip> eipWrapper = new LambdaQueryWrapper<CloudEip>()
                .notIn(CloudEip::getStatus, "RELEASED", "DELETED");
        LambdaQueryWrapper<CloudEcsInstance> ecsWrapper = new LambdaQueryWrapper<CloudEcsInstance>()
                .notIn(CloudEcsInstance::getStatus, "DELETED", "DELETING");
        LambdaQueryWrapper<CloudEvsSnapshot> snapWrapper = new LambdaQueryWrapper<CloudEvsSnapshot>()
                .ne(CloudEvsSnapshot::getStatus, "DELETED");

        if (scopeUserId != null) {
            evsWrapper.eq(CloudEvsVolume::getUserId, scopeUserId);
            eipWrapper.eq(CloudEip::getUserId, scopeUserId);
            ecsWrapper.eq(CloudEcsInstance::getUserId, scopeUserId);
            snapWrapper.eq(CloudEvsSnapshot::getUserId, scopeUserId);
        }

        List<CloudEvsVolume> evsList = safeList(cloudEvsVolumeMapper.selectList(evsWrapper));
        List<CloudEip> eipList = safeList(cloudEipMapper.selectList(eipWrapper));
        List<CloudEcsInstance> ecsList = safeList(cloudEcsInstanceMapper.selectList(ecsWrapper));
        List<CloudEvsSnapshot> snapList = safeList(cloudEvsSnapshotMapper.selectList(snapWrapper));

        Set<Long> userIds = new HashSet<>();
        evsList.forEach(v -> collectUserId(userIds, v.getUserId()));
        eipList.forEach(e -> collectUserId(userIds, e.getUserId()));
        ecsList.forEach(e -> collectUserId(userIds, e.getUserId()));
        snapList.forEach(s -> collectUserId(userIds, s.getUserId()));
        Map<Long, String> usernameMap = loadUsernameMap(userIds);

        LocalDateTime now = LocalDateTime.now();
        List<FinOpsWasteScanVO.WasteItem> items = new ArrayList<>();
        List<PriceQuoteResult> quotes = new ArrayList<>();

        BigDecimal orphanEvsTotal = scanOrphanEvs(evsList, idleDays, now, usernameMap, items, quotes);
        BigDecimal idleEipTotal = scanIdleEips(eipList, idleDays, now, usernameMap, items, quotes);
        BigDecimal stoppedEcsTotal = scanStoppedEcs(ecsList, idleDays, now, usernameMap, items, quotes);
        BigDecimal agedSnapTotal = scanAgedSnapshots(snapList, snapshotIdleDays, now, usernameMap, items);

        items.sort(Comparator
                .comparing(FinOpsWasteScanVO.WasteItem::getEstimatedMonthlyWaste, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(FinOpsWasteScanVO.WasteItem::getIdleDaysActual, Comparator.reverseOrder())
                .thenComparing(FinOpsWasteScanVO.WasteItem::getResourceId, Comparator.nullsLast(Long::compareTo)));

        List<FinOpsWasteScanVO.CategorySummary> categorySummaries = List.of(
                buildCategorySummary(CAT_ORPHAN_EVS, "未挂载云硬盘", items, orphanEvsTotal),
                buildCategorySummary(CAT_IDLE_EIP, "闲置弹性公网 IP", items, idleEipTotal),
                buildCategorySummary(CAT_STOPPED_ECS, "长期关机实例系统盘", items, stoppedEcsTotal),
                buildCategorySummary(CAT_AGED_SNAPSHOT, "超期保留云盘快照", items, agedSnapTotal)
        );

        BigDecimal totalMonthly = items.stream()
                .map(FinOpsWasteScanVO.WasteItem::getEstimatedMonthlyWaste)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalAnnual = totalMonthly.multiply(MONTHS_PER_YEAR).setScale(2, RoundingMode.HALF_UP);

        boolean allLiveBss = !quotes.isEmpty() && quotes.stream().allMatch(PriceQuoteResult::isLiveBss);
        String pricingSource = allLiveBss
                ? CloudPricingClient.SOURCE_HUAWEICLOUD_BSS
                : CloudPricingClient.SOURCE_LOCAL_REFERENCE;
        String pricingSourceLabel = allLiveBss
                ? CloudPricingClient.LABEL_HUAWEICLOUD_BSS
                : CloudPricingClient.LABEL_LOCAL_REFERENCE;

        return FinOpsWasteScanVO.builder()
                .scannedAt(nowIso())
                .idleDays(idleDays)
                .snapshotIdleDays(snapshotIdleDays)
                .totalWasteCount(items.size())
                .totalMonthlyWaste(totalMonthly)
                .totalAnnualWaste(totalAnnual)
                .currency("CNY")
                .pricingSource(pricingSource)
                .pricingSourceLabel(pricingSourceLabel)
                .categorySummaries(categorySummaries)
                .items(items)
                .build();
    }

    private Long resolveTargetUserId(Long requestedUserId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());
        if (!isAdmin) {
            return currentUser.getUserId();
        }
        return requestedUserId;
    }

    private int inspectSecurityGroups(List<CloudSecurityGroupRule> rules,
                                      Map<Long, CloudSecurityGroup> sgMap,
                                      Map<Long, String> usernameMap,
                                      List<SecurityComplianceVO.Finding> findings) {
        int count = 0;
        for (CloudSecurityGroupRule rule : rules) {
            SecurityGroupRiskUtils.RiskAssessment assessment = SecurityGroupRiskUtils.evaluateRule(rule);
            if (!SEVERITY_HIGH.equalsIgnoreCase(assessment.riskLevel())) {
                continue;
            }
            CloudSecurityGroup sg = sgMap.get(rule.getSgId());
            if (sg == null) {
                continue;
            }
            count++;
            String cidr = StringUtils.hasText(rule.getRemoteIpPrefix()) ? rule.getRemoteIpPrefix() : "0.0.0.0/0";
            String proto = StringUtils.hasText(rule.getProtocol()) ? rule.getProtocol() : "TCP";
            String port = StringUtils.hasText(rule.getPortRange()) ? rule.getPortRange() : "ALL";
            findings.add(SecurityComplianceVO.Finding.builder()
                    .ruleCode(RULE_SG_HIGH_RISK)
                    .severity(SEVERITY_HIGH)
                    .resourceType("SECURITY_GROUP")
                    .resourceId(sg.getId())
                    .resourceName(sg.getSgName())
                    .ownerUsername(resolveOwnerUsername(usernameMap, sg.getUserId()))
                    .title("安全组入方向规则高危公网暴露 (" + proto + "/" + port + ")")
                    .detail("规则来源网段 " + cidr + " 对端口 " + port + " 放行：" + assessment.riskMessage())
                    .remediation("请前往安全组管理收敛源网段为授权办公 IP 或内网 CIDR，避免对 0.0.0.0/0 开放高危管理/数据库端口")
                    .fixRoute("/network?tab=sg")
                    .build());
        }
        return count;
    }

    private int inspectObsBuckets(List<CloudObsBucket> buckets,
                                  Map<Long, String> usernameMap,
                                  List<SecurityComplianceVO.Finding> findings) {
        int count = 0;
        for (CloudObsBucket bucket : buckets) {
            String acl = bucket.getAcl() != null ? bucket.getAcl().trim().toUpperCase(Locale.ROOT) : "PRIVATE";
            boolean isPublic = "PUBLIC_READ".equals(acl)
                    || "PUBLIC_READ_WRITE".equals(acl)
                    || "PUBLIC-READ".equals(acl)
                    || "PUBLIC-READ-WRITE".equals(acl);
            if (!isPublic) {
                continue;
            }
            count++;
            findings.add(SecurityComplianceVO.Finding.builder()
                    .ruleCode(RULE_OBS_PUBLIC)
                    .severity(SEVERITY_HIGH)
                    .resourceType("OBS_BUCKET")
                    .resourceId(bucket.getId())
                    .resourceName(bucket.getBucketName())
                    .ownerUsername(resolveOwnerUsername(usernameMap, bucket.getUserId()))
                    .title("OBS 存储桶配置了公网开放访问权限 (" + acl + ")")
                    .detail("存储桶「" + bucket.getBucketName() + "」当前 ACL 为 " + acl + "，存在数据泄露或恶意写入风险")
                    .remediation("建议将该存储桶权限调整为 PRIVATE 私有读写，对外分享改用时效性预签名下载链接")
                    .fixRoute("/storage?tab=obs")
                    .build());
        }
        return count;
    }

    private int inspectEcsDeletionProtection(List<CloudEcsInstance> ecsList,
                                             Map<Long, String> usernameMap,
                                             List<SecurityComplianceVO.Finding> findings) {
        int count = 0;
        for (CloudEcsInstance ecs : ecsList) {
            if (Boolean.TRUE.equals(ecs.getDeletionProtection())) {
                continue;
            }
            count++;
            findings.add(SecurityComplianceVO.Finding.builder()
                    .ruleCode(RULE_ECS_NO_PROTECT)
                    .severity(SEVERITY_MEDIUM)
                    .resourceType("ECS")
                    .resourceId(ecs.getId())
                    .resourceName(ecs.getInstanceName())
                    .ownerUsername(resolveOwnerUsername(usernameMap, ecs.getUserId()))
                    .title("云主机未开启防误删保护开关")
                    .detail("实例「" + ecs.getInstanceName() + "」（状态 " + ecs.getStatus() + "）尚未开启 deletionProtection，存在误删销毁风险")
                    .remediation("建议在云主机更多操作中开启「防误删保护」后再投入常态化运行")
                    .fixRoute("/ecs")
                    .build());
        }
        return count;
    }

    private int inspectEcsPasswordAuth(List<CloudEcsInstance> ecsList,
                                       Map<Long, String> usernameMap,
                                       List<SecurityComplianceVO.Finding> findings) {
        int count = 0;
        for (CloudEcsInstance ecs : ecsList) {
            if (!"PASSWORD".equalsIgnoreCase(ecs.getAuthType())) {
                continue;
            }
            count++;
            findings.add(SecurityComplianceVO.Finding.builder()
                    .ruleCode(RULE_ECS_PASSWORD)
                    .severity(SEVERITY_MEDIUM)
                    .resourceType("ECS")
                    .resourceId(ecs.getId())
                    .resourceName(ecs.getInstanceName())
                    .ownerUsername(resolveOwnerUsername(usernameMap, ecs.getUserId()))
                    .title("云主机使用口令密码认证方式")
                    .detail("实例「" + ecs.getInstanceName() + "」当前认证模式为 PASSWORD，相比 SSH 密钥对更易遭受暴力破解")
                    .remediation("建议创建或切换系统时绑定平台托管的 RSA SSH 密钥对，并禁用纯口令登录")
                    .fixRoute("/ecs")
                    .build());
        }
        return count;
    }

    private int inspectEcsPermanentLease(List<CloudEcsInstance> ecsList,
                                         Map<Long, String> usernameMap,
                                         List<SecurityComplianceVO.Finding> findings) {
        int count = 0;
        for (CloudEcsInstance ecs : ecsList) {
            if (ecs.getLeaseExpireAt() != null || Integer.valueOf(1).equals(ecs.getAutoShutdownEnabled())) {
                continue;
            }
            count++;
            findings.add(SecurityComplianceVO.Finding.builder()
                    .ruleCode(RULE_ECS_PERMANENT)
                    .severity(SEVERITY_LOW)
                    .resourceType("ECS")
                    .resourceId(ecs.getId())
                    .resourceName(ecs.getInstanceName())
                    .ownerUsername(resolveOwnerUsername(usernameMap, ecs.getUserId()))
                    .title("永久租期云主机未启用每日自动关机保护")
                    .detail("实例「" + ecs.getInstanceName() + "」为永久实例且关闭了每日定时关机策略，夜间闲置时将持续产生算力费用")
                    .remediation("建议配置定时自动关机时间或设置有效资源租约，实现防超支节能运行")
                    .fixRoute("/ecs")
                    .build());
        }
        return count;
    }

    private BigDecimal scanOrphanEvs(List<CloudEvsVolume> evsList,
                                     int idleDays,
                                     LocalDateTime now,
                                     Map<Long, String> usernameMap,
                                     List<FinOpsWasteScanVO.WasteItem> items,
                                     List<PriceQuoteResult> quotes) {
        BigDecimal subtotal = BigDecimal.ZERO;
        LocalDateTime cutoff = now.minusDays(idleDays);
        for (CloudEvsVolume vol : evsList) {
            if (!"AVAILABLE".equalsIgnoreCase(vol.getStatus()) || vol.getAttachedEcsId() != null) {
                continue;
            }
            LocalDateTime refTime = resolveRefTime(vol.getUpdatedAt(), vol.getCreatedAt());
            if (!isAged(refTime, cutoff, idleDays)) {
                continue;
            }
            int sizeGb = vol.getSizeGb() != null && vol.getSizeGb() > 0 ? vol.getSizeGb() : 10;
            String volType = StringUtils.hasText(vol.getVolumeType()) ? vol.getVolumeType() : "GPSSD";
            PriceQuoteResult quote = cloudPricingService.quoteDiskHourly(volType, sizeGb);
            quotes.add(quote);
            BigDecimal monthly = toMonthlyCost(quote.hourlyPrice());
            subtotal = subtotal.add(monthly);
            long actualDays = calcIdleDays(refTime, now);

            items.add(FinOpsWasteScanVO.WasteItem.builder()
                    .category(CAT_ORPHAN_EVS)
                    .categoryLabel("未挂载云硬盘")
                    .resourceType("EVS")
                    .resourceId(vol.getId())
                    .resourceName(vol.getVolumeName())
                    .ownerUsername(resolveOwnerUsername(usernameMap, vol.getUserId()))
                    .specSummary(sizeGb + " GiB · " + volType)
                    .idleDaysActual(actualDays)
                    .estimatedMonthlyWaste(monthly)
                    .suggestion("该云硬盘处于未挂载状态已达 " + actualDays + " 天，建议先创建快照备份后卸载释放或删除")
                    .fixRoute("/storage?tab=evs")
                    .build());
        }
        return subtotal.setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal scanIdleEips(List<CloudEip> eipList,
                                    int idleDays,
                                    LocalDateTime now,
                                    Map<Long, String> usernameMap,
                                    List<FinOpsWasteScanVO.WasteItem> items,
                                    List<PriceQuoteResult> quotes) {
        BigDecimal subtotal = BigDecimal.ZERO;
        LocalDateTime cutoff = now.minusDays(idleDays);
        for (CloudEip eip : eipList) {
            boolean unbound = eip.getBoundEcsId() == null
                    || "UNBOUND".equalsIgnoreCase(eip.getStatus())
                    || "DOWN".equalsIgnoreCase(eip.getStatus());
            if (!unbound) {
                continue;
            }
            LocalDateTime refTime = resolveRefTime(eip.getUpdatedAt(), eip.getCreatedAt());
            if (!isAged(refTime, cutoff, idleDays)) {
                continue;
            }
            int bw = eip.getBandwidthMbps() != null && eip.getBandwidthMbps() > 0 ? eip.getBandwidthMbps() : 1;
            PriceQuoteResult quote = cloudPricingService.quoteEipHourly(bw);
            quotes.add(quote);
            BigDecimal monthly = toMonthlyCost(quote.hourlyPrice());
            subtotal = subtotal.add(monthly);
            long actualDays = calcIdleDays(refTime, now);

            items.add(FinOpsWasteScanVO.WasteItem.builder()
                    .category(CAT_IDLE_EIP)
                    .categoryLabel("闲置弹性公网 IP")
                    .resourceType("EIP")
                    .resourceId(eip.getId())
                    .resourceName(StringUtils.hasText(eip.getPublicIp()) ? eip.getPublicIp() : ("EIP #" + eip.getId()))
                    .ownerUsername(resolveOwnerUsername(usernameMap, eip.getUserId()))
                    .specSummary(bw + " Mbps · " + (StringUtils.hasText(eip.getChargeMode()) ? eip.getChargeMode() : "BANDWIDTH"))
                    .idleDaysActual(actualDays)
                    .estimatedMonthlyWaste(monthly)
                    .suggestion("弹性公网 IP 已闲置未绑定达 " + actualDays + " 天并持续产生 IP 占用与带宽费，建议及时释放")
                    .fixRoute("/network?tab=eip")
                    .build());
        }
        return subtotal.setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal scanStoppedEcs(List<CloudEcsInstance> ecsList,
                                      int idleDays,
                                      LocalDateTime now,
                                      Map<Long, String> usernameMap,
                                      List<FinOpsWasteScanVO.WasteItem> items,
                                      List<PriceQuoteResult> quotes) {
        BigDecimal subtotal = BigDecimal.ZERO;
        LocalDateTime cutoff = now.minusDays(idleDays);
        for (CloudEcsInstance ecs : ecsList) {
            if (!"STOPPED".equalsIgnoreCase(ecs.getStatus())) {
                continue;
            }
            LocalDateTime refTime = resolveRefTime(ecs.getUpdatedAt(), ecs.getCreatedAt());
            if (!isAged(refTime, cutoff, idleDays)) {
                continue;
            }
            int diskGb = ecs.getSystemDiskGb() != null && ecs.getSystemDiskGb() > 0
                    ? ecs.getSystemDiskGb()
                    : HuaweiFlavorCatalog.MIN_SYSTEM_DISK_GB;
            String diskType = StringUtils.hasText(ecs.getSystemDiskType()) ? ecs.getSystemDiskType() : "GPSSD";
            PriceQuoteResult quote = cloudPricingService.quoteDiskHourly(diskType, diskGb);
            quotes.add(quote);
            BigDecimal monthly = toMonthlyCost(quote.hourlyPrice());
            subtotal = subtotal.add(monthly);
            long actualDays = calcIdleDays(refTime, now);

            items.add(FinOpsWasteScanVO.WasteItem.builder()
                    .category(CAT_STOPPED_ECS)
                    .categoryLabel("长期关机实例系统盘")
                    .resourceType("ECS")
                    .resourceId(ecs.getId())
                    .resourceName(ecs.getInstanceName())
                    .ownerUsername(resolveOwnerUsername(usernameMap, ecs.getUserId()))
                    .specSummary(diskGb + " GiB 系统盘 (" + diskType + ")")
                    .idleDaysActual(actualDays)
                    .estimatedMonthlyWaste(monthly)
                    .suggestion("实例已连续关机 " + actualDays + " 天但仍产生系统盘存储费用，建议制作私有镜像归档后释放实例")
                    .fixRoute("/ecs")
                    .build());
        }
        return subtotal.setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal scanAgedSnapshots(List<CloudEvsSnapshot> snapList,
                                         int snapshotIdleDays,
                                         LocalDateTime now,
                                         Map<Long, String> usernameMap,
                                         List<FinOpsWasteScanVO.WasteItem> items) {
        BigDecimal subtotal = BigDecimal.ZERO;
        LocalDateTime cutoff = now.minusDays(snapshotIdleDays);
        for (CloudEvsSnapshot snap : snapList) {
            LocalDateTime refTime = resolveRefTime(snap.getUpdatedAt(), snap.getCreatedAt());
            if (!isAged(refTime, cutoff, snapshotIdleDays)) {
                continue;
            }
            int sizeGb = snap.getSizeGb() != null ? Math.max(0, snap.getSizeGb()) : 0;
            BigDecimal hourly = SNAPSHOT_HOURLY_RATE_PER_GB.multiply(BigDecimal.valueOf(sizeGb));
            BigDecimal monthly = toMonthlyCost(hourly);
            subtotal = subtotal.add(monthly);
            long actualDays = calcIdleDays(refTime, now);

            items.add(FinOpsWasteScanVO.WasteItem.builder()
                    .category(CAT_AGED_SNAPSHOT)
                    .categoryLabel("超期保留云盘快照")
                    .resourceType("EVS_SNAPSHOT")
                    .resourceId(snap.getId())
                    .resourceName(snap.getName())
                    .ownerUsername(resolveOwnerUsername(usernameMap, snap.getUserId()))
                    .specSummary(sizeGb + " GiB 快照")
                    .idleDaysActual(actualDays)
                    .estimatedMonthlyWaste(monthly)
                    .suggestion("快照保留已达 " + actualDays + " 天，建议确认恢复需求后定期清理过期快照降低存储开销")
                    .fixRoute("/storage?tab=snapshots")
                    .build());
        }
        return subtotal.setScale(2, RoundingMode.HALF_UP);
    }

    private FinOpsWasteScanVO.CategorySummary buildCategorySummary(String category,
                                                                   String label,
                                                                   List<FinOpsWasteScanVO.WasteItem> items,
                                                                   BigDecimal monthlyWaste) {
        int count = (int) items.stream().filter(i -> category.equals(i.getCategory())).count();
        return FinOpsWasteScanVO.CategorySummary.builder()
                .category(category)
                .categoryLabel(label)
                .count(count)
                .monthlyWaste(monthlyWaste.setScale(2, RoundingMode.HALF_UP))
                .build();
    }

    private SecurityComplianceVO.RuleSummary buildRuleSummary(String code,
                                                              String name,
                                                              String severity,
                                                              int affectedCount) {
        return SecurityComplianceVO.RuleSummary.builder()
                .ruleCode(code)
                .ruleName(name)
                .severity(severity)
                .passed(affectedCount == 0)
                .affectedCount(affectedCount)
                .build();
    }

    static int calculateSecurityScore(int highCount, int mediumCount, int lowCount) {
        int highDeduction = Math.min(60, Math.max(0, highCount) * 15);
        int mediumDeduction = Math.min(30, Math.max(0, mediumCount) * 8);
        int lowDeduction = Math.min(10, Math.max(0, lowCount) * 3);
        int raw = 100 - highDeduction - mediumDeduction - lowDeduction;
        return Math.max(0, Math.min(100, raw));
    }

    static String resolveGrade(int score) {
        if (score >= 90) {
            return "EXCELLENT";
        }
        if (score >= 75) {
            return "GOOD";
        }
        if (score >= 60) {
            return "WARNING";
        }
        return "CRITICAL";
    }

    private int severityRank(String severity) {
        if (SEVERITY_HIGH.equals(severity)) {
            return 0;
        }
        if (SEVERITY_MEDIUM.equals(severity)) {
            return 1;
        }
        return 2;
    }

    private void validateThresholdDays(String fieldName, int days) {
        if (days < 0 || days > 365) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, fieldName + " 必须在 0~365 天之间");
        }
    }

    private BigDecimal toMonthlyCost(BigDecimal hourlyPrice) {
        if (hourlyPrice == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return hourlyPrice.multiply(HOURS_PER_MONTH).setScale(2, RoundingMode.HALF_UP);
    }

    private LocalDateTime resolveRefTime(LocalDateTime updatedAt, LocalDateTime createdAt) {
        return updatedAt != null ? updatedAt : createdAt;
    }

    private boolean isAged(LocalDateTime refTime, LocalDateTime cutoff, int thresholdDays) {
        if (thresholdDays == 0) {
            return true;
        }
        return refTime != null && !refTime.isAfter(cutoff);
    }

    private long calcIdleDays(LocalDateTime refTime, LocalDateTime now) {
        if (refTime == null) {
            return 0L;
        }
        return Math.max(0L, ChronoUnit.DAYS.between(refTime, now));
    }

    private void collectUserId(Set<Long> collector, Long userId) {
        if (userId != null) {
            collector.add(userId);
        }
    }

    private Map<Long, String> loadUsernameMap(Set<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<SysUser> users = safeList(sysUserMapper.selectBatchIds(userIds));
        Map<Long, String> map = new HashMap<>();
        for (SysUser u : users) {
            if (u.getId() != null && StringUtils.hasText(u.getUsername())) {
                map.put(u.getId(), u.getUsername());
            }
        }
        return map;
    }

    private String resolveOwnerUsername(Map<Long, String> usernameMap, Long userId) {
        if (userId == null) {
            return "--";
        }
        return usernameMap.getOrDefault(userId, "user-" + userId);
    }

    private String nowIso() {
        return OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }
}
