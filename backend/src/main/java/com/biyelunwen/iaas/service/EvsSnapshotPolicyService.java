package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.biyelunwen.iaas.cloud.CloudEvsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.dto.EvsSnapshotPolicyUpsertRequest;
import com.biyelunwen.iaas.entity.CloudEvsSnapshot;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.CloudSnapshotPolicy;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudEvsSnapshotMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.CloudSnapshotPolicyMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.EvsSnapshotPolicyVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Manages automated EVS snapshot policies, hourly scheduling, and oldest-snapshot retention rotation.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvsSnapshotPolicyService {

    private static final Set<String> VALID_FREQUENCIES = Set.of("DAILY", "WEEKLY");
    private static final Set<String> SNAPSHOTABLE_VOLUME_STATUSES = Set.of("AVAILABLE", "IN_USE");
    private static final DateTimeFormatter SNAPSHOT_SUFFIX_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmm");

    private final CloudSnapshotPolicyMapper cloudSnapshotPolicyMapper;
    private final CloudEvsVolumeMapper cloudEvsVolumeMapper;
    private final CloudEvsSnapshotMapper cloudEvsSnapshotMapper;
    private final SysUserMapper sysUserMapper;
    private final CloudEvsClient cloudEvsClient;

    public List<EvsSnapshotPolicyVO> listPolicies() {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<CloudSnapshotPolicy> wrapper = new LambdaQueryWrapper<>();
        if (!isAdmin) {
            wrapper.eq(CloudSnapshotPolicy::getUserId, currentUser.getUserId());
        }
        wrapper.orderByDesc(CloudSnapshotPolicy::getUpdatedAt, CloudSnapshotPolicy::getId);

        List<CloudSnapshotPolicy> policies = cloudSnapshotPolicyMapper.selectList(wrapper);
        if (policies == null || policies.isEmpty()) {
            return List.of();
        }
        return enrichPolicies(policies);
    }

    public EvsSnapshotPolicyVO upsertPolicy(Long volumeId, EvsSnapshotPolicyUpsertRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEvsVolume volume = requireAccessibleVolume(currentUser, volumeId);

        String frequency = normalizeFrequency(request.getFrequency());
        Integer dayOfWeek = null;
        if ("WEEKLY".equals(frequency)) {
            if (request.getDayOfWeek() == null || request.getDayOfWeek() < 1 || request.getDayOfWeek() > 7) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "每周策略必须指定 dayOfWeek (1~7)");
            }
            dayOfWeek = request.getDayOfWeek();
        }

        LocalDateTime now = LocalDateTime.now();
        CloudSnapshotPolicy policy = cloudSnapshotPolicyMapper.selectOne(
                new LambdaQueryWrapper<CloudSnapshotPolicy>().eq(CloudSnapshotPolicy::getVolumeId, volume.getId())
        );
        boolean creating = policy == null;
        if (creating) {
            policy = new CloudSnapshotPolicy();
            policy.setUserId(volume.getUserId());
            policy.setVolumeId(volume.getId());
            policy.setCreatedAt(now);
        }
        policy.setPolicyName(request.getPolicyName().trim());
        policy.setFrequency(frequency);
        policy.setDayOfWeek(dayOfWeek);
        policy.setRunHour(request.getRunHour());
        policy.setMaxRetainCount(request.getMaxRetainCount());
        policy.setEnabled(request.getEnabled() == null ? Boolean.TRUE : request.getEnabled());
        policy.setUpdatedAt(now);

        if (creating) {
            cloudSnapshotPolicyMapper.insert(policy);
        } else {
            cloudSnapshotPolicyMapper.updateById(policy);
        }
        return enrichPolicies(List.of(policy)).get(0);
    }

    public EvsSnapshotPolicyVO togglePolicy(Long policyId, boolean enabled) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudSnapshotPolicy policy = requireAccessiblePolicy(currentUser, policyId);
        policy.setEnabled(enabled);
        policy.setUpdatedAt(LocalDateTime.now());
        cloudSnapshotPolicyMapper.updateById(policy);
        return enrichPolicies(List.of(policy)).get(0);
    }

    public void deletePolicy(Long policyId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudSnapshotPolicy policy = requireAccessiblePolicy(currentUser, policyId);
        cloudSnapshotPolicyMapper.deleteById(policy.getId());
    }

    public EvsSnapshotPolicyVO runPolicyNow(Long policyId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudSnapshotPolicy policy = requireAccessiblePolicy(currentUser, policyId);
        return executePolicy(policy, true);
    }

    @Scheduled(cron = "0 0 * * * ?")
    public void runScheduledPolicies() {
        int executed = executeDuePolicies(LocalDateTime.now());
        if (executed > 0) {
            log.info("Automated EVS snapshot scheduler executed {} policies", executed);
        }
    }

    public int executeDuePolicies(LocalDateTime now) {
        List<CloudSnapshotPolicy> enabledPolicies = cloudSnapshotPolicyMapper.selectList(
                new LambdaQueryWrapper<CloudSnapshotPolicy>().eq(CloudSnapshotPolicy::getEnabled, true)
        );
        if (enabledPolicies == null || enabledPolicies.isEmpty()) {
            return 0;
        }
        int executed = 0;
        for (CloudSnapshotPolicy policy : enabledPolicies) {
            if (!matchesSchedule(policy, now)) {
                continue;
            }
            executed++;
            try {
                executePolicy(policy, false);
            } catch (Exception ex) {
                log.warn("Scheduled snapshot policy execution failed for policyId={}: {}",
                        policy.getId(), ex.getMessage());
            }
        }
        return executed;
    }

    EvsSnapshotPolicyVO executePolicy(CloudSnapshotPolicy policy, boolean throwOnError) {
        LocalDateTime now = LocalDateTime.now();
        CloudEvsVolume volume = cloudEvsVolumeMapper.selectById(policy.getVolumeId());
        if (volume == null || "DELETED".equalsIgnoreCase(volume.getStatus())) {
            String msg = "目标云硬盘不存在或已删除，无法执行自动快照策略";
            recordFailure(policy, now, msg);
            if (throwOnError) {
                throw new BusinessException(ErrorCode.NOT_FOUND, msg);
            }
            return enrichPolicies(List.of(policy)).get(0);
        }
        if (!SNAPSHOTABLE_VOLUME_STATUSES.contains(volume.getStatus())) {
            String msg = "云硬盘当前状态为 " + volume.getStatus() + "，仅 AVAILABLE 或 IN_USE 状态支持创建快照";
            recordFailure(policy, now, msg);
            if (throwOnError) {
                throw new BusinessException(ErrorCode.CONFLICT, msg);
            }
            return enrichPolicies(List.of(policy)).get(0);
        }

        String snapName = buildAutoSnapshotName(volume.getVolumeName(), now);
        boolean force = "IN_USE".equalsIgnoreCase(volume.getStatus());
        try {
            String cloudSnapshotId = cloudEvsClient.createSnapshot(
                    volume.getCloudVolumeId(),
                    snapName,
                    "Automated policy [" + policy.getPolicyName() + "]",
                    force
            );

            CloudEvsSnapshot snapshot = new CloudEvsSnapshot();
            snapshot.setUserId(volume.getUserId());
            snapshot.setVolumeId(volume.getId());
            snapshot.setCloudSnapshotId(cloudSnapshotId);
            snapshot.setName(snapName);
            snapshot.setDescription("自动策略 [" + policy.getPolicyName() + "] 创建");
            snapshot.setSizeGb(volume.getSizeGb() != null ? volume.getSizeGb() : 0);
            snapshot.setStatus("AVAILABLE");
            snapshot.setCreatedAt(now);
            snapshot.setUpdatedAt(now);
            cloudEvsSnapshotMapper.insert(snapshot);

            int rotatedCount = rotateOldSnapshots(volume.getId(), policy.getMaxRetainCount());
            String summary = rotatedCount > 0
                    ? String.format("已创建自动快照 %s，并按上限(%d)轮转清理 %d 个旧快照",
                    snapName, policy.getMaxRetainCount(), rotatedCount)
                    : String.format("已创建自动快照 %s（当前保留未超上限 %d）",
                    snapName, policy.getMaxRetainCount());

            policy.setLastRunAt(now);
            policy.setLastRunStatus("SUCCESS");
            policy.setLastRunMessage(truncateMessage(summary));
            policy.setUpdatedAt(now);
            cloudSnapshotPolicyMapper.updateById(policy);
            return enrichPolicies(List.of(policy)).get(0);
        } catch (RuntimeException ex) {
            recordFailure(policy, now, "执行自动快照失败: " + ex.getMessage());
            if (throwOnError) {
                throw ex;
            }
            return enrichPolicies(List.of(policy)).get(0);
        }
    }

    private int rotateOldSnapshots(Long volumeId, Integer maxRetain) {
        int keep = maxRetain == null || maxRetain < 1 ? 1 : maxRetain;
        List<CloudEvsSnapshot> snapshots = cloudEvsSnapshotMapper.selectList(
                new QueryWrapper<CloudEvsSnapshot>()
                        .eq("volume_id", volumeId)
                        .orderByDesc("created_at")
                        .orderByDesc("id")
        );
        if (snapshots == null || snapshots.size() <= keep) {
            return 0;
        }
        int deleted = 0;
        for (int i = keep; i < snapshots.size(); i++) {
            CloudEvsSnapshot oldSnap = snapshots.get(i);
            try {
                cloudEvsClient.deleteSnapshot(oldSnap.getCloudSnapshotId());
                cloudEvsSnapshotMapper.deleteById(oldSnap.getId());
                deleted++;
            } catch (Exception ex) {
                log.warn("Failed to rotate excess snapshot id={}, cloudId={}: {}",
                        oldSnap.getId(), oldSnap.getCloudSnapshotId(), ex.getMessage());
            }
        }
        return deleted;
    }

    private void recordFailure(CloudSnapshotPolicy policy, LocalDateTime now, String message) {
        policy.setLastRunAt(now);
        policy.setLastRunStatus("FAILED");
        policy.setLastRunMessage(truncateMessage(message));
        policy.setUpdatedAt(now);
        cloudSnapshotPolicyMapper.updateById(policy);
    }

    private boolean matchesSchedule(CloudSnapshotPolicy policy, LocalDateTime now) {
        if (!Boolean.TRUE.equals(policy.getEnabled())) {
            return false;
        }
        if (!Objects.equals(policy.getRunHour(), now.getHour())) {
            return false;
        }
        if ("WEEKLY".equalsIgnoreCase(policy.getFrequency())) {
            if (!Objects.equals(policy.getDayOfWeek(), now.getDayOfWeek().getValue())) {
                return false;
            }
        }
        LocalDateTime currentHourStart = now.truncatedTo(ChronoUnit.HOURS);
        return policy.getLastRunAt() == null || policy.getLastRunAt().isBefore(currentHourStart);
    }

    private String normalizeFrequency(String raw) {
        String normalized = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!VALID_FREQUENCIES.contains(normalized)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "仅支持 DAILY 或 WEEKLY 频率");
        }
        return normalized;
    }

    private String buildAutoSnapshotName(String volumeName, LocalDateTime now) {
        String base = StringUtils.hasText(volumeName)
                ? volumeName.trim().replaceAll("[^a-zA-Z0-9_-]", "-")
                : "evs";
        if (base.isEmpty()) {
            base = "evs";
        }
        String suffix = "-" + now.format(SNAPSHOT_SUFFIX_FMT);
        String prefix = "auto-";
        int maxBase = Math.max(1, 64 - prefix.length() - suffix.length());
        if (base.length() > maxBase) {
            base = base.substring(0, maxBase);
        }
        return prefix + base + suffix;
    }

    private String truncateMessage(String msg) {
        if (msg == null) {
            return null;
        }
        return msg.length() <= 255 ? msg : msg.substring(0, 255);
    }

    private CloudEvsVolume requireAccessibleVolume(UserSession currentUser, Long volumeId) {
        CloudEvsVolume volume = cloudEvsVolumeMapper.selectById(volumeId);
        if (volume == null || "DELETED".equalsIgnoreCase(volume.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "云硬盘不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(volume.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他用户的云硬盘快照策略");
        }
        return volume;
    }

    private CloudSnapshotPolicy requireAccessiblePolicy(UserSession currentUser, Long policyId) {
        CloudSnapshotPolicy policy = cloudSnapshotPolicyMapper.selectById(policyId);
        if (policy == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "自动快照策略不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(policy.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他用户的自动快照策略");
        }
        return policy;
    }

    private List<EvsSnapshotPolicyVO> enrichPolicies(List<CloudSnapshotPolicy> policies) {
        Set<Long> volumeIds = policies.stream()
                .map(CloudSnapshotPolicy::getVolumeId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Set<Long> userIds = policies.stream()
                .map(CloudSnapshotPolicy::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<Long, CloudEvsVolume> volumeMap = volumeIds.isEmpty()
                ? Map.of()
                : safeList(cloudEvsVolumeMapper.selectBatchIds(volumeIds)).stream()
                        .collect(Collectors.toMap(CloudEvsVolume::getId, v -> v, (a, b) -> a));

        Map<Long, String> usernameMap = userIds.isEmpty() || sysUserMapper == null
                ? Map.of()
                : safeList(sysUserMapper.selectBatchIds(userIds)).stream()
                        .collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a));

        return policies.stream().map(policy -> {
            CloudEvsVolume volume = volumeMap.get(policy.getVolumeId());
            Long snapCount = 0L;
            if (cloudEvsSnapshotMapper != null && policy.getVolumeId() != null) {
                Long c = cloudEvsSnapshotMapper.selectCount(
                        new QueryWrapper<CloudEvsSnapshot>().eq("volume_id", policy.getVolumeId())
                );
                snapCount = c == null ? 0L : c;
            }
            return EvsSnapshotPolicyVO.builder()
                    .id(policy.getId())
                    .userId(policy.getUserId())
                    .ownerUsername(usernameMap.getOrDefault(policy.getUserId(), "--"))
                    .volumeId(policy.getVolumeId())
                    .volumeName(volume != null ? volume.getVolumeName() : ("EVS #" + policy.getVolumeId()))
                    .volumeStatus(volume != null ? volume.getStatus() : "UNKNOWN")
                    .volumeSizeGb(volume != null ? volume.getSizeGb() : null)
                    .currentSnapshotCount(snapCount)
                    .policyName(policy.getPolicyName())
                    .frequency(policy.getFrequency())
                    .dayOfWeek(policy.getDayOfWeek())
                    .runHour(policy.getRunHour())
                    .maxRetainCount(policy.getMaxRetainCount())
                    .enabled(Boolean.TRUE.equals(policy.getEnabled()))
                    .lastRunAt(policy.getLastRunAt())
                    .lastRunStatus(policy.getLastRunStatus())
                    .lastRunMessage(policy.getLastRunMessage())
                    .createdAt(policy.getCreatedAt())
                    .updatedAt(policy.getUpdatedAt())
                    .build();
        }).toList();
    }

    private <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }
}
