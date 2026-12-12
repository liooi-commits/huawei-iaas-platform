package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.EipAllocateRequest;
import com.biyelunwen.iaas.dto.EipBindRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.EipVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
public class EipService {

    private static final Set<String> BINDABLE_ECS_STATUSES = Set.of("RUNNING", "STOPPED");

    private final CloudEipMapper cloudEipMapper;
    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final UserQuotaMapper userQuotaMapper;
    private final SysUserMapper sysUserMapper;
    private final CloudNetworkClient cloudNetworkClient;
    private final EcsCacheService ecsCacheService;
    private final CloudProperties cloudProperties;
    private final UserQuotaLockManager userQuotaLockManager;

    public EipService(CloudEipMapper cloudEipMapper,
                      CloudEcsInstanceMapper cloudEcsInstanceMapper,
                      UserQuotaMapper userQuotaMapper,
                      SysUserMapper sysUserMapper,
                      CloudNetworkClient cloudNetworkClient,
                      EcsCacheService ecsCacheService,
                      CloudProperties cloudProperties) {
        this(cloudEipMapper, cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper,
                cloudNetworkClient, ecsCacheService, cloudProperties, null);
    }

    @Autowired
    public EipService(CloudEipMapper cloudEipMapper,
                      CloudEcsInstanceMapper cloudEcsInstanceMapper,
                      UserQuotaMapper userQuotaMapper,
                      SysUserMapper sysUserMapper,
                      CloudNetworkClient cloudNetworkClient,
                      EcsCacheService ecsCacheService,
                      CloudProperties cloudProperties,
                      @Autowired(required = false) UserQuotaLockManager userQuotaLockManager) {
        this.cloudEipMapper = cloudEipMapper;
        this.cloudEcsInstanceMapper = cloudEcsInstanceMapper;
        this.userQuotaMapper = userQuotaMapper;
        this.sysUserMapper = sysUserMapper;
        this.cloudNetworkClient = cloudNetworkClient;
        this.ecsCacheService = ecsCacheService;
        this.cloudProperties = cloudProperties;
        this.userQuotaLockManager = userQuotaLockManager != null ? userQuotaLockManager : new UserQuotaLockManager();
    }

