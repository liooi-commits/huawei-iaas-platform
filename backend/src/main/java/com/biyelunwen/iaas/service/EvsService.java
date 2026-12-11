package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.cloud.CloudEvsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.EvsAttachRequest;
import com.biyelunwen.iaas.dto.EvsCreateRequest;
import com.biyelunwen.iaas.dto.EvsResizeRequest;
import com.biyelunwen.iaas.dto.EvsSnapshotCreateRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEvsSnapshot;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEvsSnapshotMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.EvsResizeResponseVO;
import com.biyelunwen.iaas.vo.EvsSnapshotVO;
import com.biyelunwen.iaas.vo.EvsVolumeVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
public class EvsService {

    private static final Set<String> ATTACHABLE_ECS_STATUSES = Set.of("RUNNING", "STOPPED");
    private static final Set<String> MUTABLE_VOLUME_STATUSES = Set.of("AVAILABLE", "IN_USE");
    private static final Set<String> SNAPSHOT_TRANSITIONING_STATUSES = Set.of("CREATING", "ROLLING_BACK");

    private final CloudEvsVolumeMapper cloudEvsVolumeMapper;
    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final UserQuotaMapper userQuotaMapper;
    private final SysUserMapper sysUserMapper;
    private final CloudEvsClient cloudEvsClient;
    private final CloudProperties cloudProperties;
    private final CloudEvsSnapshotMapper cloudEvsSnapshotMapper;

    private final ConcurrentHashMap<Long, Object> userQuotaLocks = new ConcurrentHashMap<>();

    public EvsService(CloudEvsVolumeMapper cloudEvsVolumeMapper,
                      CloudEcsInstanceMapper cloudEcsInstanceMapper,
                      UserQuotaMapper userQuotaMapper,
                      SysUserMapper sysUserMapper,
                      CloudEvsClient cloudEvsClient,
                      CloudProperties cloudProperties) {
        this(cloudEvsVolumeMapper, cloudEcsInstanceMapper, userQuotaMapper, sysUserMapper,
                cloudEvsClient, cloudProperties, null);
    }

    @Autowired
    public EvsService(CloudEvsVolumeMapper cloudEvsVolumeMapper,
                      CloudEcsInstanceMapper cloudEcsInstanceMapper,
                      UserQuotaMapper userQuotaMapper,
                      SysUserMapper sysUserMapper,
                      CloudEvsClient cloudEvsClient,
                      CloudProperties cloudProperties,
                      @Autowired(required = false) CloudEvsSnapshotMapper cloudEvsSnapshotMapper) {
        this.cloudEvsVolumeMapper = cloudEvsVolumeMapper;
        this.cloudEcsInstanceMapper = cloudEcsInstanceMapper;
        this.userQuotaMapper = userQuotaMapper;
        this.sysUserMapper = sysUserMapper;
        this.cloudEvsClient = cloudEvsClient;
        this.cloudProperties = cloudProperties;
        this.cloudEvsSnapshotMapper = cloudEvsSnapshotMapper;
    }

    public PageResult<EvsVolumeVO> listVolumes(long page,
                                               long size,
                                               String keyword,
                                               String status,
                                               Long ownerUserId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());
        Long effectiveOwnerId = isAdmin ? ownerUserId : currentUser.getUserId();

