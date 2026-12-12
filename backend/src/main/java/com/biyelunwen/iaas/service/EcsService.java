package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.cloud.CloudPricingClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.EcsAutoShutdownRequest;
import com.biyelunwen.iaas.dto.EcsBatchActionRequest;
import com.biyelunwen.iaas.dto.EcsChangeOsRequest;
import com.biyelunwen.iaas.dto.EcsCreateRequest;
import com.biyelunwen.iaas.dto.EcsDeletionProtectionRequest;
import com.biyelunwen.iaas.dto.EcsLeaseRenewRequest;
import com.biyelunwen.iaas.dto.EcsLeaseRequest;
import com.biyelunwen.iaas.dto.EcsRebootRequest;
import com.biyelunwen.iaas.dto.EcsReinstallOsRequest;
import com.biyelunwen.iaas.dto.EcsResetPasswordRequest;
import com.biyelunwen.iaas.dto.EcsResizeRequest;
import com.biyelunwen.iaas.dto.EcsTagsUpdateRequest;
import com.biyelunwen.iaas.entity.CloudAsyncTask;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.CloudKeyPair;
import com.biyelunwen.iaas.entity.CloudPrivateImage;
import com.biyelunwen.iaas.entity.CloudSecurityGroup;
import com.biyelunwen.iaas.entity.CloudSecurityGroupRule;
import com.biyelunwen.iaas.entity.CloudSubnet;
import com.biyelunwen.iaas.entity.CloudVpc;
import com.biyelunwen.iaas.entity.MonitorAlertRecord;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.CloudKeyPairMapper;
import com.biyelunwen.iaas.mapper.CloudPrivateImageMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupRuleMapper;
import com.biyelunwen.iaas.mapper.CloudSubnetMapper;
import com.biyelunwen.iaas.mapper.CloudVpcMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRecordMapper;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.CesMetricSupport;
import com.biyelunwen.iaas.util.EcsTagUtils;
import com.biyelunwen.iaas.util.HuaweiFlavorCatalog;
import com.biyelunwen.iaas.util.SecurityGroupRiskUtils;
import com.biyelunwen.iaas.util.UserDataTemplateCatalog;
import com.biyelunwen.iaas.vo.AlertRecordVO;
import com.biyelunwen.iaas.vo.AuditLogVO;
import com.biyelunwen.iaas.vo.AvailabilityZoneVO;
import com.biyelunwen.iaas.vo.EcsBatchActionResultVO;
import com.biyelunwen.iaas.vo.EcsConnectGuideVO;
import com.biyelunwen.iaas.vo.EcsCreateResponseVO;
import com.biyelunwen.iaas.vo.EcsInstanceVO;
import com.biyelunwen.iaas.vo.EcsOverviewVO;
import com.biyelunwen.iaas.vo.EcsRemoteConsoleVO;
import com.biyelunwen.iaas.vo.EcsResizeFlavorOptionVO;
import com.biyelunwen.iaas.vo.EcsResizeFlavorsVO;
import com.biyelunwen.iaas.vo.EcsSpecVO;
import com.biyelunwen.iaas.vo.EcsSyncStatusVO;
import com.biyelunwen.iaas.vo.EipVO;
import com.biyelunwen.iaas.vo.EvsVolumeVO;
import com.biyelunwen.iaas.vo.FlavorOptionVO;
import com.biyelunwen.iaas.vo.ImageOptionVO;
import com.biyelunwen.iaas.vo.SecurityGroupRuleVO;
import com.biyelunwen.iaas.vo.SecurityGroupVO;
import com.biyelunwen.iaas.vo.SubnetVO;
import com.biyelunwen.iaas.vo.VpcVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class EcsService {

    private static final Set<String> NON_ACTIVE_STATUSES = Set.of("DELETING", "DELETED");
    private static final Set<String> TRANSITIONING_STATUSES = Set.of(
            "CREATING", "REBOOTING", "RESIZING", "REINSTALLING", "CHANGING_OS", "DELETING", "DELETED"
    );
    private static final Set<String> VALID_BATCH_ACTIONS = Set.of("START", "STOP", "SET_AUTO_SHUTDOWN");
    private static final BigDecimal HOURS_PER_MONTH = BigDecimal.valueOf(720);

    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final UserQuotaMapper userQuotaMapper;
    private final SysUserMapper sysUserMapper;
    private final CloudEcsClient cloudEcsClient;
    private final AsyncTaskService asyncTaskService;
    private final EcsAsyncWorker ecsAsyncWorker;
    private final EcsCacheService ecsCacheService;
    private final CloudProperties cloudProperties;
    private final CloudKeyPairMapper cloudKeyPairMapper;
    private final CloudVpcMapper cloudVpcMapper;
    private final CloudSubnetMapper cloudSubnetMapper;
    private final CloudSecurityGroupMapper cloudSecurityGroupMapper;
    private final CloudSecurityGroupRuleMapper cloudSecurityGroupRuleMapper;
    private final CloudEipMapper cloudEipMapper;
    private final CloudNetworkClient cloudNetworkClient;
    private final CloudEvsVolumeMapper cloudEvsVolumeMapper;
    private final MonitorAlertRecordMapper monitorAlertRecordMapper;
    private final SysAuditLogMapper sysAuditLogMapper;
    private final ObjectMapper objectMapper;
    private final CloudCatalogService cloudCatalogService;
    private final CloudPricingService cloudPricingService;
    private final CloudPrivateImageMapper cloudPrivateImageMapper;
    private final UserQuotaLockManager userQuotaLockManager;

    public EcsService(CloudEcsInstanceMapper cloudEcsInstanceMapper,
                      UserQuotaMapper userQuotaMapper,
                      SysUserMapper sysUserMapper,
                      CloudEcsClient cloudEcsClient,
                      AsyncTaskService asyncTaskService,
                      EcsAsyncWorker ecsAsyncWorker,
                      EcsCacheService ecsCacheService,
                      CloudProperties cloudProperties) {
        this(cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper, cloudEcsClient,
                asyncTaskService, ecsAsyncWorker, ecsCacheService, cloudProperties,
                null, null, null, null, null, null, null, null, null, null, createDefaultMapper(), null, null);
    }

    public EcsService(CloudEcsInstanceMapper cloudEcsInstanceMapper,
                      UserQuotaMapper userQuotaMapper,
                      SysUserMapper sysUserMapper,
                      CloudEcsClient cloudEcsClient,
                      AsyncTaskService asyncTaskService,
                      EcsAsyncWorker ecsAsyncWorker,
                      EcsCacheService ecsCacheService,
                      CloudProperties cloudProperties,
                      CloudKeyPairMapper cloudKeyPairMapper,
                      CloudVpcMapper cloudVpcMapper,
                      CloudSubnetMapper cloudSubnetMapper,
                      CloudSecurityGroupMapper cloudSecurityGroupMapper,
                      CloudSecurityGroupRuleMapper cloudSecurityGroupRuleMapper,
                      CloudEipMapper cloudEipMapper,
                      CloudNetworkClient cloudNetworkClient) {
        this(cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper, cloudEcsClient,
                asyncTaskService, ecsAsyncWorker, ecsCacheService, cloudProperties,
                cloudKeyPairMapper, cloudVpcMapper, cloudSubnetMapper,
                cloudSecurityGroupMapper, cloudSecurityGroupRuleMapper,
                cloudEipMapper, cloudNetworkClient, null, null, null, createDefaultMapper(), null, null);
    }

    public EcsService(CloudEcsInstanceMapper cloudEcsInstanceMapper,
                      UserQuotaMapper userQuotaMapper,
                      SysUserMapper sysUserMapper,
                      CloudEcsClient cloudEcsClient,
                      AsyncTaskService asyncTaskService,
                      EcsAsyncWorker ecsAsyncWorker,
                      EcsCacheService ecsCacheService,
                      CloudProperties cloudProperties,
                      CloudKeyPairMapper cloudKeyPairMapper,
                      CloudVpcMapper cloudVpcMapper,
                      CloudSubnetMapper cloudSubnetMapper,
                      CloudSecurityGroupMapper cloudSecurityGroupMapper,
                      CloudSecurityGroupRuleMapper cloudSecurityGroupRuleMapper,
                      CloudEipMapper cloudEipMapper,
                      CloudNetworkClient cloudNetworkClient,
                      CloudEvsVolumeMapper cloudEvsVolumeMapper,
                      MonitorAlertRecordMapper monitorAlertRecordMapper,
                      SysAuditLogMapper sysAuditLogMapper,
                      ObjectMapper objectMapper) {
        this(cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper, cloudEcsClient,
                asyncTaskService, ecsAsyncWorker, ecsCacheService, cloudProperties,
                cloudKeyPairMapper, cloudVpcMapper, cloudSubnetMapper,
                cloudSecurityGroupMapper, cloudSecurityGroupRuleMapper,
                cloudEipMapper, cloudNetworkClient, cloudEvsVolumeMapper,
                monitorAlertRecordMapper, sysAuditLogMapper, objectMapper, null, null);
    }

    public EcsService(CloudEcsInstanceMapper cloudEcsInstanceMapper,
                      UserQuotaMapper userQuotaMapper,
                      SysUserMapper sysUserMapper,
                      CloudEcsClient cloudEcsClient,
                      AsyncTaskService asyncTaskService,
                      EcsAsyncWorker ecsAsyncWorker,
                      EcsCacheService ecsCacheService,
                      CloudProperties cloudProperties,
                      CloudKeyPairMapper cloudKeyPairMapper,
                      CloudVpcMapper cloudVpcMapper,
                      CloudSubnetMapper cloudSubnetMapper,
                      CloudSecurityGroupMapper cloudSecurityGroupMapper,
                      CloudSecurityGroupRuleMapper cloudSecurityGroupRuleMapper,
                      CloudEipMapper cloudEipMapper,
                      CloudNetworkClient cloudNetworkClient,
                      CloudEvsVolumeMapper cloudEvsVolumeMapper,
                      MonitorAlertRecordMapper monitorAlertRecordMapper,
                      SysAuditLogMapper sysAuditLogMapper,
                      ObjectMapper objectMapper,
                      CloudCatalogService cloudCatalogService) {
        this(cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper, cloudEcsClient,
                asyncTaskService, ecsAsyncWorker, ecsCacheService, cloudProperties,
                cloudKeyPairMapper, cloudVpcMapper, cloudSubnetMapper,
                cloudSecurityGroupMapper, cloudSecurityGroupRuleMapper,
                cloudEipMapper, cloudNetworkClient, cloudEvsVolumeMapper,
                monitorAlertRecordMapper, sysAuditLogMapper, objectMapper, cloudCatalogService, null);
    }

    public EcsService(CloudEcsInstanceMapper cloudEcsInstanceMapper,
                      UserQuotaMapper userQuotaMapper,
                      SysUserMapper sysUserMapper,
                      CloudEcsClient cloudEcsClient,
                      AsyncTaskService asyncTaskService,
                      EcsAsyncWorker ecsAsyncWorker,
                      EcsCacheService ecsCacheService,
                      CloudProperties cloudProperties,
                      CloudKeyPairMapper cloudKeyPairMapper,
                      CloudVpcMapper cloudVpcMapper,
                      CloudSubnetMapper cloudSubnetMapper,
                      CloudSecurityGroupMapper cloudSecurityGroupMapper,
                      CloudSecurityGroupRuleMapper cloudSecurityGroupRuleMapper,
                      CloudEipMapper cloudEipMapper,
                      CloudNetworkClient cloudNetworkClient,
                      CloudEvsVolumeMapper cloudEvsVolumeMapper,
                      MonitorAlertRecordMapper monitorAlertRecordMapper,
                      SysAuditLogMapper sysAuditLogMapper,
                      ObjectMapper objectMapper,
                      CloudCatalogService cloudCatalogService,
                      CloudPricingService cloudPricingService) {
        this(cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper, cloudEcsClient,
                asyncTaskService, ecsAsyncWorker, ecsCacheService, cloudProperties,
                cloudKeyPairMapper, cloudVpcMapper, cloudSubnetMapper,
                cloudSecurityGroupMapper, cloudSecurityGroupRuleMapper,
                cloudEipMapper, cloudNetworkClient, cloudEvsVolumeMapper,
                monitorAlertRecordMapper, sysAuditLogMapper, objectMapper, cloudCatalogService, cloudPricingService, null, null);
    }

    public EcsService(CloudEcsInstanceMapper cloudEcsInstanceMapper,
                      UserQuotaMapper userQuotaMapper,
                      SysUserMapper sysUserMapper,
                      CloudEcsClient cloudEcsClient,
                      AsyncTaskService asyncTaskService,
                      EcsAsyncWorker ecsAsyncWorker,
                      EcsCacheService ecsCacheService,
                      CloudProperties cloudProperties,
                      CloudKeyPairMapper cloudKeyPairMapper,
                      CloudVpcMapper cloudVpcMapper,
                      CloudSubnetMapper cloudSubnetMapper,
                      CloudSecurityGroupMapper cloudSecurityGroupMapper,
                      CloudSecurityGroupRuleMapper cloudSecurityGroupRuleMapper,
                      CloudEipMapper cloudEipMapper,
                      CloudNetworkClient cloudNetworkClient,
                      CloudEvsVolumeMapper cloudEvsVolumeMapper,
                      MonitorAlertRecordMapper monitorAlertRecordMapper,
                      SysAuditLogMapper sysAuditLogMapper,
                      ObjectMapper objectMapper,
                      CloudCatalogService cloudCatalogService,
                      CloudPricingService cloudPricingService,
                      CloudPrivateImageMapper cloudPrivateImageMapper) {
        this(cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper, cloudEcsClient,
                asyncTaskService, ecsAsyncWorker, ecsCacheService, cloudProperties,
                cloudKeyPairMapper, cloudVpcMapper, cloudSubnetMapper,
                cloudSecurityGroupMapper, cloudSecurityGroupRuleMapper,
                cloudEipMapper, cloudNetworkClient, cloudEvsVolumeMapper,
                monitorAlertRecordMapper, sysAuditLogMapper, objectMapper, cloudCatalogService, cloudPricingService,
                cloudPrivateImageMapper, null);
    }

    @Autowired
    public EcsService(CloudEcsInstanceMapper cloudEcsInstanceMapper,
                      UserQuotaMapper userQuotaMapper,
                      SysUserMapper sysUserMapper,
                      CloudEcsClient cloudEcsClient,
                      AsyncTaskService asyncTaskService,
                      EcsAsyncWorker ecsAsyncWorker,
                      EcsCacheService ecsCacheService,
                      CloudProperties cloudProperties,
                      CloudKeyPairMapper cloudKeyPairMapper,
                      CloudVpcMapper cloudVpcMapper,
                      CloudSubnetMapper cloudSubnetMapper,
                      CloudSecurityGroupMapper cloudSecurityGroupMapper,
                      CloudSecurityGroupRuleMapper cloudSecurityGroupRuleMapper,
                      CloudEipMapper cloudEipMapper,
                      CloudNetworkClient cloudNetworkClient,
                      CloudEvsVolumeMapper cloudEvsVolumeMapper,
                      MonitorAlertRecordMapper monitorAlertRecordMapper,
                      SysAuditLogMapper sysAuditLogMapper,
                      ObjectMapper objectMapper,
                      @Autowired(required = false) CloudCatalogService cloudCatalogService,
                      @Autowired(required = false) CloudPricingService cloudPricingService,
                      @Autowired(required = false) CloudPrivateImageMapper cloudPrivateImageMapper,
                      @Autowired(required = false) UserQuotaLockManager userQuotaLockManager) {
        this.cloudEcsInstanceMapper = cloudEcsInstanceMapper;
        this.userQuotaMapper = userQuotaMapper;
        this.sysUserMapper = sysUserMapper;
        this.cloudEcsClient = cloudEcsClient;
        this.asyncTaskService = asyncTaskService;
        this.ecsAsyncWorker = ecsAsyncWorker;
        this.ecsCacheService = ecsCacheService;
        this.cloudProperties = cloudProperties;
        this.cloudKeyPairMapper = cloudKeyPairMapper;
        this.cloudVpcMapper = cloudVpcMapper;
        this.cloudSubnetMapper = cloudSubnetMapper;
        this.cloudSecurityGroupMapper = cloudSecurityGroupMapper;
        this.cloudSecurityGroupRuleMapper = cloudSecurityGroupRuleMapper;
        this.cloudEipMapper = cloudEipMapper;
        this.cloudNetworkClient = cloudNetworkClient;
        this.cloudEvsVolumeMapper = cloudEvsVolumeMapper;
        this.monitorAlertRecordMapper = monitorAlertRecordMapper;
        this.sysAuditLogMapper = sysAuditLogMapper;
        this.objectMapper = objectMapper != null ? objectMapper : createDefaultMapper();
        this.cloudCatalogService = cloudCatalogService;
        this.cloudPricingService = cloudPricingService;
        this.cloudPrivateImageMapper = cloudPrivateImageMapper;
        this.userQuotaLockManager = userQuotaLockManager != null ? userQuotaLockManager : new UserQuotaLockManager();
    }

    private static ObjectMapper createDefaultMapper() {
        ObjectMapper om = new ObjectMapper();
        om.registerModule(new JavaTimeModule());
        return om;
    }

    public EcsSpecVO getSpecs() {
        return getSpecs(false);
    }

    public EcsSpecVO getSpecs(boolean forceRefresh) {
        String region = (cloudProperties.getHuaweicloud() != null
                && StringUtils.hasText(cloudProperties.getHuaweicloud().getRegion()))
                ? cloudProperties.getHuaweicloud().getRegion().trim()
                : "cn-north-4";
        boolean huaweicloudMode = "huaweicloud".equalsIgnoreCase(cloudProperties.getMode());

        List<AvailabilityZoneVO> availabilityZones = cloudCatalogService != null
                ? cloudCatalogService.getAvailabilityZones(forceRefresh)
                : List.of(new AvailabilityZoneVO(region + "a", "可用区 1 (" + region + "a)", true));

        List<EcsSpecVO.ImageOption> images;
        if (cloudCatalogService != null) {
            List<ImageOptionVO> catalogImages = cloudCatalogService.getPublicImages(forceRefresh);
            images = catalogImages.stream()
                    .map(img -> new EcsSpecVO.ImageOption(
                            img.getId(), img.getName(), img.getOsType(),
                            img.getOsVersion(), img.getMinDiskGb(), img.getSource()))
                    .toList();
        } else {
            images = List.of(
                    new EcsSpecVO.ImageOption("ubuntu-22.04-server-amd64", "Ubuntu 22.04 LTS 64bit", "Linux", "22.04", 40, "mock"),
                    new EcsSpecVO.ImageOption("centos-7.9-x86_64", "CentOS 7.9 64bit", "Linux", "7.9", 40, "mock"),
                    new EcsSpecVO.ImageOption("openeuler-22.03-lts", "openEuler 22.03 LTS 64bit", "Linux", "22.03", 40, "mock")
            );
        }

        List<EcsSpecVO.FlavorOption> flavors;
        List<EcsSpecVO.OfficialFlavorItem> officialMap;
        if (huaweicloudMode && cloudCatalogService != null) {
            String firstAz = availabilityZones.stream()
                    .filter(AvailabilityZoneVO::isAvailable)
                    .map(AvailabilityZoneVO::getCode)
                    .findFirst()
                    .orElse(null);
            List<FlavorOptionVO> liveFlavors = cloudCatalogService.getOfficialFlavors(firstAz, forceRefresh);
            flavors = liveFlavors.stream()
                    .map(f -> new EcsSpecVO.FlavorOption(f.getFlavorId(), f.getName(), f.getVcpu(), f.getMemoryGb(), f.getDescription()))
                    .toList();
            officialMap = liveFlavors.stream()
                    .map(f -> new EcsSpecVO.OfficialFlavorItem(
                            f.getFlavorId(), f.getName(),
                            f.getVcpu() != null ? f.getVcpu() : 1,
                            f.getMemoryGb() != null ? f.getMemoryGb() : 1,
                            f.getHourlyPrice() != null ? f.getHourlyPrice() : 0.08,
                            f.getDescription()))
                    .toList();
        } else {
            flavors = HuaweiFlavorCatalog.OFFICIAL_FLAVORS.stream()
                    .filter(f -> List.of("s6.small.1", "s6.medium.2", "s6.large.2", "c6.xlarge.2").contains(f.flavorId()))
                    .map(f -> new EcsSpecVO.FlavorOption(f.flavorId(), f.name(), f.vcpu(), f.memoryGb(), f.description()))
                    .toList();
            officialMap = HuaweiFlavorCatalog.OFFICIAL_FLAVORS.stream()
                    .map(f -> new EcsSpecVO.OfficialFlavorItem(
                            f.flavorId(), f.name(), f.vcpu(), f.memoryGb(), f.hourlyPrice(), f.description()))
                    .toList();
        }

        List<EcsSpecVO.UserDataTemplateItem> templates = UserDataTemplateCatalog.TEMPLATES.stream()
                .map(t -> new EcsSpecVO.UserDataTemplateItem(t.id(), t.name(), t.description(), t.script()))
                .toList();

        return EcsSpecVO.builder()
                .cloudMode(cloudProperties.getMode())
                .region(region)
                .defaultAuthType("KEYPAIR")
                .flavors(flavors)
                .images(images)
                .availabilityZones(availabilityZones)
                .customOptions(EcsSpecVO.CustomOptions.builder()
                        .vcpuOptions(HuaweiFlavorCatalog.VCPU_OPTIONS)
                        .memoryOptions(HuaweiFlavorCatalog.MEMORY_OPTIONS)
                        .diskTypes(HuaweiFlavorCatalog.DISK_TYPES)
                        .minSystemDiskGb(HuaweiFlavorCatalog.MIN_SYSTEM_DISK_GB)
                        .maxSystemDiskGb(HuaweiFlavorCatalog.MAX_SYSTEM_DISK_GB)
                        .leasePresets(HuaweiFlavorCatalog.LEASE_PRESETS)
                        .maxLeaseHoursForUser(HuaweiFlavorCatalog.USER_MAX_LEASE_HOURS)
                        .maxLeaseHoursForAdmin(HuaweiFlavorCatalog.ADMIN_MAX_LEASE_HOURS)
                        .defaultLeaseAction(HuaweiFlavorCatalog.DEFAULT_LEASE_ACTION)
                        .build())
                .officialFlavorMap(officialMap)
                .userDataTemplates(templates)
                .build();
    }

    public PageResult<EcsInstanceVO> listInstances(long page,
                                                   long size,
                                                   String keyword,
                                                   String status,
                                                   Long ownerUserId,
                                                   boolean forceRefresh) {
        return listInstances(page, size, keyword, status, ownerUserId, forceRefresh, null, null);
    }

    public PageResult<EcsInstanceVO> listInstances(long page,
                                                   long size,
                                                   String keyword,
                                                   String status,
                                                   Long ownerUserId,
                                                   boolean forceRefresh,
                                                   String tagKey,
                                                   String tagValue) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());
        Long effectiveOwnerId = isAdmin ? ownerUserId : currentUser.getUserId();
        boolean hasTagFilter = StringUtils.hasText(tagKey) || StringUtils.hasText(tagValue);

        if (!hasTagFilter) {
            String cacheKey = buildListCacheKey(effectiveOwnerId, page, size, keyword, status);
            if (!forceRefresh) {
                PageResult<EcsInstanceVO> cached = ecsCacheService.getCachedEcsList(cacheKey);
                if (cached != null) {
                    return cached;
                }
            }

            LambdaQueryWrapper<CloudEcsInstance> wrapper = buildListQueryWrapper(effectiveOwnerId, keyword, status);
            Page<CloudEcsInstance> dbPage = cloudEcsInstanceMapper.selectPage(new Page<>(page, size), wrapper);
            List<EcsInstanceVO> records = mapInstanceList(dbPage.getRecords());
            PageResult<EcsInstanceVO> result = new PageResult<>(records, dbPage.getTotal(), dbPage.getCurrent(), dbPage.getSize());
            ecsCacheService.cacheEcsList(cacheKey, result);
            return result;
        }

        LambdaQueryWrapper<CloudEcsInstance> wrapper = buildListQueryWrapper(effectiveOwnerId, keyword, status);
        List<CloudEcsInstance> allMatched = cloudEcsInstanceMapper.selectList(wrapper);
        String targetKey = StringUtils.hasText(tagKey) ? tagKey.trim() : null;
        String targetVal = StringUtils.hasText(tagValue) ? tagValue.trim() : null;

        List<CloudEcsInstance> filtered = (allMatched == null ? List.<CloudEcsInstance>of() : allMatched).stream()
                .filter(item -> matchesTagFilter(item, targetKey, targetVal))
                .toList();

        int fromIdx = (int) Math.max(0, (page - 1) * size);
        int toIdx = (int) Math.min(filtered.size(), fromIdx + size);
        List<CloudEcsInstance> pageSlice = fromIdx >= filtered.size() ? List.of() : filtered.subList(fromIdx, toIdx);
        return new PageResult<>(mapInstanceList(pageSlice), filtered.size(), page, size);
    }

    private LambdaQueryWrapper<CloudEcsInstance> buildListQueryWrapper(Long effectiveOwnerId, String keyword, String status) {
        LambdaQueryWrapper<CloudEcsInstance> wrapper = new LambdaQueryWrapper<>();
        wrapper.ne(CloudEcsInstance::getStatus, "DELETED");
        if (effectiveOwnerId != null) {
            wrapper.eq(CloudEcsInstance::getUserId, effectiveOwnerId);
        }
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            wrapper.and(w -> w.like(CloudEcsInstance::getInstanceName, trimmed)
                    .or().like(CloudEcsInstance::getPrivateIp, trimmed)
                    .or().like(CloudEcsInstance::getCloudInstanceId, trimmed));
        }
        if (StringUtils.hasText(status)) {
            wrapper.eq(CloudEcsInstance::getStatus, status.trim().toUpperCase());
        }
        wrapper.orderByDesc(CloudEcsInstance::getCreatedAt, CloudEcsInstance::getId);
        return wrapper;
    }

    private boolean matchesTagFilter(CloudEcsInstance instance, String targetKey, String targetVal) {
        Map<String, String> tags = EcsTagUtils.parseTags(instance.getTagsJson(), objectMapper);
        if (tags.isEmpty()) {
            return false;
        }
        if (targetKey != null && targetVal != null) {
            return Objects.equals(tags.get(targetKey), targetVal);
        }
        if (targetKey != null) {
            return tags.containsKey(targetKey);
        }
        return targetVal != null && tags.containsValue(targetVal);
    }

    private List<EcsInstanceVO> mapInstanceList(List<CloudEcsInstance> instances) {
        if (instances == null || instances.isEmpty()) {
            return List.of();
        }
        Map<Long, String> usernameMap = resolveUsernames(instances);
        Map<Long, String> vpcNameMap = resolveVpcNames(instances);
        Map<Long, String> subnetNameMap = resolveSubnetNames(instances);
        Map<Long, String> sgNameMap = resolveSgNames(instances);

        return instances.stream()
                .map(item -> toVO(item,
                        usernameMap.get(item.getUserId()),
                        item.getVpcId() != null ? vpcNameMap.get(item.getVpcId()) : null,
                        item.getSubnetId() != null ? subnetNameMap.get(item.getSubnetId()) : null,
                        item.getSecurityGroupId() != null ? sgNameMap.get(item.getSecurityGroupId()) : null))
                .toList();
    }

    public EcsInstanceVO getInstance(Long id) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        SysUser owner = sysUserMapper.selectById(instance.getUserId());
        String vpcName = resolveSingleVpcName(instance.getVpcId());
        String subnetName = resolveSingleSubnetName(instance.getSubnetId());
        String sgName = resolveSingleSgName(instance.getSecurityGroupId());
        return toVO(instance, owner != null ? owner.getUsername() : null, vpcName, subnetName, sgName);
    }

    public EcsOverviewVO getOverview(Long id) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        EcsInstanceVO instanceVO = getInstance(id);

        VpcVO vpcVO = null;
        if (instance.getVpcId() != null && cloudVpcMapper != null) {
            CloudVpc vpc = cloudVpcMapper.selectById(instance.getVpcId());
            if (vpc != null) {
                vpcVO = VpcVO.builder()
                        .id(vpc.getId())
                        .userId(vpc.getUserId())
                        .cloudVpcId(vpc.getCloudVpcId())
                        .vpcName(vpc.getVpcName())
                        .cidrBlock(vpc.getCidrBlock())
                        .region(vpc.getRegion())
                        .status(vpc.getStatus())
                        .createdAt(vpc.getCreatedAt())
                        .updatedAt(vpc.getUpdatedAt())
                        .build();
            }
        }

        SubnetVO subnetVO = null;
        if (instance.getSubnetId() != null && cloudSubnetMapper != null) {
            CloudSubnet subnet = cloudSubnetMapper.selectById(instance.getSubnetId());
            if (subnet != null) {
                subnetVO = SubnetVO.builder()
                        .id(subnet.getId())
                        .userId(subnet.getUserId())
                        .vpcId(subnet.getVpcId())
                        .vpcName(vpcVO != null ? vpcVO.getVpcName() : null)
                        .cloudSubnetId(subnet.getCloudSubnetId())
                        .subnetName(subnet.getSubnetName())
                        .cidrBlock(subnet.getCidrBlock())
                        .gatewayIp(subnet.getGatewayIp())
                        .availabilityZone(subnet.getAvailabilityZone())
                        .status(subnet.getStatus())
                        .createdAt(subnet.getCreatedAt())
                        .updatedAt(subnet.getUpdatedAt())
                        .build();
            }
        }

        SecurityGroupVO sgVO = null;
        List<SecurityGroupRuleVO> sgRuleVOs = List.of();
        if (instance.getSecurityGroupId() != null && cloudSecurityGroupMapper != null) {
            CloudSecurityGroup sg = cloudSecurityGroupMapper.selectById(instance.getSecurityGroupId());
            if (sg != null) {
                List<CloudSecurityGroupRule> rules = cloudSecurityGroupRuleMapper != null
                        ? cloudSecurityGroupRuleMapper.selectList(
                        new LambdaQueryWrapper<CloudSecurityGroupRule>()
                                .eq(CloudSecurityGroupRule::getSgId, sg.getId())
                                .orderByAsc(CloudSecurityGroupRule::getPriority, CloudSecurityGroupRule::getId))
                        : List.of();
                sgRuleVOs = (rules == null ? List.<CloudSecurityGroupRule>of() : rules).stream()
                        .map(rule -> {
                            SecurityGroupRiskUtils.RiskAssessment risk = SecurityGroupRiskUtils.evaluateRule(rule);
                            return SecurityGroupRuleVO.builder()
                                    .id(rule.getId())
                                    .sgId(rule.getSgId())
                                    .cloudRuleId(rule.getCloudRuleId())
                                    .direction(rule.getDirection())
                                    .ethertype(rule.getEthertype())
                                    .protocol(rule.getProtocol())
                                    .portRange(rule.getPortRange())
                                    .remoteCidr(rule.getRemoteIpPrefix())
                                    .action(rule.getAction())
                                    .priority(rule.getPriority())
                                    .riskLevel(risk.riskLevel())
                                    .riskMessage(risk.riskMessage())
                                    .createdAt(rule.getCreatedAt())
                                    .build();
                        })
                        .toList();
                int highRiskCount = (int) sgRuleVOs.stream().filter(r -> "HIGH".equals(r.getRiskLevel())).count();
                sgVO = SecurityGroupVO.builder()
                        .id(sg.getId())
                        .userId(sg.getUserId())
                        .cloudSgId(sg.getCloudSgId())
                        .sgName(sg.getSgName())
                        .vpcId(sg.getVpcId())
                        .vpcName(vpcVO != null ? vpcVO.getVpcName() : null)
                        .description(sg.getDescription())
                        .ruleCount(sgRuleVOs.size())
                        .highRiskRuleCount(highRiskCount)
                        .createdAt(sg.getCreatedAt())
                        .updatedAt(sg.getUpdatedAt())
                        .build();
            }
        }

        List<EvsVolumeVO> attachedVolumes = List.of();
        if (cloudEvsVolumeMapper != null) {
            List<CloudEvsVolume> vols = cloudEvsVolumeMapper.selectList(
                    new LambdaQueryWrapper<CloudEvsVolume>()
                            .eq(CloudEvsVolume::getAttachedEcsId, instance.getId())
                            .ne(CloudEvsVolume::getStatus, "DELETED")
            );
            if (vols != null) {
                attachedVolumes = vols.stream()
                        .map(v -> EvsVolumeVO.builder()
                                .id(v.getId())
                                .userId(v.getUserId())
                                .cloudVolumeId(v.getCloudVolumeId())
                                .volumeName(v.getVolumeName())
                                .volumeType(v.getVolumeType())
                                .sizeGb(v.getSizeGb())
                                .availabilityZone(v.getAvailabilityZone())
                                .status(v.getStatus())
                                .attachedEcsId(v.getAttachedEcsId())
                                .attachedEcsName(instance.getInstanceName())
                                .deviceName(v.getDeviceName())
                                .createdAt(v.getCreatedAt())
                                .updatedAt(v.getUpdatedAt())
                                .build())
                        .toList();
            }
        }

        EipVO boundEipVO = null;
        if (cloudEipMapper != null) {
            CloudEip eip = cloudEipMapper.selectOne(
                    new LambdaQueryWrapper<CloudEip>()
                            .eq(CloudEip::getBoundEcsId, instance.getId())
                            .eq(CloudEip::getStatus, "BOUND")
                            .last("LIMIT 1")
            );
            if (eip != null) {
                boundEipVO = EipVO.builder()
                        .id(eip.getId())
                        .userId(eip.getUserId())
                        .cloudEipId(eip.getCloudEipId())
                        .publicIp(eip.getPublicIp())
                        .bandwidthMbps(eip.getBandwidthMbps())
                        .chargeMode(eip.getChargeMode())
                        .status(eip.getStatus())
                        .boundEcsId(eip.getBoundEcsId())
                        .boundEcsName(instance.getInstanceName())
                        .boundPrivateIp(instance.getPrivateIp())
                        .createdAt(eip.getCreatedAt())
                        .updatedAt(eip.getUpdatedAt())
                        .build();
            }
        }

        List<AlertRecordVO> recentAlerts = List.of();
        if (monitorAlertRecordMapper != null) {
            List<MonitorAlertRecord> alerts = monitorAlertRecordMapper.selectList(
                    new LambdaQueryWrapper<MonitorAlertRecord>()
                            .eq(MonitorAlertRecord::getEcsId, instance.getId())
                            .orderByDesc(MonitorAlertRecord::getTriggeredAt, MonitorAlertRecord::getId)
                            .last("LIMIT 5")
            );
            if (alerts != null) {
                recentAlerts = alerts.stream()
                        .map(a -> {
                            CesMetricSupport.MetricDefinition def = CesMetricSupport.findMetric(a.getMetricName());
                            return AlertRecordVO.builder()
                                    .id(a.getId())
                                    .ruleId(a.getRuleId())
                                    .userId(a.getUserId())
                                    .ecsId(a.getEcsId())
                                    .ecsName(instance.getInstanceName())
                                    .metricName(a.getMetricName())
                                    .metricLabel(def != null ? def.label() : a.getMetricName())
                                    .unit(def != null ? def.unit() : "")
                                    .currentValue(a.getCurrentValue())
                                    .thresholdValue(a.getThresholdValue())
                                    .severity(a.getAlertLevel())
                                    .message(a.getMessage())
                                    .isRead(Integer.valueOf(1).equals(a.getIsRead()))
                                    .triggeredAt(a.getTriggeredAt())
                                    .build();
                        })
                        .toList();
            }
        }

        List<AuditLogVO> recentAudits = List.of();
        if (sysAuditLogMapper != null) {
            String uriPattern = "/ecs/" + instance.getId();
            List<SysAuditLog> logs = sysAuditLogMapper.selectList(
                    new LambdaQueryWrapper<SysAuditLog>()
                            .eq(SysAuditLog::getUserId, instance.getUserId())
                            .and(w -> w.like(SysAuditLog::getRequestUri, uriPattern)
                                    .or().like(SysAuditLog::getRequestParams, instance.getInstanceName()))
                            .orderByDesc(SysAuditLog::getCreatedAt, SysAuditLog::getId)
                            .last("LIMIT 10")
            );
            if (logs != null) {
                recentAudits = logs.stream()
                        .map(l -> AuditLogVO.builder()
                                .id(l.getId())
                                .userId(l.getUserId())
                                .username(l.getUsername())
                                .module(l.getModule())
                                .action(l.getAction())
                                .requestMethod(l.getRequestMethod())
                                .requestUri(l.getRequestUri())
                                .requestParams(l.getRequestParams())
                                .status(l.getStatus())
                                .responseCode(l.getResponseCode())
                                .errorMsg(l.getErrorMsg())
                                .clientIp(l.getClientIp())
                                .costMs(l.getCostMs())
                                .createdAt(l.getCreatedAt())
                                .build())
                        .toList();
            }
        }

        return EcsOverviewVO.builder()
                .instance(instanceVO)
                .vpc(vpcVO)
                .subnet(subnetVO)
                .securityGroup(sgVO)
                .securityGroupRules(sgRuleVOs)
                .attachedVolumes(attachedVolumes)
                .boundEip(boundEipVO)
                .connectGuide(getConnectGuide(id))
                .recentAlerts(recentAlerts)
                .recentAuditLogs(recentAudits)
                .build();
    }

    @Transactional(rollbackFor = Exception.class)
    public EcsCreateResponseVO createInstance(EcsCreateRequest request) {
        HuaweiFlavorCatalog.ResolvedFlavor resolved = HuaweiFlavorCatalog.resolveForCreate(
                request.getFlavorId(),
                request.getVcpu(),
                request.getMemoryGb(),
                request.getSystemDiskGb(),
                request.getSystemDiskType(),
                Boolean.TRUE.equals(request.getAutoMatchOfficialFlavor()),
                cloudProperties.getMode()
        );
        String normalizedLeaseAction = normalizeLeaseAction(request.getLeaseAction());
        if (request.getLeaseHours() != null && request.getLeaseHours() <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "租期时长不能为 0，如需不限租期请选择永久模式，或填写至少 1 小时");
        }

        String tagsJson = EcsTagUtils.validateAndSerialize(request.getTags(), objectMapper);
        Map<String, String> parsedTags = EcsTagUtils.parseTags(tagsJson, objectMapper);

        UserSession currentUser = UserContextHolder.requireCurrentUser();
        Long userId = currentUser.getUserId();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        String effectiveImageId = resolveEffectiveCreateImageId(request, resolved.systemDiskGb(), userId, isAdmin);
        int roleMaxLeaseHours = isAdmin
                ? HuaweiFlavorCatalog.ADMIN_MAX_LEASE_HOURS
                : HuaweiFlavorCatalog.USER_MAX_LEASE_HOURS;
        boolean permanentLease = Boolean.TRUE.equals(request.getPermanent()) || request.getLeaseHours() == null;
        if (!permanentLease && request.getLeaseHours() > roleMaxLeaseHours) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "当前角色租期时长不能超过 " + roleMaxLeaseHours + " 小时");
        }

        String authType = resolveAuthType(request);
        CloudKeyPair keyPair = null;
        if ("KEYPAIR".equals(authType)) {
            if (request.getKeypairId() == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "密钥登录模式必须选择 SSH 密钥对 (keypairId)");
            }
            keyPair = requireAccessibleKeyPair(request.getKeypairId(), userId, isAdmin);
        } else {
            String pwd = request.getAdminPassword();
            if (!StringUtils.hasText(pwd) || pwd.length() < 8 || pwd.length() > 32) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "密码登录模式初始密码长度需在8-32位之间");
            }
        }

        final CloudKeyPair selectedKeyPair = keyPair;
        String resolvedUserData = UserDataTemplateCatalog.resolveUserData(request.getUserData(), request.getUserDataTemplate());
        String userDataBase64 = UserDataTemplateCatalog.toBase64(resolvedUserData);

        String region = StringUtils.hasText(request.getRegion())
                ? request.getRegion().trim()
                : cloudProperties.getHuaweicloud().getRegion();

        ResolvedNetwork resolvedNetwork = resolveNetwork(request, userId, isAdmin, region);

        boolean allocateEip = Boolean.TRUE.equals(request.getAllocateEip());
        int eipBandwidthMbps = request.getEipBandwidthMbps() != null ? request.getEipBandwidthMbps() : 5;

        record CreatedEcsPair(CloudEcsInstance instance, CloudAsyncTask task) {}
        CreatedEcsPair created = userQuotaLockManager.executeWithUserLock(userId, () -> {
            UserQuota quota = resolveQuotaForUpdate(userId);
            enforceEcsQuota(userId, quota, resolved.vcpu(), resolved.memoryGb());
            if (allocateEip) {
                enforceEipQuota(userId, quota);
            }
            if ("huaweicloud".equalsIgnoreCase(cloudProperties.getMode())
                    && !Boolean.TRUE.equals(request.getAutoCreateDefaultNetwork())
                    && !StringUtils.hasText(resolvedNetwork.cloudVpcId())
                    && !StringUtils.hasText(resolvedNetwork.cloudSubnetId())) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "华为云真云模式下创建云主机必须指定 VPC/子网，或开启自动装配默认网络");
            }

            int defaultHour = quota.getDefaultAutoShutdownHour() != null ? quota.getDefaultAutoShutdownHour() : 2;
            boolean shutdownEnabled = request.getAutoShutdownEnabled() != null
                    ? request.getAutoShutdownEnabled()
                    : defaultHour > 0;
            Integer shutdownHour = request.getAutoShutdownHour();
            if (shutdownEnabled && shutdownHour == null) {
                shutdownHour = Math.floorMod(defaultHour, 24);
            }
            final boolean finalShutdownEnabled = shutdownEnabled;
            final Integer finalShutdownHour = shutdownHour;

            LocalDateTime now = LocalDateTime.now();
            LocalDateTime leaseExpireAt = permanentLease ? null : now.plusHours(request.getLeaseHours());

            CloudEcsInstance inst = new CloudEcsInstance();
            inst.setUserId(userId);
            inst.setCloudInstanceId("pending-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
            inst.setInstanceName(request.getInstanceName().trim());
            inst.setRegion(region);
            inst.setFlavorId(resolved.flavorId());
            inst.setVcpu(resolved.vcpu());
            inst.setMemoryGb(resolved.memoryGb());
            inst.setSystemDiskGb(resolved.systemDiskGb());
            inst.setSystemDiskType(resolved.systemDiskType());
            inst.setImageId(effectiveImageId);
            inst.setAuthType(authType);
            inst.setKeypairId(selectedKeyPair != null ? selectedKeyPair.getId() : null);
            inst.setKeypairName(selectedKeyPair != null ? selectedKeyPair.getName() : null);
            inst.setVpcId(resolvedNetwork.vpcId());
            inst.setSubnetId(resolvedNetwork.subnetId());
            inst.setSecurityGroupId(resolvedNetwork.securityGroupId());
            inst.setDeletionProtection(Boolean.TRUE.equals(request.getDeletionProtection()));
            inst.setUserData(resolvedUserData);
            inst.setUserDataTemplate(StringUtils.hasText(request.getUserDataTemplate()) ? request.getUserDataTemplate().trim() : null);
            inst.setTagsJson(tagsJson);
            inst.setStatus("CREATING");
            inst.setAutoShutdownEnabled(finalShutdownEnabled ? 1 : 0);
            inst.setAutoShutdownHour(finalShutdownEnabled ? finalShutdownHour : null);
            inst.setLeaseExpireAt(leaseExpireAt);
            inst.setLeaseAction(normalizedLeaseAction);
            inst.setSavedIdleHours(0);
            inst.setRemark(request.getRemark());
            inst.setCreatedAt(now);
            inst.setUpdatedAt(now);
            cloudEcsInstanceMapper.insert(inst);

            CloudAsyncTask pendingTask = asyncTaskService.createPendingTask(userId, "ECS", inst.getId(), "CREATE");
            return new CreatedEcsPair(inst, pendingTask);
        });

        CloudEcsInstance instance = created.instance();
        CloudAsyncTask task = created.task();

        CloudEcsClient.EcsCreateSpec spec = new CloudEcsClient.EcsCreateSpec(
                instance.getInstanceName(),
                instance.getRegion(),
                instance.getFlavorId(),
                instance.getImageId(),
                "PASSWORD".equals(authType) ? request.getAdminPassword() : null,
                resolvedNetwork.cloudVpcId(),
                resolvedNetwork.cloudSubnetId(),
                instance.getSystemDiskGb(),
                instance.getSystemDiskType(),
                keyPair != null ? keyPair.getCloudKeypairName() : null,
                resolvedNetwork.cloudSgId(),
                userDataBase64,
                authType,
                allocateEip,
                eipBandwidthMbps,
                StringUtils.hasText(request.getAvailabilityZone()) ? request.getAvailabilityZone().trim() : null,
                parsedTags
        );

        Runnable dispatchAfterCommit = () -> {
            ecsCacheService.evictAllEcsLists();
            ecsAsyncWorker.executeCreateEcs(task.getTaskId(), instance.getId(), spec);
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchAfterCommit.run();
                }
            });
        } else {
            dispatchAfterCommit.run();
        }

        return EcsCreateResponseVO.builder()
                .taskId(task.getTaskId())
                .instanceId(instance.getId())
                .status(task.getStatus())
                .build();
    }

    public EcsInstanceVO updateTags(Long id, EcsTagsUpdateRequest request) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        ensureNotTransitioning(instance);
        String tagsJson = EcsTagUtils.validateAndSerialize(request != null ? request.getTags() : null, objectMapper);
        Map<String, String> parsedTags = EcsTagUtils.parseTags(tagsJson, objectMapper);
        cloudEcsClient.syncInstanceTags(instance.getCloudInstanceId(), parsedTags);
        instance.setTagsJson(tagsJson);
        instance.setUpdatedAt(LocalDateTime.now());
        cloudEcsInstanceMapper.updateById(instance);
        ecsCacheService.evictAllEcsLists();
        return toVO(instance, null);
    }

    public EcsBatchActionResultVO batchAction(EcsBatchActionRequest request) {
        String action = request.getAction().trim().toUpperCase();
        if (!VALID_BATCH_ACTIONS.contains(action)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的批量操作类型: " + action + "，仅支持 START / STOP / SET_AUTO_SHUTDOWN");
        }
        if ("SET_AUTO_SHUTDOWN".equals(action)
                && Boolean.TRUE.equals(request.getAutoShutdownEnabled())
                && request.getAutoShutdownHour() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "批量开启定时关机时必须指定自动关机小时(0-23)");
        }

        List<EcsBatchActionResultVO.BatchItemResult> items = new ArrayList<>();
        int succeeded = 0;
        int failed = 0;

        for (Long ecsId : request.getEcsIds()) {
            String instName = null;
            try {
                CloudEcsInstance snapshot = ecsId != null ? cloudEcsInstanceMapper.selectById(ecsId) : null;
                if (snapshot != null) {
                    instName = snapshot.getInstanceName();
                }
                switch (action) {
                    case "START" -> startInstance(ecsId);
                    case "STOP" -> stopInstance(ecsId);
                    case "SET_AUTO_SHUTDOWN" -> {
                        EcsAutoShutdownRequest sd = new EcsAutoShutdownRequest();
                        sd.setAutoShutdownEnabled(Boolean.TRUE.equals(request.getAutoShutdownEnabled()));
                        sd.setAutoShutdownHour(request.getAutoShutdownHour());
                        updateAutoShutdown(ecsId, sd);
                    }
                }
                succeeded++;
                items.add(EcsBatchActionResultVO.BatchItemResult.builder()
                        .ecsId(ecsId)
                        .instanceName(instName)
                        .success(true)
                        .message("操作成功")
                        .build());
            } catch (BusinessException be) {
                failed++;
                items.add(EcsBatchActionResultVO.BatchItemResult.builder()
                        .ecsId(ecsId)
                        .instanceName(instName)
                        .success(false)
                        .message(be.getMessage())
                        .build());
            } catch (Exception ex) {
                failed++;
                items.add(EcsBatchActionResultVO.BatchItemResult.builder()
                        .ecsId(ecsId)
                        .instanceName(instName)
                        .success(false)
                        .message(ex.getMessage())
                        .build());
            }
        }

        if (succeeded > 0) {
            ecsCacheService.evictAllEcsLists();
        }

        return EcsBatchActionResultVO.builder()
                .action(action)
                .total(items.size())
                .succeededCount(succeeded)
                .failedCount(failed)
                .items(items)
                .build();
    }

    public EcsSyncStatusVO syncInstanceStatus(Long id) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        ensureNotTransitioning(instance);

        String previousStatus = instance.getStatus();
        String cloudStatus = cloudEcsClient.syncInstanceStatus(instance.getCloudInstanceId(), previousStatus);
        String currentStatus = StringUtils.hasText(cloudStatus) ? cloudStatus.trim().toUpperCase() : previousStatus;
        boolean drifted = !Objects.equals(previousStatus, currentStatus);
        LocalDateTime now = LocalDateTime.now();

        if (drifted) {
            instance.setStatus(currentStatus);
            if ("RUNNING".equals(currentStatus)) {
                instance.setLastStartedAt(now);
            }
            instance.setUpdatedAt(now);
            cloudEcsInstanceMapper.updateById(instance);
            ecsCacheService.evictAllEcsLists();
        }

        String msg = drifted
                ? String.format("检测到云端状态漂移，本地状态已由 %s 同步为 %s", previousStatus, currentStatus)
                : "云端状态与本地一致（" + currentStatus + "），无需变更";

        return EcsSyncStatusVO.builder()
                .ecsId(instance.getId())
                .instanceName(instance.getInstanceName())
                .previousStatus(previousStatus)
                .currentStatus(currentStatus)
                .drifted(drifted)
                .syncedAt(now)
                .message(msg)
                .build();
    }

    public EcsInstanceVO startInstance(Long id) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        ensureNotTransitioning(instance);
        if ("RUNNING".equals(instance.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "云主机已在运行中，无需重复开机");
        }
        if (!"STOPPED".equals(instance.getStatus()) && !"ERROR".equals(instance.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "当前状态不允许开机: " + instance.getStatus());
        }
        cloudEcsClient.startInstance(instance.getCloudInstanceId());
        LocalDateTime now = LocalDateTime.now();
        instance.setStatus("RUNNING");
        instance.setLastStartedAt(now);
        instance.setUpdatedAt(now);
        cloudEcsInstanceMapper.updateById(instance);
        ecsCacheService.evictAllEcsLists();
        return toVO(instance, null);
    }

    public EcsInstanceVO stopInstance(Long id) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        ensureNotTransitioning(instance);
        if ("STOPPED".equals(instance.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "云主机已处于关机状态");
        }
        if (!"RUNNING".equals(instance.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "仅运行中的云主机支持关机: " + instance.getStatus());
        }
        cloudEcsClient.stopInstance(instance.getCloudInstanceId());
        instance.setStatus("STOPPED");
        instance.setUpdatedAt(LocalDateTime.now());
        cloudEcsInstanceMapper.updateById(instance);
        ecsCacheService.evictAllEcsLists();
        return toVO(instance, null);
    }

    public EcsResizeFlavorsVO getResizeFlavors(Long id) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        int currentVcpu = instance.getVcpu() != null ? instance.getVcpu() : 1;
        int currentMem = instance.getMemoryGb() != null ? instance.getMemoryGb() : 1;

        List<CloudEcsClient.ResizeFlavorCandidate> rawCandidates =
                cloudEcsClient.listResizeFlavors(instance.getCloudInstanceId(), instance.getFlavorId());
        Map<String, CloudEcsClient.ResizeFlavorCandidate> deduped = new LinkedHashMap<>();
        if (rawCandidates != null) {
            for (CloudEcsClient.ResizeFlavorCandidate candidate : rawCandidates) {
                if (candidate != null && StringUtils.hasText(candidate.flavorId())) {
                    deduped.putIfAbsent(candidate.flavorId().trim(), candidate);
                }
            }
        }
        List<CloudEcsClient.ResizeFlavorCandidate> sorted = deduped.values().stream()
                .sorted(Comparator.comparingInt(CloudEcsClient.ResizeFlavorCandidate::vcpu)
                        .thenComparingInt(CloudEcsClient.ResizeFlavorCandidate::memoryGb)
                        .thenComparing(CloudEcsClient.ResizeFlavorCandidate::flavorId))
                .toList();

        CloudPricingClient.PriceQuoteResult currentQuote = quoteComputeHourly(
                instance.getFlavorId(), currentVcpu, currentMem);
        BigDecimal currentHourly = currentQuote.hourlyPrice();
        BigDecimal currentMonthly = currentHourly.multiply(HOURS_PER_MONTH).setScale(2, RoundingMode.HALF_UP);

        QuotaUsageSnapshot usage = loadActiveQuotaUsage(instance.getUserId());
        UserQuota quota = resolveQuotaOrDefault(instance.getUserId());

        boolean anyFallback = !currentQuote.isLiveBss();
        String fallbackReason = currentQuote.fallbackReason();
        String pricingSource = currentQuote.pricingSource();
        String pricingSourceLabel = currentQuote.pricingSourceLabel();
        String pricingNote = currentQuote.pricingNote();

        List<EcsResizeFlavorOptionVO> options = new ArrayList<>();
        for (CloudEcsClient.ResizeFlavorCandidate candidate : sorted) {
            boolean isCurrent = StringUtils.hasText(instance.getFlavorId())
                    && candidate.flavorId().equalsIgnoreCase(instance.getFlavorId());
            QuotaEvaluation quotaEval = evaluateResizeQuota(
                    quota, usage, currentVcpu, currentMem, candidate.vcpu(), candidate.memoryGb());

            CloudPricingClient.PriceQuoteResult quote = isCurrent
                    ? currentQuote
                    : quoteComputeHourly(candidate.flavorId(), candidate.vcpu(), candidate.memoryGb());
            if (!quote.isLiveBss()) {
                anyFallback = true;
                if (!StringUtils.hasText(fallbackReason) && StringUtils.hasText(quote.fallbackReason())) {
                    fallbackReason = quote.fallbackReason();
                }
            }
            BigDecimal candidateHourly = quote.hourlyPrice();
            BigDecimal candidateMonthly = candidateHourly.multiply(HOURS_PER_MONTH).setScale(2, RoundingMode.HALF_UP);
            BigDecimal hourlyDiff = candidateHourly.subtract(currentHourly).setScale(4, RoundingMode.HALF_UP);
            BigDecimal monthlyDiff = hourlyDiff.multiply(HOURS_PER_MONTH).setScale(2, RoundingMode.HALF_UP);

            options.add(EcsResizeFlavorOptionVO.builder()
                    .flavorId(candidate.flavorId())
                    .name(candidate.name())
                    .vcpu(candidate.vcpu())
                    .memoryGb(candidate.memoryGb())
                    .current(isCurrent)
                    .available(!candidate.disabled())
                    .quotaAllowed(quotaEval.allowed())
                    .quotaReason(quotaEval.reason())
                    .hourlyPrice(candidateHourly)
                    .monthlyPrice(candidateMonthly)
                    .hourlyDiff(hourlyDiff)
                    .monthlyDiff(monthlyDiff)
                    .pricingSource(quote.pricingSource())
                    .pricingSourceLabel(quote.pricingSourceLabel())
                    .pricingNote(quote.pricingNote())
                    .build());
        }

        if (anyFallback) {
            pricingSource = CloudPricingClient.SOURCE_LOCAL_REFERENCE;
            pricingSourceLabel = CloudPricingClient.LABEL_LOCAL_REFERENCE;
        }

        return EcsResizeFlavorsVO.builder()
                .ecsId(instance.getId())
                .instanceName(instance.getInstanceName())
                .currentFlavorId(instance.getFlavorId())
                .currentVcpu(currentVcpu)
                .currentMemoryGb(currentMem)
                .currentHourlyPrice(currentHourly)
                .currentMonthlyPrice(currentMonthly)
                .pricingSource(pricingSource)
                .pricingSourceLabel(pricingSourceLabel)
                .pricingNote(pricingNote)
                .fallbackReason(fallbackReason)
                .flavors(options)
                .build();
    }

    public EcsCreateResponseVO resizeInstance(Long id, EcsResizeRequest request) {
        if (request == null || !StringUtils.hasText(request.getTargetFlavorId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "目标规格 flavorId 不能为空");
        }
        String targetFlavorId = request.getTargetFlavorId().trim();
        CloudEcsInstance preCheck = requireAccessibleInstance(id);
        String normalizedMode = StringUtils.hasText(request.getMode()) ? request.getMode().trim() : null;

        record ResizePair(CloudEcsInstance instance, CloudAsyncTask task, String previousStatus, int targetVcpu, int targetMemoryGb) {}
        ResizePair resized = userQuotaLockManager.executeWithUserLock(preCheck.getUserId(), () -> {
            CloudEcsInstance inst = requireAccessibleInstance(id);
            ensureNotTransitioning(inst);
            if (!"STOPPED".equals(inst.getStatus())) {
                throw new BusinessException(ErrorCode.CONFLICT,
                        "仅已关机（STOPPED）状态的云主机支持变更规格，请先关机后再试（当前状态: " + inst.getStatus() + "）");
            }
            if (StringUtils.hasText(inst.getFlavorId())
                    && inst.getFlavorId().equalsIgnoreCase(targetFlavorId)) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "目标规格与当前规格相同，无需变更");
            }

            CloudEcsClient.ResizeFlavorCandidate candidate = resolveTargetResizeFlavor(
                    inst.getCloudInstanceId(), inst.getFlavorId(), targetFlavorId);
            if (candidate.disabled()) {
                throw new BusinessException(ErrorCode.CONFLICT, "目标规格当前已售罄或不可用: " + targetFlavorId);
            }
            int tvcpu = candidate.vcpu();
            int tmem = candidate.memoryGb();

            int currentVcpu = inst.getVcpu() != null ? inst.getVcpu() : 1;
            int currentMem = inst.getMemoryGb() != null ? inst.getMemoryGb() : 1;
            if (tvcpu > currentVcpu || tmem > currentMem) {
                UserQuota quota = resolveQuotaOrDefault(inst.getUserId());
                QuotaUsageSnapshot usage = loadActiveQuotaUsage(inst.getUserId());
                QuotaEvaluation eval = evaluateResizeQuota(quota, usage, currentVcpu, currentMem, tvcpu, tmem);
                if (!eval.allowed()) {
                    throw new BusinessException(ErrorCode.QUOTA_EXCEEDED, eval.reason());
                }
            }

            String prev = inst.getStatus();
            inst.setStatus("RESIZING");
            inst.setUpdatedAt(LocalDateTime.now());
            cloudEcsInstanceMapper.updateById(inst);
            CloudAsyncTask pendingTask = asyncTaskService.createPendingTask(inst.getUserId(), "ECS", inst.getId(), "RESIZE");
            return new ResizePair(inst, pendingTask, prev, tvcpu, tmem);
        });

        CloudEcsInstance instance = resized.instance();
        CloudAsyncTask task = resized.task();
        String previousStatus = resized.previousStatus();
        int targetVcpu = resized.targetVcpu();
        int targetMemoryGb = resized.targetMemoryGb();

        ecsCacheService.evictAllEcsLists();
        ecsAsyncWorker.executeResizeEcs(
                task.getTaskId(),
                instance.getId(),
                instance.getCloudInstanceId(),
                targetFlavorId,
                targetVcpu,
                targetMemoryGb,
                normalizedMode,
                previousStatus
        );
        return EcsCreateResponseVO.builder()
                .taskId(task.getTaskId())
                .instanceId(instance.getId())
                .status(task.getStatus())
                .build();
    }

    public EcsCreateResponseVO rebootInstance(Long id) {
        return rebootInstance(id, null);
    }

    public EcsCreateResponseVO rebootInstance(Long id, EcsRebootRequest request) {
        String rebootType = (request != null && StringUtils.hasText(request.getType()))
                ? request.getType().trim().toUpperCase(Locale.ROOT)
                : "SOFT";
        if (!"SOFT".equals(rebootType) && !"HARD".equals(rebootType)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的重启类型: " + rebootType + "，仅支持 SOFT（软重启）或 HARD（强制重启）");
        }

        CloudEcsInstance instance = requireAccessibleInstance(id);
        ensureNotTransitioning(instance);
        if (!"RUNNING".equals(instance.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "仅运行中的云主机支持重启: " + instance.getStatus());
        }

        String previousStatus = instance.getStatus();
        instance.setStatus("REBOOTING");
        instance.setUpdatedAt(LocalDateTime.now());
        cloudEcsInstanceMapper.updateById(instance);

        CloudAsyncTask task = asyncTaskService.createPendingTask(instance.getUserId(), "ECS", instance.getId(), "REBOOT");
        ecsCacheService.evictAllEcsLists();
        ecsAsyncWorker.executeRebootEcs(
                task.getTaskId(),
                instance.getId(),
                instance.getCloudInstanceId(),
                rebootType,
                previousStatus
        );
        return EcsCreateResponseVO.builder()
                .taskId(task.getTaskId())
                .instanceId(instance.getId())
                .status(task.getStatus())
                .build();
    }

    public EcsCreateResponseVO reinstallOs(Long id, EcsReinstallOsRequest request) {
        EcsReinstallOsRequest req = request != null ? request : new EcsReinstallOsRequest();
        return rebuildOs(id, null, req.getAuthType(), req.getAdminPassword(), req.getKeypairId(),
                req.getUserData(), req.getUserDataTemplate(), false);
    }

    public EcsCreateResponseVO changeOs(Long id, EcsChangeOsRequest request) {
        if (request == null || !StringUtils.hasText(request.getImageId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "目标系统镜像 imageId 不能为空");
        }
        return rebuildOs(id, request.getImageId().trim(), request.getAuthType(), request.getAdminPassword(),
                request.getKeypairId(), request.getUserData(), request.getUserDataTemplate(), true);
    }

    public void resetPassword(Long id, EcsResetPasswordRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "重置密码请求体不能为空");
        }
        CloudEcsInstance instance = requireAccessibleInstance(id);
        ensureNotTransitioning(instance);
        if (!"STOPPED".equals(instance.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "仅已关机（STOPPED）状态的云主机支持一键重置密码，请先关机后再试（当前状态: " + instance.getStatus() + "）");
        }
        validateHuaweiCloudPassword(request.getNewPassword());
        cloudEcsClient.resetPassword(instance.getCloudInstanceId(), request.getNewPassword());
        instance.setUpdatedAt(LocalDateTime.now());
        cloudEcsInstanceMapper.updateById(instance);
        ecsCacheService.evictAllEcsLists();
    }

    public EcsInstanceVO updateAutoShutdown(Long id, EcsAutoShutdownRequest request) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        ensureNotTransitioning(instance);
        boolean enabled = Boolean.TRUE.equals(request.getAutoShutdownEnabled());
        if (enabled && request.getAutoShutdownHour() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "启用自动关机时请指定自动关机小时(0-23)");
        }
        instance.setAutoShutdownEnabled(enabled ? 1 : 0);
        instance.setAutoShutdownHour(enabled ? request.getAutoShutdownHour() : null);
        instance.setUpdatedAt(LocalDateTime.now());
        cloudEcsInstanceMapper.updateById(instance);
        ecsCacheService.evictAllEcsLists();
        return toVO(instance, null);
    }

    public EcsInstanceVO updateLease(Long id, EcsLeaseRequest request) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        ensureNotTransitioning(instance);

        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());
        int roleMaxLeaseHours = isAdmin
                ? HuaweiFlavorCatalog.ADMIN_MAX_LEASE_HOURS
                : HuaweiFlavorCatalog.USER_MAX_LEASE_HOURS;

        if (request.getLeaseHours() != null && request.getLeaseHours() <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "租期时长不能为 0，如需不限租期请选择永久模式，或填写至少 1 小时");
        }
        if (request.getExtendHours() != null && request.getExtendHours() <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "续期时长至少为 1 小时");
        }

        String leaseAction = StringUtils.hasText(request.getLeaseAction())
                ? normalizeLeaseAction(request.getLeaseAction())
                : (StringUtils.hasText(instance.getLeaseAction()) ? instance.getLeaseAction() : "STOP");
        LocalDateTime now = LocalDateTime.now();

        if (Boolean.TRUE.equals(request.getPermanent())
                || (request.getLeaseHours() == null && request.getExtendHours() == null)) {
            instance.setLeaseExpireAt(null);
        } else if (request.getExtendHours() != null) {
            int extendHours = request.getExtendHours();
            if (extendHours > roleMaxLeaseHours) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "单次续期时长不能超过当前角色上限（" + roleMaxLeaseHours + " 小时）");
            }
            LocalDateTime base = (instance.getLeaseExpireAt() != null && instance.getLeaseExpireAt().isAfter(now))
                    ? instance.getLeaseExpireAt()
                    : now;
            LocalDateTime candidate = base.plusHours(extendHours);
            LocalDateTime maxAllowed = now.plusHours(roleMaxLeaseHours);
            if (candidate.isAfter(maxAllowed)) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "续期后总剩余租期不能超过当前角色上限（" + roleMaxLeaseHours + " 小时）");
            }
            instance.setLeaseExpireAt(candidate);
        } else {
            int leaseHours = request.getLeaseHours();
            if (leaseHours > roleMaxLeaseHours) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "租期时长不能超过当前角色上限（" + roleMaxLeaseHours + " 小时）");
            }
            instance.setLeaseExpireAt(now.plusHours(leaseHours));
        }

        instance.setLeaseAction(leaseAction);
        instance.setUpdatedAt(now);
        cloudEcsInstanceMapper.updateById(instance);
        ecsCacheService.evictAllEcsLists();
        return toVO(instance, null);
    }

    public EcsInstanceVO renewLease(Long id, EcsLeaseRenewRequest request) {
        if (request == null || request.getExtendHours() == null || request.getExtendHours() <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "续期时长至少为 1 小时");
        }
        EcsLeaseRequest leaseReq = new EcsLeaseRequest();
        leaseReq.setExtendHours(request.getExtendHours());
        leaseReq.setLeaseAction(request.getLeaseAction());
        return updateLease(id, leaseReq);
    }

    public EcsInstanceVO updateDeletionProtection(Long id, EcsDeletionProtectionRequest request) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        ensureNotTransitioning(instance);
        instance.setDeletionProtection(Boolean.TRUE.equals(request.getEnabled()));
        instance.setUpdatedAt(LocalDateTime.now());
        cloudEcsInstanceMapper.updateById(instance);
        ecsCacheService.evictAllEcsLists();
        return toVO(instance, null);
    }

    public EcsConnectGuideVO getConnectGuide(Long id) {
        CloudEcsInstance instance = requireAccessibleInstance(id);

        boolean instanceRunning = "RUNNING".equalsIgnoreCase(instance.getStatus());
        EcsConnectGuideVO.CheckItem runningCheck = EcsConnectGuideVO.CheckItem.builder()
                .code("INSTANCE_RUNNING")
                .label("实例运行状态")
                .passed(instanceRunning)
                .message(instanceRunning ? "云主机当前处于 RUNNING 运行中状态" : "当前状态为 " + instance.getStatus() + "，请先开机后再连接")
                .fixRoute("/ecs")
                .build();

        String publicIp = instance.getPublicIp();
        if (!StringUtils.hasText(publicIp) && cloudEipMapper != null) {
            CloudEip boundEip = cloudEipMapper.selectOne(
                    new LambdaQueryWrapper<CloudEip>()
                            .eq(CloudEip::getBoundEcsId, instance.getId())
                            .eq(CloudEip::getStatus, "BOUND")
                            .last("LIMIT 1")
            );
            if (boundEip != null) {
                publicIp = boundEip.getPublicIp();
            }
        }
        boolean hasPublicIp = StringUtils.hasText(publicIp);
        EcsConnectGuideVO.CheckItem publicIpCheck = EcsConnectGuideVO.CheckItem.builder()
                .code("PUBLIC_IP_BOUND")
                .label("弹性公网 IP (EIP)")
                .passed(hasPublicIp)
                .message(hasPublicIp ? "已绑定公网 IP：" + publicIp : "尚未绑定弹性公网 IP，公网无法直连 SSH")
                .fixRoute("/network?tab=eip")
                .build();

        SshRuleEvaluation sshEval = evaluateSshPortRule(instance.getSecurityGroupId());
        EcsConnectGuideVO.CheckItem sshCheck = EcsConnectGuideVO.CheckItem.builder()
                .code("SSH_PORT_OPEN")
                .label("安全组入方向 SSH (TCP/22)")
                .passed(sshEval.allowed())
                .message(sshEval.message())
                .fixRoute("/network?tab=sg")
                .build();

        String authType = StringUtils.hasText(instance.getAuthType()) ? instance.getAuthType() : "PASSWORD";
        String targetIp = hasPublicIp ? publicIp : "<EIP_公网IP>";
        String sshCommand;
        if ("KEYPAIR".equalsIgnoreCase(authType)) {
            String keyFile = (StringUtils.hasText(instance.getKeypairName()) ? instance.getKeypairName() : "my-key") + ".pem";
            sshCommand = "chmod 400 " + keyFile + " && ssh -i " + keyFile + " root@" + targetIp;
        } else {
            sshCommand = "ssh root@" + targetIp;
        }

        boolean ready = instanceRunning && hasPublicIp && sshEval.allowed();
        return EcsConnectGuideVO.builder()
                .ecsId(instance.getId())
                .instanceName(instance.getInstanceName())
                .status(instance.getStatus())
                .authType(authType)
                .keypairName(instance.getKeypairName())
                .username("root")
                .publicIp(publicIp)
                .privateIp(instance.getPrivateIp())
                .sshPort(22)
                .ready(ready)
                .sshCommand(sshCommand)
                .checks(List.of(runningCheck, publicIpCheck, sshCheck))
                .build();
    }

    public EcsRemoteConsoleVO getRemoteConsole(Long id) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        if (!"RUNNING".equalsIgnoreCase(instance.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "仅运行中（RUNNING）状态的云主机支持打开 Web VNC 控制台");
        }
        CloudEcsClient.RemoteConsoleOutcome outcome = cloudEcsClient.getRemoteConsole(instance.getCloudInstanceId());
        String mode = cloudProperties.getMode() != null ? cloudProperties.getMode() : "mock";
        String notice = "huaweicloud".equalsIgnoreCase(mode)
                ? "已通过华为云官方 ShowServerRemoteConsole 接口签发一次性 noVNC 远程控制台地址，请在新窗口中完成交互式登录。"
                : "当前运行于 Mock 本地拟真模式：系统已生成模拟 noVNC 控制台会话地址；切换至真实华为云模式后将直连真实 Web VNC 页面。";
        return EcsRemoteConsoleVO.builder()
                .ecsId(instance.getId())
                .instanceName(instance.getInstanceName())
                .cloudInstanceId(instance.getCloudInstanceId())
                .url(outcome.url())
                .protocol(outcome.protocol())
                .type(outcome.type())
                .cloudMode(mode)
                .interactiveNotice(notice)
                .expiresHint("一次性会话链接有效期较短，若连接失效请重新获取。")
                .build();
    }

    public EcsCreateResponseVO deleteInstance(Long id) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        if (Boolean.TRUE.equals(instance.getDeletionProtection())) {
            throw new BusinessException(ErrorCode.CONFLICT, "该云主机已开启删除保护，请先关闭删除保护后再执行删除");
        }
        if (TRANSITIONING_STATUSES.contains(instance.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "当前状态不允许删除: " + instance.getStatus());
        }
        String previousStatus = instance.getStatus();
        instance.setStatus("DELETING");
        instance.setUpdatedAt(LocalDateTime.now());
        cloudEcsInstanceMapper.updateById(instance);

        CloudAsyncTask task = asyncTaskService.createPendingTask(instance.getUserId(), "ECS", instance.getId(), "DELETE");
        ecsCacheService.evictAllEcsLists();
        ecsAsyncWorker.executeDeleteEcs(task.getTaskId(), instance.getId(), instance.getCloudInstanceId(), previousStatus);

        return EcsCreateResponseVO.builder()
                .taskId(task.getTaskId())
                .instanceId(instance.getId())
                .status(task.getStatus())
                .build();
    }

    private String resolveAuthType(EcsCreateRequest request) {
        if (!StringUtils.hasText(request.getAuthType())) {
            return request.getKeypairId() != null ? "KEYPAIR" : "PASSWORD";
        }
        String upper = request.getAuthType().trim().toUpperCase();
        if (!"KEYPAIR".equals(upper) && !"PASSWORD".equals(upper)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "不支持的登录方式 authType，仅支持 KEYPAIR 或 PASSWORD");
        }
        return upper;
    }

    private CloudKeyPair requireAccessibleKeyPair(Long keypairId, Long userId, boolean isAdmin) {
        if (cloudKeyPairMapper == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "密钥对仓储服务未初始化");
        }
        CloudKeyPair kp = cloudKeyPairMapper.selectById(keypairId);
        if (kp == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "所选 SSH 密钥对不存在");
        }
        if (!isAdmin && !userId.equals(kp.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权使用其他用户的 SSH 密钥对");
        }
        return kp;
    }

    private ResolvedNetwork resolveNetwork(EcsCreateRequest request, Long userId, boolean isAdmin, String region) {
        Long vpcId = request.getVpcId();
        Long subnetId = request.getSubnetId();
        Long sgId = request.getSecurityGroupId();
        String cloudVpcId = null;
        String cloudSubnetId = null;
        String cloudSgId = null;

        if (subnetId != null) {
            if (cloudSubnetMapper == null || cloudVpcMapper == null) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "网络仓储服务未初始化");
            }
            CloudSubnet subnet = cloudSubnetMapper.selectById(subnetId);
            if (subnet == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "所选子网不存在");
            }
            if (!isAdmin && !userId.equals(subnet.getUserId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权使用其他用户的子网");
            }
            if (vpcId != null && !Objects.equals(vpcId, subnet.getVpcId())) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "所选子网不属于指定的 VPC");
            }
            vpcId = subnet.getVpcId();
            cloudSubnetId = subnet.getCloudSubnetId();
        }

        if (vpcId != null) {
            if (cloudVpcMapper == null) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "VPC 仓储服务未初始化");
            }
            CloudVpc vpc = cloudVpcMapper.selectById(vpcId);
            if (vpc == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "所选 VPC 不存在");
            }
            if (!isAdmin && !userId.equals(vpc.getUserId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权使用其他用户的 VPC");
            }
            cloudVpcId = vpc.getCloudVpcId();
        }

        if (sgId != null) {
            if (cloudSecurityGroupMapper == null) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "安全组仓储服务未初始化");
            }
            CloudSecurityGroup sg = cloudSecurityGroupMapper.selectById(sgId);
            if (sg == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "所选安全组不存在");
            }
            if (!isAdmin && !userId.equals(sg.getUserId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权使用其他用户的安全组");
            }
            cloudSgId = sg.getCloudSgId();
        }

        if (Boolean.TRUE.equals(request.getAutoCreateDefaultNetwork()) && vpcId == null
                && cloudVpcMapper != null && cloudSubnetMapper != null
                && cloudSecurityGroupMapper != null && cloudSecurityGroupRuleMapper != null
                && cloudNetworkClient != null) {
            CloudVpc defaultVpc = findOrCreateDefaultVpc(userId, region);
            vpcId = defaultVpc.getId();
            cloudVpcId = defaultVpc.getCloudVpcId();

            CloudSubnet defaultSubnet = findOrCreateDefaultSubnet(userId, defaultVpc, region);
            subnetId = defaultSubnet.getId();
            cloudSubnetId = defaultSubnet.getCloudSubnetId();

            if (sgId == null) {
                CloudSecurityGroup defaultSg = findOrCreateDefaultSg(userId, defaultVpc);
                sgId = defaultSg.getId();
                cloudSgId = defaultSg.getCloudSgId();
            }
        }

        return new ResolvedNetwork(vpcId, subnetId, sgId, cloudVpcId, cloudSubnetId, cloudSgId);
    }

    private CloudVpc findOrCreateDefaultVpc(Long userId, String region) {
        CloudVpc existing = cloudVpcMapper.selectOne(
                new LambdaQueryWrapper<CloudVpc>()
                        .eq(CloudVpc::getUserId, userId)
                        .eq(CloudVpc::getVpcName, "default-vpc")
                        .last("LIMIT 1")
        );
        if (existing != null) {
            return existing;
        }
        String cloudVpcId = cloudNetworkClient.createVpc("default-vpc", "10.0.0.0/16", region);
        LocalDateTime now = LocalDateTime.now();
        CloudVpc vpc = new CloudVpc();
        vpc.setUserId(userId);
        vpc.setCloudVpcId(cloudVpcId);
        vpc.setVpcName("default-vpc");
        vpc.setCidrBlock("10.0.0.0/16");
        vpc.setRegion(region);
        vpc.setStatus("OK");
        vpc.setCreatedAt(now);
        vpc.setUpdatedAt(now);
        cloudVpcMapper.insert(vpc);
        return vpc;
    }

    private CloudSubnet findOrCreateDefaultSubnet(Long userId, CloudVpc vpc, String region) {
        CloudSubnet existing = cloudSubnetMapper.selectOne(
                new LambdaQueryWrapper<CloudSubnet>()
                        .eq(CloudSubnet::getVpcId, vpc.getId())
                        .last("LIMIT 1")
        );
        if (existing != null) {
            return existing;
        }
        String az = region + "a";
        String cloudSubnetId = cloudNetworkClient.createSubnet(
                vpc.getCloudVpcId(), "default-subnet", "10.0.1.0/24", "10.0.1.1", az);
        LocalDateTime now = LocalDateTime.now();
        CloudSubnet subnet = new CloudSubnet();
        subnet.setUserId(userId);
        subnet.setVpcId(vpc.getId());
        subnet.setCloudSubnetId(cloudSubnetId);
        subnet.setSubnetName("default-subnet");
        subnet.setCidrBlock("10.0.1.0/24");
        subnet.setGatewayIp("10.0.1.1");
        subnet.setAvailabilityZone(az);
        subnet.setStatus("ACTIVE");
        subnet.setCreatedAt(now);
        subnet.setUpdatedAt(now);
        cloudSubnetMapper.insert(subnet);
        return subnet;
    }

    private CloudSecurityGroup findOrCreateDefaultSg(Long userId, CloudVpc vpc) {
        CloudSecurityGroup existing = cloudSecurityGroupMapper.selectOne(
                new LambdaQueryWrapper<CloudSecurityGroup>()
                        .eq(CloudSecurityGroup::getUserId, userId)
                        .eq(CloudSecurityGroup::getSgName, "default-sg")
                        .last("LIMIT 1")
        );
        if (existing != null) {
            return existing;
        }
        String desc = "默认实训安全组（放行 SSH 22 端口）";
        String cloudSgId = cloudNetworkClient.createSecurityGroup("default-sg", vpc.getCloudVpcId(), desc);
        LocalDateTime now = LocalDateTime.now();
        CloudSecurityGroup sg = new CloudSecurityGroup();
        sg.setUserId(userId);
        sg.setCloudSgId(cloudSgId);
        sg.setSgName("default-sg");
        sg.setVpcId(vpc.getId());
        sg.setDescription(desc);
        sg.setCreatedAt(now);
        sg.setUpdatedAt(now);
        cloudSecurityGroupMapper.insert(sg);

        String cloudRuleId = cloudNetworkClient.createSecurityGroupRule(
                new CloudNetworkClient.SgRuleSpec(cloudSgId, "INGRESS", "IPv4", "TCP", "22", "0.0.0.0/0")
        );
        CloudSecurityGroupRule rule = new CloudSecurityGroupRule();
        rule.setSgId(sg.getId());
        rule.setCloudRuleId(cloudRuleId);
        rule.setDirection("INGRESS");
        rule.setEthertype("IPv4");
        rule.setProtocol("TCP");
        rule.setPortRange("22");
        rule.setRemoteIpPrefix("0.0.0.0/0");
        rule.setAction("allow");
        rule.setPriority(1);
        rule.setCreatedAt(now);
        cloudSecurityGroupRuleMapper.insert(rule);
        return sg;
    }

    private SshRuleEvaluation evaluateSshPortRule(Long sgId) {
        if (sgId == null) {
            return new SshRuleEvaluation(false, "实例未关联安全组，请前往安全组控制台绑定并放行入方向 TCP 22 端口");
        }
        if (cloudSecurityGroupRuleMapper == null) {
            return new SshRuleEvaluation(false, "安全组规则服务未初始化");
        }
        List<CloudSecurityGroupRule> rules = cloudSecurityGroupRuleMapper.selectList(
                new LambdaQueryWrapper<CloudSecurityGroupRule>().eq(CloudSecurityGroupRule::getSgId, sgId)
        );
        if (rules == null || rules.isEmpty()) {
            return new SshRuleEvaluation(false, "所关联安全组尚无入方向规则，需放行 TCP 22 端口");
        }
        boolean allowed = rules.stream().anyMatch(rule ->
                "INGRESS".equalsIgnoreCase(rule.getDirection())
                        && "allow".equalsIgnoreCase(rule.getAction())
                        && ("TCP".equalsIgnoreCase(rule.getProtocol()) || "ANY".equalsIgnoreCase(rule.getProtocol()))
                        && ("ANY".equalsIgnoreCase(rule.getProtocol()) || coversPort22(rule.getPortRange()))
        );
        return allowed
                ? new SshRuleEvaluation(true, "安全组已配置入方向 TCP 22 放行规则")
                : new SshRuleEvaluation(false, "安全组未放行入方向 TCP 22 端口，请添加允许规则");
    }

    private boolean coversPort22(String portRange) {
        if (!StringUtils.hasText(portRange)) {
            return true;
        }
        String trimmed = portRange.trim();
        if ("ALL".equalsIgnoreCase(trimmed) || "*".equals(trimmed)) {
            return true;
        }
        for (String token : trimmed.split(",")) {
            String part = token.trim();
            if (part.isEmpty()) {
                continue;
            }
            if (part.contains("-")) {
                String[] bounds = part.split("-", 2);
                try {
                    int start = Integer.parseInt(bounds[0].trim());
                    int end = Integer.parseInt(bounds[1].trim());
                    if (start <= 22 && 22 <= end) {
                        return true;
                    }
                } catch (NumberFormatException ignored) {
                    // Ignore malformed token
                }
            } else {
                try {
                    if (Integer.parseInt(part) == 22) {
                        return true;
                    }
                } catch (NumberFormatException ignored) {
                    // Ignore malformed token
                }
            }
        }
        return false;
    }

    private void enforceEipQuota(Long userId, UserQuota quota) {
        if (cloudEipMapper == null) {
            return;
        }
        Long activeCount = cloudEipMapper.selectCount(
                new LambdaQueryWrapper<CloudEip>()
                        .eq(CloudEip::getUserId, userId)
                        .notIn(CloudEip::getStatus, "RELEASED", "DELETED")
        );
        int used = activeCount != null ? activeCount.intValue() : 0;
        int maxEip = quota.getMaxEipCount() != null ? quota.getMaxEipCount() : 2;
        if (used + 1 > maxEip) {
            throw new BusinessException(ErrorCode.QUOTA_EXCEEDED,
                    "弹性公网 IP 数量超出配额上限(" + used + "/" + maxEip + ")");
        }
    }

    private String normalizeLeaseAction(String leaseAction) {
        if (!StringUtils.hasText(leaseAction)) {
            return "STOP";
        }
        String upper = leaseAction.trim().toUpperCase();
        if (!"STOP".equals(upper) && !"DELETE".equals(upper)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "不支持的到期动作，仅支持 STOP 或 DELETE");
        }
        return upper;
    }

    private CloudEcsInstance requireAccessibleInstance(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEcsInstance instance = cloudEcsInstanceMapper.selectById(id);
        if (instance == null || "DELETED".equals(instance.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "云主机不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(instance.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问或操作其他用户的云主机");
        }
        return instance;
    }

    private void ensureNotTransitioning(CloudEcsInstance instance) {
        if (TRANSITIONING_STATUSES.contains(instance.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "云主机正处于状态变更中: " + instance.getStatus());
        }
    }

    private EcsCreateResponseVO rebuildOs(Long id,
                                          String targetImageId,
                                          String rawAuthType,
                                          String adminPassword,
                                          Long keypairId,
                                          String rawUserData,
                                          String userDataTemplate,
                                          boolean isChangeOs) {
        CloudEcsInstance instance = requireAccessibleInstance(id);
        ensureNotTransitioning(instance);
        if (!"STOPPED".equals(instance.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "仅已关机（STOPPED）状态的云主机支持重装或切换操作系统，请先关机后再试（当前状态: " + instance.getStatus() + "）");
        }

        if (isChangeOs) {
            validateImageCompatibility(targetImageId, instance.getSystemDiskGb());
        }

        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());
        String authType = resolveRebuildAuthType(rawAuthType, keypairId, adminPassword, instance.getAuthType());
        CloudKeyPair keyPair = null;
        if ("KEYPAIR".equals(authType)) {
            Long effectiveKeypairId = keypairId != null ? keypairId : instance.getKeypairId();
            if (effectiveKeypairId == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "密钥登录模式必须选择 SSH 密钥对 (keypairId)");
            }
            keyPair = requireAccessibleKeyPair(effectiveKeypairId, currentUser.getUserId(), isAdmin);
        } else {
            validateHuaweiCloudPassword(adminPassword);
        }

        String resolvedUserData = UserDataTemplateCatalog.resolveUserData(rawUserData, userDataTemplate);
        String userDataBase64 = UserDataTemplateCatalog.toBase64(resolvedUserData);

        String previousStatus = instance.getStatus();
        String transitioningStatus = isChangeOs ? "CHANGING_OS" : "REINSTALLING";
        String actionName = isChangeOs ? "CHANGE_OS" : "REINSTALL_OS";

        instance.setStatus(transitioningStatus);
        instance.setUpdatedAt(LocalDateTime.now());
        cloudEcsInstanceMapper.updateById(instance);

        CloudAsyncTask task = asyncTaskService.createPendingTask(instance.getUserId(), "ECS", instance.getId(), actionName);
        ecsCacheService.evictAllEcsLists();

        if (isChangeOs) {
            ecsAsyncWorker.executeChangeOs(
                    task.getTaskId(),
                    instance.getId(),
                    instance.getCloudInstanceId(),
                    targetImageId,
                    authType,
                    "PASSWORD".equals(authType) ? adminPassword : null,
                    keyPair != null ? keyPair.getId() : null,
                    keyPair != null ? keyPair.getName() : null,
                    keyPair != null ? keyPair.getCloudKeypairName() : null,
                    resolvedUserData,
                    StringUtils.hasText(userDataTemplate) ? userDataTemplate.trim() : null,
                    userDataBase64,
                    previousStatus
            );
        } else {
            ecsAsyncWorker.executeReinstallOs(
                    task.getTaskId(),
                    instance.getId(),
                    instance.getCloudInstanceId(),
                    authType,
                    "PASSWORD".equals(authType) ? adminPassword : null,
                    keyPair != null ? keyPair.getId() : null,
                    keyPair != null ? keyPair.getName() : null,
                    keyPair != null ? keyPair.getCloudKeypairName() : null,
                    resolvedUserData,
                    StringUtils.hasText(userDataTemplate) ? userDataTemplate.trim() : null,
                    userDataBase64,
                    previousStatus
            );
        }

        return EcsCreateResponseVO.builder()
                .taskId(task.getTaskId())
                .instanceId(instance.getId())
                .status(task.getStatus())
                .build();
    }

    private String resolveRebuildAuthType(String rawAuthType,
                                          Long keypairId,
                                          String adminPassword,
                                          String fallbackInstanceAuthType) {
        if (StringUtils.hasText(rawAuthType)) {
            String upper = rawAuthType.trim().toUpperCase(Locale.ROOT);
            if (!"KEYPAIR".equals(upper) && !"PASSWORD".equals(upper)) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "不支持的登录方式 authType: " + upper + "，仅支持 KEYPAIR 或 PASSWORD");
            }
            return upper;
        }
        if (keypairId != null) {
            return "KEYPAIR";
        }
        if (StringUtils.hasText(adminPassword)) {
            return "PASSWORD";
        }
        if ("KEYPAIR".equalsIgnoreCase(fallbackInstanceAuthType)) {
            return "KEYPAIR";
        }
        return "PASSWORD";
    }

    private String resolveEffectiveCreateImageId(EcsCreateRequest request,
                                                 int systemDiskGb,
                                                 Long userId,
                                                 boolean isAdmin) {
        CloudPrivateImage privateImage = null;
        if (request.getPrivateImageId() != null) {
            if (cloudPrivateImageMapper == null) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "私有镜像仓储服务未初始化");
            }
            privateImage = cloudPrivateImageMapper.selectById(request.getPrivateImageId());
            if (privateImage == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "所选私有镜像不存在");
            }
        } else if (cloudPrivateImageMapper != null && StringUtils.hasText(request.getImageId())) {
            privateImage = cloudPrivateImageMapper.selectOne(
                    new QueryWrapper<CloudPrivateImage>().eq("cloud_image_id", request.getImageId().trim())
            );
        }

        if (privateImage != null) {
            if (!isAdmin && !userId.equals(privateImage.getUserId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权使用其他用户的私有镜像");
            }
            if (!"ACTIVE".equalsIgnoreCase(privateImage.getStatus())) {
                throw new BusinessException(ErrorCode.CONFLICT,
                        "所选私有镜像当前不可用: " + privateImage.getStatus());
            }
            int minDisk = privateImage.getMinDiskGb() != null ? privateImage.getMinDiskGb() : 40;
            if (systemDiskGb < minDisk) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "所选私有镜像要求系统盘容量至少为 " + minDisk + " GB（当前配置为 " + systemDiskGb + " GB）");
            }
            return privateImage.getCloudImageId();
        }

        if (!StringUtils.hasText(request.getImageId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "镜像ID不能为空");
        }
        return request.getImageId().trim();
    }

    private void validateImageCompatibility(String targetImageId, Integer currentDiskGb) {
        if (cloudCatalogService == null) {
            return;
        }
        List<ImageOptionVO> images = cloudCatalogService.getPublicImages(false);
        if (images == null || images.isEmpty()) {
            return;
        }
        int effectiveDiskGb = currentDiskGb != null && currentDiskGb > 0 ? currentDiskGb : HuaweiFlavorCatalog.MIN_SYSTEM_DISK_GB;
        images.stream()
                .filter(img -> StringUtils.hasText(img.getId()) && img.getId().equalsIgnoreCase(targetImageId))
                .findFirst()
                .ifPresent(img -> {
                    if (img.getMinDiskGb() != null && effectiveDiskGb < img.getMinDiskGb()) {
                        throw new BusinessException(ErrorCode.BAD_REQUEST,
                                "目标镜像最低系统盘要求为 " + img.getMinDiskGb()
                                        + " GB，当前实例系统盘仅 " + effectiveDiskGb + " GB，无法切换");
                    }
                });
    }

    static void validateHuaweiCloudPassword(String password) {
        if (!StringUtils.hasText(password) || password.length() < 8 || password.length() > 26) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "华为云实例密码长度需在 8-26 位之间");
        }
        boolean hasUpper = false;
        boolean hasLower = false;
        boolean hasDigit = false;
        boolean hasSpecial = false;
        for (int i = 0; i < password.length(); i++) {
            char ch = password.charAt(i);
            if (Character.isWhitespace(ch)) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "华为云实例密码不能包含空格或空白字符");
            }
            if (ch >= 'A' && ch <= 'Z') {
                hasUpper = true;
            } else if (ch >= 'a' && ch <= 'z') {
                hasLower = true;
            } else if (ch >= '0' && ch <= '9') {
                hasDigit = true;
            } else if (ch >= 33 && ch <= 126) {
                hasSpecial = true;
            }
        }
        int categoryCount = (hasUpper ? 1 : 0) + (hasLower ? 1 : 0) + (hasDigit ? 1 : 0) + (hasSpecial ? 1 : 0);
        if (categoryCount < 3) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "密码复杂度不足：需至少包含大写字母、小写字母、数字和特殊符号中的 3 类");
        }
    }

    private CloudEcsClient.ResizeFlavorCandidate resolveTargetResizeFlavor(String cloudInstanceId,
                                                                           String currentFlavorId,
                                                                           String targetFlavorId) {
        List<CloudEcsClient.ResizeFlavorCandidate> candidates =
                cloudEcsClient.listResizeFlavors(cloudInstanceId, currentFlavorId);
        if (candidates != null) {
            for (CloudEcsClient.ResizeFlavorCandidate c : candidates) {
                if (c != null && StringUtils.hasText(c.flavorId())
                        && c.flavorId().equalsIgnoreCase(targetFlavorId)) {
                    return c;
                }
            }
        }
        return HuaweiFlavorCatalog.findByFlavorId(targetFlavorId)
                .map(f -> new CloudEcsClient.ResizeFlavorCandidate(
                        f.flavorId(), f.name(), f.vcpu(), f.memoryGb(), false))
                .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST,
                        "目标规格不存在或不在当前实例可变更范围内: " + targetFlavorId));
    }

    private CloudPricingClient.PriceQuoteResult quoteComputeHourly(String flavorId, int vcpu, int memoryGb) {
        if (cloudPricingService != null) {
            CloudPricingClient.PriceQuoteResult quoted = cloudPricingService.quoteEcsComputeHourly(flavorId, vcpu, memoryGb);
            if (quoted != null && quoted.hourlyPrice() != null) {
                return quoted;
            }
        }
        BigDecimal local = BigDecimal.valueOf(HuaweiFlavorCatalog.computeHourlyCost(vcpu, memoryGb))
                .setScale(4, RoundingMode.HALF_UP);
        return CloudPricingClient.PriceQuoteResult.localReference(
                local,
                "本地目录估算（" + vcpu + " vCPU / " + memoryGb + " GiB）",
                "CloudPricingService 未启用，已回退本地估算"
        );
    }

    private QuotaUsageSnapshot loadActiveQuotaUsage(Long userId) {
        List<CloudEcsInstance> activeList = cloudEcsInstanceMapper.selectList(
                new LambdaQueryWrapper<CloudEcsInstance>()
                        .eq(CloudEcsInstance::getUserId, userId)
                        .notIn(CloudEcsInstance::getStatus, "DELETING", "DELETED")
        );
        int usedCount = activeList != null ? activeList.size() : 0;
        int usedVcpu = activeList != null ? activeList.stream().mapToInt(i -> i.getVcpu() != null ? i.getVcpu() : 0).sum() : 0;
        int usedMem = activeList != null ? activeList.stream().mapToInt(i -> i.getMemoryGb() != null ? i.getMemoryGb() : 0).sum() : 0;
        return new QuotaUsageSnapshot(usedCount, usedVcpu, usedMem);
    }

    private QuotaEvaluation evaluateResizeQuota(UserQuota quota,
                                                QuotaUsageSnapshot usage,
                                                int currentVcpu,
                                                int currentMem,
                                                int targetVcpu,
                                                int targetMem) {
        int projectedVcpu = usage.usedVcpu() - currentVcpu + targetVcpu;
        int projectedMem = usage.usedMemoryGb() - currentMem + targetMem;
        if (targetVcpu > currentVcpu && projectedVcpu > quota.getMaxVcpu()) {
            return new QuotaEvaluation(false,
                    "变更后 vCPU 总核数超出配额上限(当前已用 " + usage.usedVcpu()
                            + " - 原规格 " + currentVcpu + " + 目标 " + targetVcpu
                            + " = " + projectedVcpu + " > 上限 " + quota.getMaxVcpu() + ")");
        }
        if (targetMem > currentMem && projectedMem > quota.getMaxMemoryGb()) {
            return new QuotaEvaluation(false,
                    "变更后内存总容量超出配额上限(当前已用 " + usage.usedMemoryGb()
                            + "GB - 原规格 " + currentMem + "GB + 目标 " + targetMem
                            + "GB = " + projectedMem + "GB > 上限 " + quota.getMaxMemoryGb() + "GB)");
        }
        return new QuotaEvaluation(true, null);
    }

    private UserQuota resolveQuotaForUpdate(Long userId) {
        UserQuota quota = userQuotaMapper.selectByUserIdForUpdate(userId);
        if (quota != null) {
            return quota;
        }
        return resolveQuotaOrDefault(userId);
    }

    private UserQuota resolveQuotaOrDefault(Long userId) {
        UserQuota quota = userQuotaMapper.selectOne(
                new LambdaQueryWrapper<UserQuota>().eq(UserQuota::getUserId, userId)
        );
        if (quota != null) {
            return quota;
        }
        UserQuota fallback = new UserQuota();
        fallback.setUserId(userId);
        fallback.setMaxEcsCount(3);
        fallback.setMaxVcpu(8);
        fallback.setMaxMemoryGb(16);
        fallback.setMaxEipCount(2);
        fallback.setDefaultAutoShutdownHour(2);
        return fallback;
    }

    private void enforceEcsQuota(Long userId, UserQuota quota, int reqVcpu, int reqMemoryGb) {
        List<CloudEcsInstance> activeList = cloudEcsInstanceMapper.selectList(
                new LambdaQueryWrapper<CloudEcsInstance>()
                        .eq(CloudEcsInstance::getUserId, userId)
                        .notIn(CloudEcsInstance::getStatus, "DELETING", "DELETED")
        );
        int usedCount = activeList != null ? activeList.size() : 0;
        int usedVcpu = activeList != null ? activeList.stream().mapToInt(i -> i.getVcpu() != null ? i.getVcpu() : 0).sum() : 0;
        int usedMem = activeList != null ? activeList.stream().mapToInt(i -> i.getMemoryGb() != null ? i.getMemoryGb() : 0).sum() : 0;

        if (usedCount + 1 > quota.getMaxEcsCount()) {
            throw new BusinessException(ErrorCode.QUOTA_EXCEEDED,
                    "ECS 实例数量超出配额上限(" + usedCount + "/" + quota.getMaxEcsCount() + ")");
        }
        if (usedVcpu + reqVcpu > quota.getMaxVcpu()) {
            throw new BusinessException(ErrorCode.QUOTA_EXCEEDED,
                    "vCPU 总核数超出配额上限(已用 " + usedVcpu + " + 申请 " + reqVcpu + " > 上限 " + quota.getMaxVcpu() + ")");
        }
        if (usedMem + reqMemoryGb > quota.getMaxMemoryGb()) {
            throw new BusinessException(ErrorCode.QUOTA_EXCEEDED,
                    "内存总容量超出配额上限(已用 " + usedMem + "GB + 申请 " + reqMemoryGb + "GB > 上限 " + quota.getMaxMemoryGb() + "GB)");
        }
    }

    private Map<Long, String> resolveUsernames(List<CloudEcsInstance> instances) {
        if (instances == null || instances.isEmpty()) {
            return Map.of();
        }
        List<Long> userIds = instances.stream().map(CloudEcsInstance::getUserId).distinct().toList();
        List<SysUser> users = sysUserMapper.selectByIds(userIds);
        if (users == null) {
            return Map.of();
        }
        return users.stream().collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a));
    }

    private Map<Long, String> resolveVpcNames(List<CloudEcsInstance> instances) {
        if (cloudVpcMapper == null || instances == null || instances.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = instances.stream().map(CloudEcsInstance::getVpcId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<CloudVpc> vpcs = cloudVpcMapper.selectByIds(ids);
        return vpcs != null ? vpcs.stream().collect(Collectors.toMap(CloudVpc::getId, CloudVpc::getVpcName, (a, b) -> a)) : Map.of();
    }

    private Map<Long, String> resolveSubnetNames(List<CloudEcsInstance> instances) {
        if (cloudSubnetMapper == null || instances == null || instances.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = instances.stream().map(CloudEcsInstance::getSubnetId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<CloudSubnet> subnets = cloudSubnetMapper.selectByIds(ids);
        return subnets != null ? subnets.stream().collect(Collectors.toMap(CloudSubnet::getId, CloudSubnet::getSubnetName, (a, b) -> a)) : Map.of();
    }

    private Map<Long, String> resolveSgNames(List<CloudEcsInstance> instances) {
        if (cloudSecurityGroupMapper == null || instances == null || instances.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = instances.stream().map(CloudEcsInstance::getSecurityGroupId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<CloudSecurityGroup> groups = cloudSecurityGroupMapper.selectByIds(ids);
        return groups != null ? groups.stream().collect(Collectors.toMap(CloudSecurityGroup::getId, CloudSecurityGroup::getSgName, (a, b) -> a)) : Map.of();
    }

    private String resolveSingleVpcName(Long vpcId) {
        if (vpcId == null || cloudVpcMapper == null) return null;
        CloudVpc vpc = cloudVpcMapper.selectById(vpcId);
        return vpc != null ? vpc.getVpcName() : null;
    }

    private String resolveSingleSubnetName(Long subnetId) {
        if (subnetId == null || cloudSubnetMapper == null) return null;
        CloudSubnet subnet = cloudSubnetMapper.selectById(subnetId);
        return subnet != null ? subnet.getSubnetName() : null;
    }

    private String resolveSingleSgName(Long sgId) {
        if (sgId == null || cloudSecurityGroupMapper == null) return null;
        CloudSecurityGroup sg = cloudSecurityGroupMapper.selectById(sgId);
        return sg != null ? sg.getSgName() : null;
    }

    private String buildListCacheKey(Long ownerId, long page, long size, String keyword, String status) {
        return EcsCacheService.ECS_LIST_KEY_PREFIX
                + "owner=" + (ownerId == null ? "ALL" : ownerId)
                + ":p=" + page
                + ":s=" + size
                + ":k=" + (StringUtils.hasText(keyword) ? keyword.trim() : "")
                + ":st=" + (StringUtils.hasText(status) ? status.trim().toUpperCase() : "");
    }

    private EcsInstanceVO toVO(CloudEcsInstance entity, String ownerUsername) {
        return toVO(entity, ownerUsername, null, null, null);
    }

    private EcsInstanceVO toVO(CloudEcsInstance entity,
                               String ownerUsername,
                               String vpcName,
                               String subnetName,
                               String sgName) {
        return EcsInstanceVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .ownerUsername(ownerUsername)
                .cloudInstanceId(entity.getCloudInstanceId())
                .instanceName(entity.getInstanceName())
                .region(entity.getRegion())
                .flavorId(entity.getFlavorId())
                .vcpu(entity.getVcpu())
                .memoryGb(entity.getMemoryGb())
                .systemDiskGb(entity.getSystemDiskGb() != null ? entity.getSystemDiskGb() : 40)
                .systemDiskType(StringUtils.hasText(entity.getSystemDiskType()) ? entity.getSystemDiskType() : "GPSSD")
                .imageId(entity.getImageId())
                .authType(StringUtils.hasText(entity.getAuthType()) ? entity.getAuthType() : "PASSWORD")
                .keypairId(entity.getKeypairId())
                .keypairName(entity.getKeypairName())
                .vpcId(entity.getVpcId())
                .subnetId(entity.getSubnetId())
                .securityGroupId(entity.getSecurityGroupId())
                .vpcName(vpcName)
                .subnetName(subnetName)
                .securityGroupName(sgName)
                .deletionProtection(Boolean.TRUE.equals(entity.getDeletionProtection()))
                .userDataTemplate(entity.getUserDataTemplate())
                .hasUserData(StringUtils.hasText(entity.getUserData()))
                .privateIp(entity.getPrivateIp())
                .publicIp(entity.getPublicIp())
                .status(entity.getStatus())
                .autoShutdownEnabled(Integer.valueOf(1).equals(entity.getAutoShutdownEnabled()))
                .autoShutdownHour(entity.getAutoShutdownHour())
                .autoShutdownAt(entity.getAutoShutdownAt())
                .leaseExpireAt(entity.getLeaseExpireAt())
                .leaseAction(StringUtils.hasText(entity.getLeaseAction()) ? entity.getLeaseAction() : "STOP")
                .lastStartedAt(entity.getLastStartedAt())
                .savedIdleHours(entity.getSavedIdleHours() != null ? entity.getSavedIdleHours() : 0)
                .remark(entity.getRemark())
                .tags(EcsTagUtils.parseTags(entity.getTagsJson(), objectMapper))
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private record ResolvedNetwork(
            Long vpcId,
            Long subnetId,
            Long securityGroupId,
            String cloudVpcId,
            String cloudSubnetId,
            String cloudSgId
    ) {
    }

    private record SshRuleEvaluation(boolean allowed, String message) {
    }

    private record QuotaUsageSnapshot(int usedCount, int usedVcpu, int usedMemoryGb) {
    }

    private record QuotaEvaluation(boolean allowed, String reason) {
    }
}