    public PageResult<EipVO> listEips(long page, long size, String keyword, String status) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<CloudEip> wrapper = new LambdaQueryWrapper<>();
        wrapper.notIn(CloudEip::getStatus, "RELEASED", "DELETED");
        if (!isAdmin) {
            wrapper.eq(CloudEip::getUserId, currentUser.getUserId());
        }
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            wrapper.and(w -> w.like(CloudEip::getPublicIp, trimmed)
                    .or().like(CloudEip::getCloudEipId, trimmed));
        }
        if (StringUtils.hasText(status)) {
            wrapper.eq(CloudEip::getStatus, status.trim().toUpperCase());
        }
        wrapper.orderByDesc(CloudEip::getCreatedAt, CloudEip::getId);

        Page<CloudEip> dbPage = cloudEipMapper.selectPage(new Page<>(page, size), wrapper);
        List<CloudEip> eips = dbPage.getRecords();
        Map<Long, String> usernames = resolveUsernames(eips);
        Map<Long, CloudEcsInstance> ecsMap = resolveEcsMap(eips);

        List<EipVO> records = eips.stream()
                .map(eip -> {
                    CloudEcsInstance bound = eip.getBoundEcsId() != null ? ecsMap.get(eip.getBoundEcsId()) : null;
                    return toVO(eip, usernames.get(eip.getUserId()),
                            bound != null ? bound.getInstanceName() : null,
                            bound != null ? bound.getPrivateIp() : null);
                })
                .toList();

        return new PageResult<>(records, dbPage.getTotal(), dbPage.getCurrent(), dbPage.getSize());
    }

    @Transactional(rollbackFor = Exception.class)
    public EipVO allocateEip(EipAllocateRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        Long userId = currentUser.getUserId();

        return userQuotaLockManager.executeWithUserLock(userId, () -> {
            UserQuota quota = resolveQuotaForUpdate(userId);
            Long activeCount = cloudEipMapper.selectCount(
                    new LambdaQueryWrapper<CloudEip>()
                            .eq(CloudEip::getUserId, userId)
                            .notIn(CloudEip::getStatus, "RELEASED", "DELETED")
            );
            int used = activeCount != null ? activeCount.intValue() : 0;
            if (used + 1 > quota.getMaxEipCount()) {
                throw new BusinessException(ErrorCode.QUOTA_EXCEEDED,
                        "弹性公网 IP 数量超出配额上限(" + used + "/" + quota.getMaxEipCount() + ")");
            }

            String chargeMode = StringUtils.hasText(request.getChargeMode())
                    ? request.getChargeMode().trim().toLowerCase()
                    : "traffic";
            String region = StringUtils.hasText(request.getRegion())
                    ? request.getRegion().trim()
                    : cloudProperties.getHuaweicloud().getRegion();

            CloudNetworkClient.EipAllocateOutcome outcome = cloudNetworkClient.allocateEip(
                    request.getBandwidthMbps(), chargeMode, region
            );

            LocalDateTime now = LocalDateTime.now();
            CloudEip eip = new CloudEip();
            eip.setUserId(userId);
            eip.setCloudEipId(outcome.cloudEipId());
            eip.setPublicIp(outcome.publicIp());
            eip.setBandwidthMbps(request.getBandwidthMbps());
            eip.setChargeMode(chargeMode);
            eip.setStatus("UNBOUND");
            eip.setCreatedAt(now);
            eip.setUpdatedAt(now);
            try {
                cloudEipMapper.insert(eip);
            } catch (Exception ex) {
                try {
                    cloudNetworkClient.releaseEip(outcome.cloudEipId());
                } catch (Exception releaseEx) {
                    log.warn("Compensating releaseEip failed for cloudEipId={}: {}",
                            outcome.cloudEipId(), releaseEx.getMessage());
                }
                throw ex;
            }

            return toVO(eip, currentUser.getUsername(), null, null);
        });
    }

    @Transactional(rollbackFor = Exception.class)
    public EipVO bindEip(Long id, EipBindRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEip eip = requireAccessibleEip(currentUser, id);

        if (!"UNBOUND".equals(eip.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "仅 UNBOUND 状态的 EIP 允许绑定: " + eip.getStatus());
        }

        CloudEcsInstance ecs = cloudEcsInstanceMapper.selectById(request.getEcsId());
        if (ecs == null || "DELETED".equals(ecs.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "目标云主机不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(ecs.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权将 EIP 绑定到其他用户的云主机");
        }
        if (!BINDABLE_ECS_STATUSES.contains(ecs.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "目标云主机当前状态不支持绑定 EIP: " + ecs.getStatus());
        }

        Long existingBind = cloudEipMapper.selectCount(
                new LambdaQueryWrapper<CloudEip>()
                        .eq(CloudEip::getBoundEcsId, ecs.getId())
                        .eq(CloudEip::getStatus, "BOUND")
        );
        if (StringUtils.hasText(ecs.getPublicIp()) || (existingBind != null && existingBind > 0)) {
            throw new BusinessException(ErrorCode.CONFLICT, "目标云主机已绑定弹性公网 IP，请先解绑");
        }

        cloudNetworkClient.bindEip(eip.getCloudEipId(), ecs.getCloudInstanceId());

        LocalDateTime now = LocalDateTime.now();
        eip.setStatus("BOUND");
        eip.setBoundEcsId(ecs.getId());
        eip.setUpdatedAt(now);
        cloudEipMapper.updateById(eip);

        ecs.setPublicIp(eip.getPublicIp());
        ecs.setUpdatedAt(now);
        cloudEcsInstanceMapper.updateById(ecs);

        ecsCacheService.evictAllEcsLists();
        return toVO(eip, null, ecs.getInstanceName(), ecs.getPrivateIp());
    }

    @Transactional(rollbackFor = Exception.class)
    public EipVO unbindEip(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEip eip = requireAccessibleEip(currentUser, id);

        if (!"BOUND".equals(eip.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "仅 BOUND 状态的 EIP 支持解绑: " + eip.getStatus());
        }

        cloudNetworkClient.unbindEip(eip.getCloudEipId());

        LocalDateTime now = LocalDateTime.now();
        if (eip.getBoundEcsId() != null) {
            CloudEcsInstance ecs = cloudEcsInstanceMapper.selectById(eip.getBoundEcsId());
            if (ecs != null) {
                ecs.setPublicIp(null);
                ecs.setUpdatedAt(now);
                cloudEcsInstanceMapper.updateById(ecs);
            }
        }

        eip.setStatus("UNBOUND");
        eip.setBoundEcsId(null);
        eip.setUpdatedAt(now);
        cloudEipMapper.updateById(eip);

        ecsCacheService.evictAllEcsLists();
        return toVO(eip, null, null, null);
    }

    public void releaseEip(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEip eip = requireAccessibleEip(currentUser, id);

        if ("BOUND".equals(eip.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "EIP 正在绑定中，请先解绑后再释放");
        }

        cloudNetworkClient.releaseEip(eip.getCloudEipId());
        eip.setStatus("RELEASED");
        eip.setUpdatedAt(LocalDateTime.now());
        cloudEipMapper.updateById(eip);
    }

    private CloudEip requireAccessibleEip(UserSession currentUser, Long id) {
        CloudEip eip = cloudEipMapper.selectById(id);
        if (eip == null || "RELEASED".equals(eip.getStatus()) || "DELETED".equals(eip.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "弹性公网 IP 不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(eip.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他用户的弹性公网 IP");
        }
        return eip;
    }

    private UserQuota resolveQuotaForUpdate(Long userId) {
        UserQuota quota = userQuotaMapper.selectByUserIdForUpdate(userId);
        if (quota == null) {
            quota = userQuotaMapper.selectOne(
                    new LambdaQueryWrapper<UserQuota>().eq(UserQuota::getUserId, userId)
            );
        }
        if (quota != null) {
            return quota;
        }
        UserQuota fallback = new UserQuota();
        fallback.setUserId(userId);
        fallback.setMaxEipCount(2);
        return fallback;
    }

    private Map<Long, String> resolveUsernames(List<CloudEip> eips) {
        if (eips == null || eips.isEmpty()) {
            return Map.of();
        }
        List<Long> userIds = eips.stream().map(CloudEip::getUserId).distinct().toList();
        List<SysUser> users = sysUserMapper.selectByIds(userIds);
        if (users == null) {
            return Map.of();
        }
        return users.stream().collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a));
    }

    private Map<Long, CloudEcsInstance> resolveEcsMap(List<CloudEip> eips) {
        if (eips == null || eips.isEmpty()) {
            return Map.of();
        }
        List<Long> ecsIds = eips.stream()
                .map(CloudEip::getBoundEcsId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ecsIds.isEmpty()) {
            return Map.of();
        }
        List<CloudEcsInstance> list = cloudEcsInstanceMapper.selectByIds(ecsIds);
        if (list == null) {
            return Map.of();
        }
        return list.stream().collect(Collectors.toMap(CloudEcsInstance::getId, e -> e, (a, b) -> a));
    }

    private EipVO toVO(CloudEip entity, String ownerUsername, String boundEcsName, String boundPrivateIp) {
        return EipVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .ownerUsername(ownerUsername)
                .cloudEipId(entity.getCloudEipId())
                .publicIp(entity.getPublicIp())
                .bandwidthMbps(entity.getBandwidthMbps())
                .chargeMode(entity.getChargeMode())
                .status(entity.getStatus())
                .boundEcsId(entity.getBoundEcsId())
                .boundEcsName(boundEcsName)
                .boundPrivateIp(boundPrivateIp)
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }
}