        LambdaQueryWrapper<CloudEvsVolume> wrapper = new LambdaQueryWrapper<>();
        wrapper.ne(CloudEvsVolume::getStatus, "DELETED");
        if (effectiveOwnerId != null) {
            wrapper.eq(CloudEvsVolume::getUserId, effectiveOwnerId);
        }
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            wrapper.and(w -> w.like(CloudEvsVolume::getVolumeName, trimmed)
                    .or().like(CloudEvsVolume::getCloudVolumeId, trimmed));
        }
        if (StringUtils.hasText(status)) {
            wrapper.eq(CloudEvsVolume::getStatus, status.trim().toUpperCase());
        }
        wrapper.orderByDesc(CloudEvsVolume::getCreatedAt, CloudEvsVolume::getId);

        Page<CloudEvsVolume> dbPage = cloudEvsVolumeMapper.selectPage(new Page<>(page, size), wrapper);
        List<CloudEvsVolume> volumes = dbPage.getRecords();
        Map<Long, String> usernameMap = resolveUsernames(volumes);
        Map<Long, String> ecsNameMap = resolveEcsNames(volumes);

        List<EvsVolumeVO> records = volumes.stream()
                .map(vol -> toVO(vol, usernameMap.get(vol.getUserId()),
                        vol.getAttachedEcsId() != null ? ecsNameMap.get(vol.getAttachedEcsId()) : null))
                .toList();

        return new PageResult<>(records, dbPage.getTotal(), dbPage.getCurrent(), dbPage.getSize());
    }

    public EvsVolumeVO createVolume(EvsCreateRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        Long userId = currentUser.getUserId();
        Object lock = userQuotaLocks.computeIfAbsent(userId, k -> new Object());

        synchronized (lock) {
            UserQuota quota = resolveQuotaOrDefault(userId);
            enforceEvsQuota(userId, quota, request.getSizeGb());

            String az = StringUtils.hasText(request.getAvailabilityZone())
                    ? request.getAvailabilityZone().trim()
                    : cloudProperties.getHuaweicloud().getRegion() + "a";
            String volumeType = request.getVolumeType().trim().toUpperCase();
            String volumeName = request.getName().trim();

            String cloudVolumeId = cloudEvsClient.createVolume(
                    new CloudEvsClient.EvsCreateSpec(volumeName, volumeType, request.getSizeGb(), az)
            );

            LocalDateTime now = LocalDateTime.now();
            CloudEvsVolume volume = new CloudEvsVolume();
            volume.setUserId(userId);
            volume.setCloudVolumeId(cloudVolumeId);
            volume.setVolumeName(volumeName);
            volume.setVolumeType(volumeType);
            volume.setSizeGb(request.getSizeGb());
            volume.setAvailabilityZone(az);
            volume.setStatus("AVAILABLE");
            volume.setCreatedAt(now);
            volume.setUpdatedAt(now);
            cloudEvsVolumeMapper.insert(volume);

            return toVO(volume, currentUser.getUsername(), null);
        }
    }

    public EvsVolumeVO attachVolume(Long id, EvsAttachRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEvsVolume volume = requireAccessibleVolume(currentUser, id);

        if (!"AVAILABLE".equals(volume.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "仅 AVAILABLE 状态的云硬盘允许挂载: " + volume.getStatus());
        }

        CloudEcsInstance ecs = cloudEcsInstanceMapper.selectById(request.getEcsId());
        if (ecs == null || "DELETED".equals(ecs.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "目标云主机不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(ecs.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权挂载到其他用户的云主机");
        }
        if (!ATTACHABLE_ECS_STATUSES.contains(ecs.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "目标云主机当前状态不支持挂载磁盘: " + ecs.getStatus());
        }

        String deviceName = StringUtils.hasText(request.getDeviceName())
                ? request.getDeviceName().trim()
                : "/dev/vdb";

        cloudEvsClient.attachVolume(volume.getCloudVolumeId(), ecs.getCloudInstanceId(), deviceName);

        volume.setStatus("IN_USE");
        volume.setAttachedEcsId(ecs.getId());
        volume.setDeviceName(deviceName);
        volume.setUpdatedAt(LocalDateTime.now());
        cloudEvsVolumeMapper.updateById(volume);

        return toVO(volume, null, ecs.getInstanceName());
    }

    public EvsVolumeVO detachVolume(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEvsVolume volume = requireAccessibleVolume(currentUser, id);

        if (!"IN_USE".equals(volume.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "仅 IN_USE 状态的云硬盘支持卸载: " + volume.getStatus());
        }

        String cloudServerId = null;
        if (volume.getAttachedEcsId() != null) {
            CloudEcsInstance ecs = cloudEcsInstanceMapper.selectById(volume.getAttachedEcsId());
            if (ecs != null) {
                cloudServerId = ecs.getCloudInstanceId();
            }
        }

        cloudEvsClient.detachVolume(volume.getCloudVolumeId(), cloudServerId);

        volume.setStatus("AVAILABLE");
        volume.setAttachedEcsId(null);
        volume.setDeviceName(null);
        volume.setUpdatedAt(LocalDateTime.now());
        cloudEvsVolumeMapper.updateById(volume);

        return toVO(volume, null, null);
    }

    public void deleteVolume(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEvsVolume volume = requireAccessibleVolume(currentUser, id);

        if ("IN_USE".equals(volume.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "云硬盘正在挂载使用中，请先卸载后再删除");
        }
        if ("RESIZING".equals(volume.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "云硬盘正在扩容中，请稍后再试");
        }
        if (cloudEvsSnapshotMapper != null) {
            Long snapshotCount = cloudEvsSnapshotMapper.selectCount(
                    new QueryWrapper<CloudEvsSnapshot>().eq("volume_id", id)
            );
            if (snapshotCount != null && snapshotCount > 0) {
                throw new BusinessException(ErrorCode.CONFLICT, "该云硬盘仍存在关联快照，请先删除关联快照后再删除云硬盘");
            }
        }

        cloudEvsClient.deleteVolume(volume.getCloudVolumeId());
        volume.setStatus("DELETED");
        volume.setUpdatedAt(LocalDateTime.now());
        cloudEvsVolumeMapper.updateById(volume);
    }

    public EvsResizeResponseVO resizeVolume(Long id, EvsResizeRequest request) {
        if (request == null || request.getNewSizeGb() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "目标容量不能为空");
        }
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEvsVolume preCheck = requireAccessibleVolume(currentUser, id);
        Object lock = userQuotaLocks.computeIfAbsent(preCheck.getUserId(), k -> new Object());

        synchronized (lock) {
            CloudEvsVolume volume = requireAccessibleVolume(currentUser, id);
            if (!MUTABLE_VOLUME_STATUSES.contains(volume.getStatus())) {
                throw new BusinessException(ErrorCode.CONFLICT,
                        "仅 AVAILABLE 或 IN_USE 状态的云硬盘支持扩容: " + volume.getStatus());
            }
            int previousSizeGb = volume.getSizeGb() != null ? volume.getSizeGb() : 0;
            int newSizeGb = request.getNewSizeGb();
            if (newSizeGb <= previousSizeGb) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "目标容量必须大于当前容量（当前 " + previousSizeGb + " GB，目标 " + newSizeGb + " GB）");
            }
            int deltaGb = newSizeGb - previousSizeGb;
            UserQuota quota = resolveQuotaOrDefault(volume.getUserId());
            enforceEvsDeltaQuota(volume.getUserId(), quota, deltaGb);

            String previousStatus = volume.getStatus();
            volume.setStatus("RESIZING");
            volume.setUpdatedAt(LocalDateTime.now());
            cloudEvsVolumeMapper.updateById(volume);

            try {
                cloudEvsClient.resizeVolume(volume.getCloudVolumeId(), newSizeGb);
                volume.setSizeGb(newSizeGb);
                volume.setStatus(previousStatus);
                volume.setUpdatedAt(LocalDateTime.now());
                cloudEvsVolumeMapper.updateById(volume);
            } catch (RuntimeException ex) {
                volume.setSizeGb(previousSizeGb);
                volume.setStatus(previousStatus);
                volume.setUpdatedAt(LocalDateTime.now());
                cloudEvsVolumeMapper.updateById(volume);
                throw ex;
            }

            boolean onlineExpanded = "IN_USE".equals(previousStatus);
            String device = StringUtils.hasText(volume.getDeviceName()) ? volume.getDeviceName().trim() : "/dev/vdb";
            String hint = onlineExpanded
                    ? "磁盘底层扩容已完成（在线扩容）。请登录云主机执行分区及文件系统扩展命令（如 growpart "
                            + device + " 1 && resize2fs " + device + "1 或 xfs_growfs <挂载点>）以识别新增容量。"
                    : null;

            return EvsResizeResponseVO.builder()
                    .volumeId(volume.getId())
                    .volumeName(volume.getVolumeName())
                    .previousSizeGb(previousSizeGb)
                    .newSizeGb(newSizeGb)
                    .status(volume.getStatus())
                    .onlineExpanded(onlineExpanded)
                    .osResizeHint(hint)
                    .build();
        }
    }

    public List<EvsSnapshotVO> listSnapshots(Long volumeId) {
        if (cloudEvsSnapshotMapper == null) {
            return List.of();
        }
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        if (volumeId != null) {
            requireAccessibleVolume(currentUser, volumeId);
        }

        QueryWrapper<CloudEvsSnapshot> wrapper = new QueryWrapper<>();
        if (!isAdmin) {
            wrapper.eq("user_id", currentUser.getUserId());
        }
        if (volumeId != null) {
            wrapper.eq("volume_id", volumeId);
        }
        wrapper.orderByDesc("created_at").orderByDesc("id");

        List<CloudEvsSnapshot> snapshots = cloudEvsSnapshotMapper.selectList(wrapper);
        if (snapshots == null || snapshots.isEmpty()) {
            return List.of();
        }
        Map<Long, String> usernameMap = resolveSnapshotUsernames(snapshots);
        Map<Long, CloudEvsVolume> volumeMap = resolveSnapshotVolumes(snapshots);
        return snapshots.stream()
                .map(snap -> toSnapshotVO(snap, usernameMap.get(snap.getUserId()), volumeMap.get(snap.getVolumeId())))
                .toList();
    }

    public EvsSnapshotVO createSnapshot(Long volumeId, EvsSnapshotCreateRequest request) {
        if (cloudEvsSnapshotMapper == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "快照仓储未初始化");
        }
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEvsVolume volume = requireAccessibleVolume(currentUser, volumeId);

        if (!MUTABLE_VOLUME_STATUSES.contains(volume.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "仅 AVAILABLE 或 IN_USE 状态的云硬盘支持创建快照: " + volume.getStatus());
        }

        String snapName = request.getName().trim();
        String desc = StringUtils.hasText(request.getDescription()) ? request.getDescription().trim() : null;
        boolean force = "IN_USE".equals(volume.getStatus());

        String cloudSnapshotId = cloudEvsClient.createSnapshot(
                volume.getCloudVolumeId(), snapName, desc, force
        );

        LocalDateTime now = LocalDateTime.now();
        CloudEvsSnapshot snapshot = new CloudEvsSnapshot();
        snapshot.setUserId(volume.getUserId());
        snapshot.setVolumeId(volume.getId());
        snapshot.setCloudSnapshotId(cloudSnapshotId);
        snapshot.setName(snapName);
        snapshot.setDescription(desc);
        snapshot.setSizeGb(volume.getSizeGb() != null ? volume.getSizeGb() : 0);
        snapshot.setStatus("AVAILABLE");
        snapshot.setCreatedAt(now);
        snapshot.setUpdatedAt(now);
        cloudEvsSnapshotMapper.insert(snapshot);

        return toSnapshotVO(snapshot, currentUser.getUsername(), volume);
    }

    public EvsSnapshotVO rollbackSnapshot(Long snapshotId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEvsSnapshot snapshot = requireAccessibleSnapshot(currentUser, snapshotId);

        if (!"AVAILABLE".equalsIgnoreCase(snapshot.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "当前快照状态不允许回滚: " + snapshot.getStatus());
        }

        CloudEvsVolume volume = cloudEvsVolumeMapper.selectById(snapshot.getVolumeId());
        if (volume == null || "DELETED".equals(volume.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "快照关联的云硬盘不存在");
        }
        if ("IN_USE".equals(volume.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "云硬盘当前处于挂载状态，华为云快照回滚要求先卸载云硬盘后再执行");
        }
        if (!"AVAILABLE".equals(volume.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "仅 AVAILABLE 状态的云硬盘允许执行快照回滚: " + volume.getStatus());
        }

        cloudEvsClient.rollbackSnapshot(snapshot.getCloudSnapshotId(), volume.getCloudVolumeId());
        snapshot.setUpdatedAt(LocalDateTime.now());
        cloudEvsSnapshotMapper.updateById(snapshot);

        return toSnapshotVO(snapshot, currentUser.getUsername(), volume);
    }

    public void deleteSnapshot(Long snapshotId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudEvsSnapshot snapshot = requireAccessibleSnapshot(currentUser, snapshotId);

        if (SNAPSHOT_TRANSITIONING_STATUSES.contains(snapshot.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "快照正处于变更中，暂不可删除: " + snapshot.getStatus());
        }

        cloudEvsClient.deleteSnapshot(snapshot.getCloudSnapshotId());
        cloudEvsSnapshotMapper.deleteById(snapshot.getId());
    }

    private CloudEvsSnapshot requireAccessibleSnapshot(UserSession currentUser, Long snapshotId) {
        if (cloudEvsSnapshotMapper == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "快照仓储未初始化");
        }
        CloudEvsSnapshot snapshot = cloudEvsSnapshotMapper.selectById(snapshotId);
        if (snapshot == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "云硬盘快照不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(snapshot.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他用户的云硬盘快照");
        }
        return snapshot;
    }

    private CloudEvsVolume requireAccessibleVolume(UserSession currentUser, Long id) {
        CloudEvsVolume volume = cloudEvsVolumeMapper.selectById(id);
        if (volume == null || "DELETED".equals(volume.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "云硬盘不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(volume.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他用户的云硬盘");
        }
        return volume;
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
        fallback.setMaxEvsCount(5);
        fallback.setMaxEvsGb(200);
        return fallback;
    }

    private void enforceEvsQuota(Long userId, UserQuota quota, int reqSizeGb) {
        List<CloudEvsVolume> active = cloudEvsVolumeMapper.selectList(
                new LambdaQueryWrapper<CloudEvsVolume>()
                        .eq(CloudEvsVolume::getUserId, userId)
                        .notIn(CloudEvsVolume::getStatus, "DELETING", "DELETED")
        );
        int usedCount = active != null ? active.size() : 0;
        int usedGb = active != null ? active.stream().mapToInt(v -> v.getSizeGb() != null ? v.getSizeGb() : 0).sum() : 0;

        if (quota.getMaxEvsCount() != null && usedCount + 1 > quota.getMaxEvsCount()) {
            throw new BusinessException(ErrorCode.QUOTA_EXCEEDED,
                    "云硬盘数量超出配额上限(" + usedCount + "/" + quota.getMaxEvsCount() + ")");
        }
        if (usedGb + reqSizeGb > quota.getMaxEvsGb()) {
            throw new BusinessException(ErrorCode.QUOTA_EXCEEDED,
                    "云硬盘总容量超出配额上限(已用 " + usedGb + "GB + 申请 " + reqSizeGb + "GB > 上限 " + quota.getMaxEvsGb() + "GB)");
        }
    }

    private void enforceEvsDeltaQuota(Long userId, UserQuota quota, int deltaGb) {
        List<CloudEvsVolume> active = cloudEvsVolumeMapper.selectList(
                new LambdaQueryWrapper<CloudEvsVolume>()
                        .eq(CloudEvsVolume::getUserId, userId)
                        .notIn(CloudEvsVolume::getStatus, "DELETING", "DELETED")
        );
        int usedGb = active != null ? active.stream().mapToInt(v -> v.getSizeGb() != null ? v.getSizeGb() : 0).sum() : 0;
        if (usedGb + deltaGb > quota.getMaxEvsGb()) {
            throw new BusinessException(ErrorCode.QUOTA_EXCEEDED,
                    "云硬盘扩容后总容量超出配额上限(已用 " + usedGb + "GB + 增量 " + deltaGb + "GB > 上限 " + quota.getMaxEvsGb() + "GB)");
        }
    }

    private Map<Long, String> resolveSnapshotUsernames(List<CloudEvsSnapshot> snapshots) {
        if (snapshots == null || snapshots.isEmpty() || sysUserMapper == null) {
            return Map.of();
        }
        List<Long> userIds = snapshots.stream().map(CloudEvsSnapshot::getUserId).filter(Objects::nonNull).distinct().toList();
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<SysUser> users = sysUserMapper.selectByIds(userIds);
        return users != null ? users.stream().collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a)) : Map.of();
    }

    private Map<Long, CloudEvsVolume> resolveSnapshotVolumes(List<CloudEvsSnapshot> snapshots) {
        if (snapshots == null || snapshots.isEmpty()) {
            return Map.of();
        }
        List<Long> volIds = snapshots.stream().map(CloudEvsSnapshot::getVolumeId).filter(Objects::nonNull).distinct().toList();
        if (volIds.isEmpty()) {
            return Map.of();
        }
        List<CloudEvsVolume> vols = cloudEvsVolumeMapper.selectByIds(volIds);
        return vols != null ? vols.stream().collect(Collectors.toMap(CloudEvsVolume::getId, v -> v, (a, b) -> a)) : Map.of();
    }

    private EvsSnapshotVO toSnapshotVO(CloudEvsSnapshot snapshot, String ownerUsername, CloudEvsVolume volume) {
        return EvsSnapshotVO.builder()
                .id(snapshot.getId())
                .userId(snapshot.getUserId())
                .ownerUsername(ownerUsername)
                .volumeId(snapshot.getVolumeId())
                .volumeName(volume != null ? volume.getVolumeName() : null)
                .volumeStatus(volume != null ? volume.getStatus() : null)
                .volumeSizeGb(volume != null ? volume.getSizeGb() : null)
                .cloudSnapshotId(snapshot.getCloudSnapshotId())
                .name(snapshot.getName())
                .description(snapshot.getDescription())
                .sizeGb(snapshot.getSizeGb())
                .status(snapshot.getStatus())
                .createdAt(snapshot.getCreatedAt())
                .updatedAt(snapshot.getUpdatedAt())
                .build();
    }

    private Map<Long, String> resolveUsernames(List<CloudEvsVolume> volumes) {
        if (volumes == null || volumes.isEmpty()) {
            return Map.of();
        }
        List<Long> userIds = volumes.stream().map(CloudEvsVolume::getUserId).distinct().toList();
        List<SysUser> users = sysUserMapper.selectByIds(userIds);
        if (users == null) {
            return Map.of();
        }
        return users.stream().collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a));
    }

    private Map<Long, String> resolveEcsNames(List<CloudEvsVolume> volumes) {
        if (volumes == null || volumes.isEmpty()) {
            return Map.of();
        }
        List<Long> ecsIds = volumes.stream()
                .map(CloudEvsVolume::getAttachedEcsId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ecsIds.isEmpty()) {
            return Map.of();
        }
        List<CloudEcsInstance> instances = cloudEcsInstanceMapper.selectByIds(ecsIds);
        if (instances == null) {
            return Map.of();
        }
        return instances.stream().collect(Collectors.toMap(CloudEcsInstance::getId, CloudEcsInstance::getInstanceName, (a, b) -> a));
    }

    private EvsVolumeVO toVO(CloudEvsVolume entity, String ownerUsername, String attachedEcsName) {
        return EvsVolumeVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .ownerUsername(ownerUsername)
                .cloudVolumeId(entity.getCloudVolumeId())
                .volumeName(entity.getVolumeName())
                .volumeType(entity.getVolumeType())
                .sizeGb(entity.getSizeGb())
                .availabilityZone(entity.getAvailabilityZone())
                .status(entity.getStatus())
                .attachedEcsId(entity.getAttachedEcsId())
                .attachedEcsName(attachedEcsName)
                .deviceName(entity.getDeviceName())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }
}
