package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.CloudEvsClient;
import com.biyelunwen.iaas.cloud.CloudKeyPairClient;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.cloud.CloudObsClient;
import com.biyelunwen.iaas.cloud.PaginationGuard;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.CloudResourceSyncRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.CloudKeyPair;
import com.biyelunwen.iaas.entity.CloudObsBucket;
import com.biyelunwen.iaas.entity.CloudSecurityGroup;
import com.biyelunwen.iaas.entity.CloudSubnet;
import com.biyelunwen.iaas.entity.CloudVpc;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.CloudKeyPairMapper;
import com.biyelunwen.iaas.mapper.CloudObsBucketMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupMapper;
import com.biyelunwen.iaas.mapper.CloudSubnetMapper;
import com.biyelunwen.iaas.mapper.CloudVpcMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.EcsTagUtils;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.biyelunwen.iaas.vo.CloudResourceSyncVO;
import com.biyelunwen.iaas.vo.CloudResourceSyncVO.ResourceSyncDetailVO;
import com.biyelunwen.iaas.vo.CloudSyncTaskVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Service
public class CloudResourceSyncService {

    public static final String SYNC_LOCK_KEY = "iaas:cloud:sync:lock";
    public static final String SYNC_ACTIVE_TASK_KEY = "iaas:cloud:sync:active_task";
    public static final String SYNC_TASK_KEY_PREFIX = "iaas:cloud:sync:task:";

    private static final List<String> CANONICAL_ORDER = List.of(
            "KEYPAIR", "VPC", "SUBNET", "SECURITY_GROUP", "ECS", "EVS", "EIP", "OBS"
    );

    private static final List<List<String>> WAVES = List.of(
            List.of("KEYPAIR", "VPC", "OBS"),
            List.of("SUBNET", "SECURITY_GROUP"),
            List.of("ECS"),
            List.of("EVS", "EIP")
    );

    private static final DefaultRedisScript<Long> UNLOCK_REDIS_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class
    );

    private final CloudProperties cloudProperties;
    private final CloudKeyPairClient cloudKeyPairClient;
    private final CloudNetworkClient cloudNetworkClient;
    private final CloudEcsClient cloudEcsClient;
    private final CloudEvsClient cloudEvsClient;
    private final CloudObsClient cloudObsClient;
    private final CloudKeyPairMapper cloudKeyPairMapper;
    private final CloudVpcMapper cloudVpcMapper;
    private final CloudSubnetMapper cloudSubnetMapper;
    private final CloudSecurityGroupMapper cloudSecurityGroupMapper;
    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final CloudEvsVolumeMapper cloudEvsVolumeMapper;
    private final CloudEipMapper cloudEipMapper;
    private final CloudObsBucketMapper cloudObsBucketMapper;
    private final SysUserMapper sysUserMapper;
    private final EcsCacheService ecsCacheService;
    private final ObjectMapper objectMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final IaasProperties iaasProperties;

    private final ExecutorService syncWaveExecutor = Executors.newFixedThreadPool(4, runnable -> {
        Thread t = new Thread(runnable, "cloud-sync-wave");
        t.setDaemon(true);
        return t;
    });

    private final AtomicBoolean inProcessLock = new AtomicBoolean(false);
    private final AtomicReference<String> inProcessActiveTaskId = new AtomicReference<>();
    private final Map<String, CloudSyncTaskVO> inMemoryTasks = new ConcurrentHashMap<>();

    public CloudResourceSyncService(CloudProperties cloudProperties,
                                    CloudKeyPairClient cloudKeyPairClient,
                                    CloudNetworkClient cloudNetworkClient,
                                    CloudEcsClient cloudEcsClient,
                                    CloudEvsClient cloudEvsClient,
                                    CloudObsClient cloudObsClient,
                                    CloudKeyPairMapper cloudKeyPairMapper,
                                    CloudVpcMapper cloudVpcMapper,
                                    CloudSubnetMapper cloudSubnetMapper,
                                    CloudSecurityGroupMapper cloudSecurityGroupMapper,
                                    CloudEcsInstanceMapper cloudEcsInstanceMapper,
                                    CloudEvsVolumeMapper cloudEvsVolumeMapper,
                                    CloudEipMapper cloudEipMapper,
                                    CloudObsBucketMapper cloudObsBucketMapper,
                                    SysUserMapper sysUserMapper,
                                    EcsCacheService ecsCacheService,
                                    ObjectMapper objectMapper) {
        this(cloudProperties, cloudKeyPairClient, cloudNetworkClient, cloudEcsClient,
                cloudEvsClient, cloudObsClient, cloudKeyPairMapper, cloudVpcMapper,
                cloudSubnetMapper, cloudSecurityGroupMapper, cloudEcsInstanceMapper,
                cloudEvsVolumeMapper, cloudEipMapper, cloudObsBucketMapper,
                sysUserMapper, ecsCacheService, objectMapper, null, new IaasProperties());
    }

    @Autowired
    public CloudResourceSyncService(CloudProperties cloudProperties,
                                    CloudKeyPairClient cloudKeyPairClient,
                                    CloudNetworkClient cloudNetworkClient,
                                    CloudEcsClient cloudEcsClient,
                                    CloudEvsClient cloudEvsClient,
                                    CloudObsClient cloudObsClient,
                                    CloudKeyPairMapper cloudKeyPairMapper,
                                    CloudVpcMapper cloudVpcMapper,
                                    CloudSubnetMapper cloudSubnetMapper,
                                    CloudSecurityGroupMapper cloudSecurityGroupMapper,
                                    CloudEcsInstanceMapper cloudEcsInstanceMapper,
                                    CloudEvsVolumeMapper cloudEvsVolumeMapper,
                                    CloudEipMapper cloudEipMapper,
                                    CloudObsBucketMapper cloudObsBucketMapper,
                                    SysUserMapper sysUserMapper,
                                    EcsCacheService ecsCacheService,
                                    ObjectMapper objectMapper,
                                    @Nullable StringRedisTemplate stringRedisTemplate,
                                    @Nullable IaasProperties iaasProperties) {
        this.cloudProperties = cloudProperties;
        this.cloudKeyPairClient = cloudKeyPairClient;
        this.cloudNetworkClient = cloudNetworkClient;
        this.cloudEcsClient = cloudEcsClient;
        this.cloudEvsClient = cloudEvsClient;
        this.cloudObsClient = cloudObsClient;
        this.cloudKeyPairMapper = cloudKeyPairMapper;
        this.cloudVpcMapper = cloudVpcMapper;
        this.cloudSubnetMapper = cloudSubnetMapper;
        this.cloudSecurityGroupMapper = cloudSecurityGroupMapper;
        this.cloudEcsInstanceMapper = cloudEcsInstanceMapper;
        this.cloudEvsVolumeMapper = cloudEvsVolumeMapper;
        this.cloudEipMapper = cloudEipMapper;
        this.cloudObsBucketMapper = cloudObsBucketMapper;
        this.sysUserMapper = sysUserMapper;
        this.ecsCacheService = ecsCacheService;
        this.objectMapper = objectMapper;
        this.stringRedisTemplate = stringRedisTemplate;
        this.iaasProperties = iaasProperties != null ? iaasProperties : new IaasProperties();
    }

    public CloudResourceSyncVO syncCloudResources(CloudResourceSyncRequest request) {
        List<String> targetTypes = resolveResourceTypes(request != null ? request.getResourceTypes() : null);
        Long ownerUserId = resolveTargetOwnerId(request != null ? request.getOwnerUserId() : null);
        String mode = resolveMode();
        String region = resolveRegion();
        String taskId = generateTaskId();
        String lockToken = UUID.randomUUID().toString();
        UserSession callerSession = UserContextHolder.get();

        acquireSyncLock(lockToken, taskId);
        try {
            CloudSyncTaskVO initial = buildInitialTaskSnapshot(taskId, mode, region, ownerUserId, targetTypes);
            saveTaskSnapshot(initial);
            CloudSyncTaskVO completed = executeWaves(initial, targetTypes, ownerUserId, region, callerSession);
            return CloudResourceSyncVO.builder()
                    .taskId(completed.getTaskId())
                    .status(completed.getStatus())
                    .progressPercent(completed.getProgressPercent())
                    .currentWave(completed.getCurrentWave())
                    .truncated(completed.isTruncated())
                    .cloudMode(mode)
                    .region(region)
                    .ownerUserId(ownerUserId)
                    .syncedAt(completed.getFinishedAt() != null ? completed.getFinishedAt() : LocalDateTime.now())
                    .totalDiscovered(completed.getTotalDiscovered())
                    .totalImported(completed.getTotalImported())
                    .totalUpdated(completed.getTotalUpdated())
                    .totalSkipped(completed.getTotalSkipped())
                    .totalFailed(completed.getTotalFailed())
                    .details(completed.getDetails())
                    .build();
        } finally {
            releaseSyncLock(lockToken, taskId);
        }
    }

    public CloudSyncTaskVO startAsyncSync(CloudResourceSyncRequest request) {
        List<String> targetTypes = resolveResourceTypes(request != null ? request.getResourceTypes() : null);
        Long ownerUserId = resolveTargetOwnerId(request != null ? request.getOwnerUserId() : null);
        String mode = resolveMode();
        String region = resolveRegion();
        String taskId = generateTaskId();
        String lockToken = UUID.randomUUID().toString();
        UserSession callerSession = UserContextHolder.get();

        acquireSyncLock(lockToken, taskId);
        CloudSyncTaskVO initial = buildInitialTaskSnapshot(taskId, mode, region, ownerUserId, targetTypes);
        saveTaskSnapshot(initial);

        CompletableFuture.runAsync(() -> {
            try {
                executeWaves(initial, targetTypes, ownerUserId, region, callerSession);
            } catch (Exception ex) {
                log.error("Async cloud sync failed unexpectedly for taskId={}: {}", taskId, ex.getMessage(), ex);
                initial.setStatus(CloudSyncTaskVO.STATUS_FAILED);
                initial.setProgressPercent(100);
                initial.setFinishedAt(LocalDateTime.now());
                initial.setErrorMessage(ex.getMessage());
                saveTaskSnapshot(initial);
            } finally {
                releaseSyncLock(lockToken, taskId);
            }
        }, syncWaveExecutor);

        return initial;
    }

    public CloudSyncTaskVO getAsyncSyncTask(String taskId) {
        if (!StringUtils.hasText(taskId)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "taskId 不能为空");
        }
        String key = SYNC_TASK_KEY_PREFIX + taskId.trim();
        if (stringRedisTemplate != null && objectMapper != null) {
            try {
                String json = stringRedisTemplate.opsForValue().get(key);
                if (StringUtils.hasText(json)) {
                    CloudSyncTaskVO parsed = objectMapper.readValue(json, CloudSyncTaskVO.class);
                    if (parsed != null) {
                        return parsed;
                    }
                }
            } catch (Exception ex) {
                log.warn("Failed to read sync task snapshot {} from Redis: {}", taskId, ex.getMessage());
            }
        }
        CloudSyncTaskVO mem = inMemoryTasks.get(taskId.trim());
        if (mem == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "云资源同步任务不存在或已过期: " + taskId);
        }
        return mem;
    }

    private CloudSyncTaskVO executeWaves(CloudSyncTaskVO task,
                                         List<String> targetTypes,
                                         Long ownerUserId,
                                         String region,
                                         UserSession callerSession) {
        Map<String, ResourceSyncDetailVO> detailByType = new LinkedHashMap<>();
        for (ResourceSyncDetailVO detail : task.getDetails()) {
            detailByType.put(detail.getResourceType(), detail);
        }

        int completedCount = 0;
        for (int waveIdx = 0; waveIdx < WAVES.size(); waveIdx++) {
            int waveNumber = waveIdx + 1;
            List<String> waveTypes = WAVES.get(waveIdx).stream()
                    .filter(targetTypes::contains)
                    .toList();
            if (waveTypes.isEmpty()) {
                continue;
            }

            task.setCurrentWave(waveNumber);
            for (String type : waveTypes) {
                ResourceSyncDetailVO pending = detailByType.get(type);
                if (pending != null) {
                    pending.setStatus("RUNNING");
                }
            }
            saveTaskSnapshot(task);

            List<CompletableFuture<ResourceSyncDetailVO>> futures = waveTypes.stream()
                    .map(type -> CompletableFuture.supplyAsync(() -> {
                        if (callerSession != null) {
                            UserContextHolder.set(callerSession);
                        }
                        PaginationGuard.clearLastTruncated();
                        try {
                            return syncOneCategory(type, ownerUserId, region, waveNumber);
                        } finally {
                            PaginationGuard.clearLastTruncated();
                            UserContextHolder.clear();
                        }
                    }, syncWaveExecutor))
                    .toList();

            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
            for (CompletableFuture<ResourceSyncDetailVO> future : futures) {
                ResourceSyncDetailVO result = future.join();
                detailByType.put(result.getResourceType(), result);
                completedCount++;
            }

            List<ResourceSyncDetailVO> orderedDetails = targetTypes.stream()
                    .map(detailByType::get)
                    .toList();
            applyAggregates(task, orderedDetails);
            int progress = Math.min(99, (completedCount * 100) / Math.max(1, targetTypes.size()));
            task.setProgressPercent(progress);
            saveTaskSnapshot(task);
        }

        ecsCacheService.evictAllEcsLists();

        List<ResourceSyncDetailVO> finalDetails = targetTypes.stream()
                .map(detailByType::get)
                .toList();
        applyAggregates(task, finalDetails);
        task.setProgressPercent(100);
        task.setCurrentWave(WAVES.size());
        task.setFinishedAt(LocalDateTime.now());

        long successCount = finalDetails.stream().filter(d -> "SUCCESS".equals(d.getStatus())).count();
        long failedCount = finalDetails.stream().filter(d -> "FAILED".equals(d.getStatus())).count();
        if (failedCount == 0) {
            task.setStatus(CloudSyncTaskVO.STATUS_COMPLETED);
        } else if (successCount > 0) {
            task.setStatus(CloudSyncTaskVO.STATUS_PARTIAL_SUCCESS);
        } else {
            task.setStatus(CloudSyncTaskVO.STATUS_FAILED);
        }
        saveTaskSnapshot(task);
        return task;
    }

    private void applyAggregates(CloudSyncTaskVO task, List<ResourceSyncDetailVO> details) {
        task.setDetails(new ArrayList<>(details));
        task.setTotalDiscovered(details.stream().mapToInt(ResourceSyncDetailVO::getDiscovered).sum());
        task.setTotalImported(details.stream().mapToInt(ResourceSyncDetailVO::getImported).sum());
        task.setTotalUpdated(details.stream().mapToInt(ResourceSyncDetailVO::getUpdated).sum());
        task.setTotalSkipped(details.stream().mapToInt(ResourceSyncDetailVO::getSkipped).sum());
        task.setTotalFailed(details.stream().mapToInt(ResourceSyncDetailVO::getFailed).sum());
        task.setTruncated(details.stream().anyMatch(ResourceSyncDetailVO::isTruncated));
    }

    private CloudSyncTaskVO buildInitialTaskSnapshot(String taskId,
                                                     String mode,
                                                     String region,
                                                     Long ownerUserId,
                                                     List<String> targetTypes) {
        List<ResourceSyncDetailVO> initialDetails = targetTypes.stream()
                .map(type -> ResourceSyncDetailVO.builder()
                        .resourceType(type)
                        .wave(waveOf(type))
                        .status("PENDING")
                        .build())
                .toList();
        return CloudSyncTaskVO.builder()
                .taskId(taskId)
                .status(CloudSyncTaskVO.STATUS_RUNNING)
                .progressPercent(0)
                .currentWave(1)
                .totalWaves(WAVES.size())
                .cloudMode(mode)
                .region(region)
                .ownerUserId(ownerUserId)
                .startedAt(LocalDateTime.now())
                .details(new ArrayList<>(initialDetails))
                .build();
    }

    private void saveTaskSnapshot(CloudSyncTaskVO task) {
        if (task == null || !StringUtils.hasText(task.getTaskId())) {
            return;
        }
        inMemoryTasks.put(task.getTaskId(), copyTask(task));
        if (stringRedisTemplate != null && objectMapper != null) {
            try {
                long taskTtl = iaasProperties != null && iaasProperties.getCloudSync() != null
                        ? Math.max(60L, iaasProperties.getCloudSync().getTaskTtlSeconds())
                        : 1800L;
                stringRedisTemplate.opsForValue().set(
                        SYNC_TASK_KEY_PREFIX + task.getTaskId(),
                        objectMapper.writeValueAsString(task),
                        taskTtl,
                        TimeUnit.SECONDS
                );
            } catch (Exception ex) {
                log.warn("Failed to persist sync task snapshot {} to Redis: {}", task.getTaskId(), ex.getMessage());
            }
        }
    }

    private CloudSyncTaskVO copyTask(CloudSyncTaskVO src) {
        List<ResourceSyncDetailVO> copiedDetails = src.getDetails() != null
                ? src.getDetails().stream()
                .map(d -> ResourceSyncDetailVO.builder()
                        .resourceType(d.getResourceType())
                        .wave(d.getWave())
                        .discovered(d.getDiscovered())
                        .imported(d.getImported())
                        .updated(d.getUpdated())
                        .skipped(d.getSkipped())
                        .failed(d.getFailed())
                        .truncated(d.isTruncated())
                        .status(d.getStatus())
                        .errorCategory(d.getErrorCategory())
                        .errorMessage(d.getErrorMessage())
                        .build())
                .toList()
                : List.of();
        return CloudSyncTaskVO.builder()
                .taskId(src.getTaskId())
                .status(src.getStatus())
                .progressPercent(src.getProgressPercent())
                .currentWave(src.getCurrentWave())
                .totalWaves(src.getTotalWaves())
                .cloudMode(src.getCloudMode())
                .region(src.getRegion())
                .ownerUserId(src.getOwnerUserId())
                .startedAt(src.getStartedAt())
                .finishedAt(src.getFinishedAt())
                .totalDiscovered(src.getTotalDiscovered())
                .totalImported(src.getTotalImported())
                .totalUpdated(src.getTotalUpdated())
                .totalSkipped(src.getTotalSkipped())
                .totalFailed(src.getTotalFailed())
                .truncated(src.isTruncated())
                .errorMessage(src.getErrorMessage())
                .details(copiedDetails)
                .build();
    }

    private void acquireSyncLock(String lockToken, String taskId) {
        long lockTtl = iaasProperties != null && iaasProperties.getCloudSync() != null
                ? Math.max(30L, iaasProperties.getCloudSync().getLockTtlSeconds())
                : 300L;

        if (stringRedisTemplate != null) {
            try {
                Boolean acquired = stringRedisTemplate.opsForValue()
                        .setIfAbsent(SYNC_LOCK_KEY, lockToken, lockTtl, TimeUnit.SECONDS);
                if (Boolean.TRUE.equals(acquired)) {
                    try {
                        stringRedisTemplate.opsForValue().set(SYNC_ACTIVE_TASK_KEY, taskId, lockTtl, TimeUnit.SECONDS);
                    } catch (Exception ignored) {
                        // Best-effort active task tracking
                    }
                    inProcessLock.set(true);
                    inProcessActiveTaskId.set(taskId);
                    return;
                }
                if (Boolean.FALSE.equals(acquired)) {
                    String activeTaskId = null;
                    try {
                        activeTaskId = stringRedisTemplate.opsForValue().get(SYNC_ACTIVE_TASK_KEY);
                    } catch (Exception ignored) {
                        // Ignore active task read failure
                    }
                    if (!StringUtils.hasText(activeTaskId)) {
                        activeTaskId = inProcessActiveTaskId.get();
                    }
                    throw new BusinessException(ErrorCode.CONFLICT, buildConflictMessage(activeTaskId));
                }
            } catch (BusinessException be) {
                throw be;
            } catch (Exception ex) {
                log.warn("Redis unavailable while acquiring sync lock, falling back to in-process lock: {}", ex.getMessage());
            }
        }

        if (!inProcessLock.compareAndSet(false, true)) {
            throw new BusinessException(ErrorCode.CONFLICT, buildConflictMessage(inProcessActiveTaskId.get()));
        }
        inProcessActiveTaskId.set(taskId);
    }

    private void releaseSyncLock(String lockToken, String taskId) {
        if (stringRedisTemplate != null) {
            try {
                stringRedisTemplate.execute(UNLOCK_REDIS_SCRIPT, List.of(SYNC_LOCK_KEY), lockToken);
                String active = stringRedisTemplate.opsForValue().get(SYNC_ACTIVE_TASK_KEY);
                if (Objects.equals(taskId, active)) {
                    stringRedisTemplate.delete(SYNC_ACTIVE_TASK_KEY);
                }
            } catch (Exception ex) {
                try {
                    String current = stringRedisTemplate.opsForValue().get(SYNC_LOCK_KEY);
                    if (Objects.equals(lockToken, current)) {
                        stringRedisTemplate.delete(SYNC_LOCK_KEY);
                    }
                } catch (Exception ignored) {
                    // Best-effort cleanup
                }
            }
        }
        inProcessActiveTaskId.compareAndSet(taskId, null);
        inProcessLock.set(false);
    }

    private String buildConflictMessage(String activeTaskId) {
        return StringUtils.hasText(activeTaskId)
                ? "已有云资源同步任务正在执行（taskId=" + activeTaskId + "），请等待完成后重试"
                : "已有云资源同步任务正在执行，请等待完成后重试";
    }

    private String generateTaskId() {
        return "sync-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private String resolveMode() {
        return StringUtils.hasText(cloudProperties.getMode())
                ? cloudProperties.getMode().trim().toLowerCase()
                : "mock";
    }

    private String resolveRegion() {
        return (cloudProperties.getHuaweicloud() != null
                && StringUtils.hasText(cloudProperties.getHuaweicloud().getRegion()))
                ? cloudProperties.getHuaweicloud().getRegion().trim()
                : "cn-north-4";
    }

    private int waveOf(String type) {
        for (int i = 0; i < WAVES.size(); i++) {
            if (WAVES.get(i).contains(type)) {
                return i + 1;
            }
        }
        return WAVES.size();
    }

    private List<String> resolveResourceTypes(List<String> requested) {
        if (requested == null || requested.isEmpty()) {
            return CANONICAL_ORDER;
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String item : requested) {
            if (!StringUtils.hasText(item)) {
                continue;
            }
            String upper = item.trim().toUpperCase();
            if (!CANONICAL_ORDER.contains(upper)) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "不支持同步的资源类型: " + item + "，可选值 " + CANONICAL_ORDER);
            }
            normalized.add(upper);
        }
        if (normalized.isEmpty()) {
            return CANONICAL_ORDER;
        }
        return CANONICAL_ORDER.stream().filter(normalized::contains).toList();
    }

    private Long resolveTargetOwnerId(Long requestedOwnerId) {
        Long targetId = requestedOwnerId != null
                ? requestedOwnerId
                : UserContextHolder.requireCurrentUser().getUserId();
        SysUser user = sysUserMapper.selectById(targetId);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "纳管目标归属用户不存在: " + targetId);
        }
        return user.getId();
    }

    private ResourceSyncDetailVO syncOneCategory(String type, Long ownerUserId, String region, int wave) {
        try {
            return switch (type) {
                case "KEYPAIR" -> syncKeyPairs(ownerUserId, wave);
                case "VPC" -> syncVpcs(ownerUserId, region, wave);
                case "SUBNET" -> syncSubnets(ownerUserId, wave);
                case "SECURITY_GROUP" -> syncSecurityGroups(ownerUserId, wave);
                case "ECS" -> syncEcsInstances(ownerUserId, region, wave);
                case "EVS" -> syncEvsVolumes(ownerUserId, region, wave);
                case "EIP" -> syncEips(ownerUserId, wave);
                case "OBS" -> syncObsBuckets(ownerUserId, region, wave);
                default -> throw new BusinessException(ErrorCode.BAD_REQUEST, "未知同步类型: " + type);
            };
        } catch (Exception ex) {
            HuaweiCloudErrorTranslator.DiagnosticResult diag = HuaweiCloudErrorTranslator.classifyError(ex);
            return ResourceSyncDetailVO.builder()
                    .resourceType(type)
                    .wave(wave)
                    .discovered(0)
                    .imported(0)
                    .updated(0)
                    .skipped(0)
                    .failed(1)
                    .truncated(false)
                    .status("FAILED")
                    .errorCategory(diag.diagnosticCategory())
                    .errorMessage(diag.translatedMessage())
                    .build();
        }
    }

    private ResourceSyncDetailVO syncKeyPairs(Long ownerUserId, int wave) {
        PaginationGuard.clearLastTruncated();
        List<CloudKeyPairClient.CloudKeyPairSnapshot> list = cloudKeyPairClient.listCloudKeyPairs();
        boolean truncated = PaginationGuard.consumeLastTruncated();
        int discovered = list != null ? list.size() : 0;
        int imported = 0, updated = 0, skipped = 0;
        LocalDateTime now = LocalDateTime.now();

        if (list != null) {
            for (var snap : list) {
                if (!StringUtils.hasText(snap.cloudKeypairName())) continue;
                CloudKeyPair existing = cloudKeyPairMapper.selectOne(
                        new LambdaQueryWrapper<CloudKeyPair>()
                                .eq(CloudKeyPair::getCloudKeypairName, snap.cloudKeypairName())
                                .last("LIMIT 1")
                );
                if (existing == null) {
                    CloudKeyPair kp = new CloudKeyPair();
                    kp.setUserId(ownerUserId);
                    kp.setName(snap.cloudKeypairName());
                    kp.setCloudKeypairName(snap.cloudKeypairName());
                    kp.setAlgorithm(StringUtils.hasText(snap.algorithm()) ? snap.algorithm() : "RSA");
                    kp.setPublicKey(snap.publicKey() != null ? snap.publicKey() : "");
                    kp.setFingerprint(StringUtils.hasText(snap.fingerprint()) ? snap.fingerprint() : "cloud-synced");
                    kp.setCreatedAt(now);
                    cloudKeyPairMapper.insert(kp);
                    imported++;
                } else {
                    boolean changed = false;
                    if (StringUtils.hasText(snap.fingerprint()) && !Objects.equals(existing.getFingerprint(), snap.fingerprint())) {
                        existing.setFingerprint(snap.fingerprint());
                        changed = true;
                    }
                    if (StringUtils.hasText(snap.publicKey()) && !Objects.equals(existing.getPublicKey(), snap.publicKey())) {
                        existing.setPublicKey(snap.publicKey());
                        changed = true;
                    }
                    if (changed) {
                        cloudKeyPairMapper.updateById(existing);
                        updated++;
                    } else {
                        skipped++;
                    }
                }
            }
        }
        return successDetail("KEYPAIR", wave, discovered, imported, updated, skipped, truncated);
    }

    private ResourceSyncDetailVO syncVpcs(Long ownerUserId, String region, int wave) {
        PaginationGuard.clearLastTruncated();
        List<CloudNetworkClient.CloudVpcSnapshot> list = cloudNetworkClient.listCloudVpcs();
        boolean truncated = PaginationGuard.consumeLastTruncated();
        int discovered = list != null ? list.size() : 0;
        int imported = 0, updated = 0, skipped = 0;
        LocalDateTime now = LocalDateTime.now();

        if (list != null) {
            for (var snap : list) {
                if (!StringUtils.hasText(snap.cloudVpcId())) continue;
                CloudVpc existing = cloudVpcMapper.selectOne(
                        new LambdaQueryWrapper<CloudVpc>()
                                .eq(CloudVpc::getCloudVpcId, snap.cloudVpcId())
                                .last("LIMIT 1")
                );
                String targetRegion = StringUtils.hasText(snap.region()) ? snap.region() : region;
                String targetStatus = StringUtils.hasText(snap.status()) ? snap.status() : "OK";
                if (existing == null) {
                    CloudVpc vpc = new CloudVpc();
                    vpc.setUserId(ownerUserId);
                    vpc.setCloudVpcId(snap.cloudVpcId());
                    vpc.setVpcName(StringUtils.hasText(snap.vpcName()) ? snap.vpcName() : snap.cloudVpcId());
                    vpc.setCidrBlock(StringUtils.hasText(snap.cidrBlock()) ? snap.cidrBlock() : "10.0.0.0/16");
                    vpc.setRegion(targetRegion);
                    vpc.setStatus(targetStatus);
                    vpc.setCreatedAt(now);
                    vpc.setUpdatedAt(now);
                    cloudVpcMapper.insert(vpc);
                    imported++;
                } else {
                    boolean changed = !Objects.equals(existing.getVpcName(), snap.vpcName())
                            || !Objects.equals(existing.getCidrBlock(), snap.cidrBlock())
                            || !Objects.equals(existing.getStatus(), targetStatus);
                    if (changed) {
                        if (StringUtils.hasText(snap.vpcName())) existing.setVpcName(snap.vpcName());
                        if (StringUtils.hasText(snap.cidrBlock())) existing.setCidrBlock(snap.cidrBlock());
                        existing.setStatus(targetStatus);
                        existing.setUpdatedAt(now);
                        cloudVpcMapper.updateById(existing);
                        updated++;
                    } else {
                        skipped++;
                    }
                }
            }
        }
        return successDetail("VPC", wave, discovered, imported, updated, skipped, truncated);
    }

    private ResourceSyncDetailVO syncSubnets(Long ownerUserId, int wave) {
        PaginationGuard.clearLastTruncated();
        List<CloudNetworkClient.CloudSubnetSnapshot> list = cloudNetworkClient.listCloudSubnets();
        boolean truncated = PaginationGuard.consumeLastTruncated();
        int discovered = list != null ? list.size() : 0;
        int imported = 0, updated = 0, skipped = 0;
        LocalDateTime now = LocalDateTime.now();

        if (list != null) {
            for (var snap : list) {
                if (!StringUtils.hasText(snap.cloudSubnetId())) continue;
                Long localVpcId = findLocalVpcId(snap.cloudVpcId());
                if (localVpcId == null) {
                    skipped++;
                    continue;
                }
                CloudSubnet existing = cloudSubnetMapper.selectOne(
                        new LambdaQueryWrapper<CloudSubnet>()
                                .eq(CloudSubnet::getCloudSubnetId, snap.cloudSubnetId())
                                .last("LIMIT 1")
                );
                String targetStatus = StringUtils.hasText(snap.status()) ? snap.status() : "ACTIVE";
                if (existing == null) {
                    CloudSubnet subnet = new CloudSubnet();
                    subnet.setUserId(ownerUserId);
                    subnet.setVpcId(localVpcId);
                    subnet.setCloudSubnetId(snap.cloudSubnetId());
                    subnet.setSubnetName(StringUtils.hasText(snap.subnetName()) ? snap.subnetName() : snap.cloudSubnetId());
                    subnet.setCidrBlock(StringUtils.hasText(snap.cidrBlock()) ? snap.cidrBlock() : "10.0.1.0/24");
                    subnet.setGatewayIp(StringUtils.hasText(snap.gatewayIp()) ? snap.gatewayIp() : "10.0.1.1");
                    subnet.setAvailabilityZone(snap.availabilityZone());
                    subnet.setStatus(targetStatus);
                    subnet.setCreatedAt(now);
                    subnet.setUpdatedAt(now);
                    cloudSubnetMapper.insert(subnet);
                    imported++;
                } else {
                    boolean changed = !Objects.equals(existing.getVpcId(), localVpcId)
                            || !Objects.equals(existing.getSubnetName(), snap.subnetName())
                            || !Objects.equals(existing.getStatus(), targetStatus);
                    if (changed) {
                        existing.setVpcId(localVpcId);
                        if (StringUtils.hasText(snap.subnetName())) existing.setSubnetName(snap.subnetName());
                        existing.setStatus(targetStatus);
                        existing.setUpdatedAt(now);
                        cloudSubnetMapper.updateById(existing);
                        updated++;
                    } else {
                        skipped++;
                    }
                }
            }
        }
        return successDetail("SUBNET", wave, discovered, imported, updated, skipped, truncated);
    }

    private ResourceSyncDetailVO syncSecurityGroups(Long ownerUserId, int wave) {
        PaginationGuard.clearLastTruncated();
        List<CloudNetworkClient.CloudSecurityGroupSnapshot> list = cloudNetworkClient.listCloudSecurityGroups();
        boolean truncated = PaginationGuard.consumeLastTruncated();
        int discovered = list != null ? list.size() : 0;
        int imported = 0, updated = 0, skipped = 0;
        LocalDateTime now = LocalDateTime.now();

        if (list != null) {
            for (var snap : list) {
                if (!StringUtils.hasText(snap.cloudSgId())) continue;
                Long localVpcId = findLocalVpcId(snap.cloudVpcId());
                CloudSecurityGroup existing = cloudSecurityGroupMapper.selectOne(
                        new LambdaQueryWrapper<CloudSecurityGroup>()
                                .eq(CloudSecurityGroup::getCloudSgId, snap.cloudSgId())
                                .last("LIMIT 1")
                );
                if (existing == null) {
                    CloudSecurityGroup sg = new CloudSecurityGroup();
                    sg.setUserId(ownerUserId);
                    sg.setCloudSgId(snap.cloudSgId());
                    sg.setSgName(StringUtils.hasText(snap.sgName()) ? snap.sgName() : snap.cloudSgId());
                    sg.setVpcId(localVpcId);
                    sg.setDescription(snap.description());
                    sg.setCreatedAt(now);
                    sg.setUpdatedAt(now);
                    cloudSecurityGroupMapper.insert(sg);
                    imported++;
                } else {
                    boolean changed = !Objects.equals(existing.getSgName(), snap.sgName())
                            || !Objects.equals(existing.getVpcId(), localVpcId)
                            || !Objects.equals(existing.getDescription(), snap.description());
                    if (changed) {
                        if (StringUtils.hasText(snap.sgName())) existing.setSgName(snap.sgName());
                        existing.setVpcId(localVpcId);
                        existing.setDescription(snap.description());
                        existing.setUpdatedAt(now);
                        cloudSecurityGroupMapper.updateById(existing);
                        updated++;
                    } else {
                        skipped++;
                    }
                }
            }
        }
        return successDetail("SECURITY_GROUP", wave, discovered, imported, updated, skipped, truncated);
    }

    private ResourceSyncDetailVO syncEcsInstances(Long ownerUserId, String region, int wave) {
        PaginationGuard.clearLastTruncated();
        List<CloudEcsClient.CloudServerSnapshot> list = cloudEcsClient.listCloudServers();
        boolean truncated = PaginationGuard.consumeLastTruncated();
        int discovered = list != null ? list.size() : 0;
        int imported = 0, updated = 0, skipped = 0;
        LocalDateTime now = LocalDateTime.now();

        if (list != null) {
            for (var snap : list) {
                if (!StringUtils.hasText(snap.cloudInstanceId())) continue;
                Long localVpcId = findLocalVpcId(snap.vpcCloudId());
                Long localSubnetId = findLocalSubnetId(snap.subnetCloudId());
                Long localSgId = findLocalSgId(snap.securityGroupCloudId());
                CloudKeyPair kp = findLocalKeyPair(snap.keypairCloudName());
                String tagsJson = (snap.tags() != null && !snap.tags().isEmpty())
                        ? EcsTagUtils.validateAndSerialize(snap.tags(), objectMapper)
                        : null;

                CloudEcsInstance existing = cloudEcsInstanceMapper.selectOne(
                        new LambdaQueryWrapper<CloudEcsInstance>()
                                .eq(CloudEcsInstance::getCloudInstanceId, snap.cloudInstanceId())
                                .last("LIMIT 1")
                );
                String targetStatus = StringUtils.hasText(snap.status()) ? snap.status() : "RUNNING";
                if (existing == null) {
                    CloudEcsInstance inst = new CloudEcsInstance();
                    inst.setUserId(ownerUserId);
                    inst.setCloudInstanceId(snap.cloudInstanceId());
                    inst.setInstanceName(StringUtils.hasText(snap.name()) ? snap.name() : snap.cloudInstanceId());
                    inst.setRegion(region);
                    inst.setFlavorId(StringUtils.hasText(snap.flavorId()) ? snap.flavorId() : "s6.small.1");
                    inst.setVcpu(snap.vcpu() > 0 ? snap.vcpu() : 1);
                    inst.setMemoryGb(snap.memoryGb() > 0 ? snap.memoryGb() : 1);
                    inst.setSystemDiskGb(snap.systemDiskGb() >= 40 ? snap.systemDiskGb() : 40);
                    inst.setSystemDiskType(StringUtils.hasText(snap.systemDiskType()) ? snap.systemDiskType() : "GPSSD");
                    inst.setImageId(StringUtils.hasText(snap.imageId()) ? snap.imageId() : "unknown");
                    inst.setVpcId(localVpcId);
                    inst.setSubnetId(localSubnetId);
                    inst.setSecurityGroupId(localSgId);
                    inst.setKeypairId(kp != null ? kp.getId() : null);
                    inst.setKeypairName(kp != null ? kp.getName() : snap.keypairCloudName());
                    inst.setAuthType(kp != null || StringUtils.hasText(snap.keypairCloudName()) ? "KEYPAIR" : "PASSWORD");
                    inst.setPrivateIp(snap.privateIp());
                    inst.setPublicIp(snap.publicIp());
                    inst.setStatus(targetStatus);
                    inst.setAutoShutdownEnabled(0);
                    inst.setLeaseAction("STOP");
                    inst.setSavedIdleHours(0);
                    inst.setDeletionProtection(Boolean.FALSE);
                    inst.setTagsJson(tagsJson);
                    inst.setRemark("云端纳管同步导入");
                    if ("RUNNING".equals(targetStatus)) {
                        inst.setLastStartedAt(now);
                    }
                    inst.setCreatedAt(now);
                    inst.setUpdatedAt(now);
                    cloudEcsInstanceMapper.insert(inst);
                    imported++;
                } else {
                    boolean changed = !Objects.equals(existing.getStatus(), targetStatus)
                            || !Objects.equals(existing.getPrivateIp(), snap.privateIp())
                            || !Objects.equals(existing.getPublicIp(), snap.publicIp())
                            || !Objects.equals(existing.getVpcId(), localVpcId)
                            || !Objects.equals(existing.getSubnetId(), localSubnetId)
                            || !Objects.equals(existing.getSecurityGroupId(), localSgId)
                            || (kp != null && !Objects.equals(existing.getKeypairId(), kp.getId()));
                    if (changed) {
                        existing.setStatus(targetStatus);
                        existing.setPrivateIp(snap.privateIp());
                        existing.setPublicIp(snap.publicIp());
                        if (localVpcId != null) existing.setVpcId(localVpcId);
                        if (localSubnetId != null) existing.setSubnetId(localSubnetId);
                        if (localSgId != null) existing.setSecurityGroupId(localSgId);
                        if (kp != null) {
                            existing.setKeypairId(kp.getId());
                            existing.setKeypairName(kp.getName());
                        }
                        if (tagsJson != null) existing.setTagsJson(tagsJson);
                        existing.setUpdatedAt(now);
                        cloudEcsInstanceMapper.updateById(existing);
                        updated++;
                    } else {
                        skipped++;
                    }
                }
            }
        }
        return successDetail("ECS", wave, discovered, imported, updated, skipped, truncated);
    }

    private ResourceSyncDetailVO syncEvsVolumes(Long ownerUserId, String region, int wave) {
        PaginationGuard.clearLastTruncated();
        List<CloudEvsClient.CloudVolumeSnapshot> list = cloudEvsClient.listCloudVolumes();
        boolean truncated = PaginationGuard.consumeLastTruncated();
        int discovered = list != null ? list.size() : 0;
        int imported = 0, updated = 0, skipped = 0;
        LocalDateTime now = LocalDateTime.now();

        if (list != null) {
            for (var snap : list) {
                if (!StringUtils.hasText(snap.cloudVolumeId())) continue;
                Long attachedEcsId = findLocalEcsId(snap.attachedServerCloudId());
                CloudEvsVolume existing = cloudEvsVolumeMapper.selectOne(
                        new LambdaQueryWrapper<CloudEvsVolume>()
                                .eq(CloudEvsVolume::getCloudVolumeId, snap.cloudVolumeId())
                                .last("LIMIT 1")
                );
                String targetStatus = StringUtils.hasText(snap.status()) ? snap.status() : "AVAILABLE";
                if (existing == null) {
                    CloudEvsVolume vol = new CloudEvsVolume();
                    vol.setUserId(ownerUserId);
                    vol.setCloudVolumeId(snap.cloudVolumeId());
                    vol.setVolumeName(StringUtils.hasText(snap.name()) ? snap.name() : snap.cloudVolumeId());
                    vol.setVolumeType(StringUtils.hasText(snap.volumeType()) ? snap.volumeType() : "GPSSD");
                    vol.setSizeGb(snap.sizeGb() > 0 ? snap.sizeGb() : 40);
                    vol.setAvailabilityZone(StringUtils.hasText(snap.availabilityZone())
                            ? snap.availabilityZone()
                            : region + "a");
                    vol.setStatus(targetStatus);
                    vol.setAttachedEcsId(attachedEcsId);
                    vol.setDeviceName(snap.deviceName());
                    vol.setCreatedAt(now);
                    vol.setUpdatedAt(now);
                    cloudEvsVolumeMapper.insert(vol);
                    imported++;
                } else {
                    boolean changed = !Objects.equals(existing.getStatus(), targetStatus)
                            || !Objects.equals(existing.getAttachedEcsId(), attachedEcsId)
                            || !Objects.equals(existing.getDeviceName(), snap.deviceName());
                    if (changed) {
                        existing.setStatus(targetStatus);
                        existing.setAttachedEcsId(attachedEcsId);
                        existing.setDeviceName(snap.deviceName());
                        existing.setUpdatedAt(now);
                        cloudEvsVolumeMapper.updateById(existing);
                        updated++;
                    } else {
                        skipped++;
                    }
                }
            }
        }
        return successDetail("EVS", wave, discovered, imported, updated, skipped, truncated);
    }

    private ResourceSyncDetailVO syncEips(Long ownerUserId, int wave) {
        PaginationGuard.clearLastTruncated();
        List<CloudNetworkClient.CloudEipSnapshot> list = cloudNetworkClient.listCloudEips();
        boolean truncated = PaginationGuard.consumeLastTruncated();
        int discovered = list != null ? list.size() : 0;
        int imported = 0, updated = 0, skipped = 0;
        LocalDateTime now = LocalDateTime.now();

        if (list != null) {
            for (var snap : list) {
                if (!StringUtils.hasText(snap.cloudEipId())) continue;
                Long boundEcsId = findLocalEcsId(snap.boundServerCloudId());
                CloudEip existing = cloudEipMapper.selectOne(
                        new LambdaQueryWrapper<CloudEip>()
                                .eq(CloudEip::getCloudEipId, snap.cloudEipId())
                                .last("LIMIT 1")
                );
                String targetStatus = StringUtils.hasText(snap.status()) ? snap.status() : "UNBOUND";
                if (existing == null) {
                    CloudEip eip = new CloudEip();
                    eip.setUserId(ownerUserId);
                    eip.setCloudEipId(snap.cloudEipId());
                    eip.setPublicIp(snap.publicIp());
                    eip.setBandwidthMbps(snap.bandwidthMbps() > 0 ? snap.bandwidthMbps() : 5);
                    eip.setChargeMode(StringUtils.hasText(snap.chargeMode()) ? snap.chargeMode() : "traffic");
                    eip.setStatus(targetStatus);
                    eip.setBoundEcsId(boundEcsId);
                    eip.setCreatedAt(now);
                    eip.setUpdatedAt(now);
                    cloudEipMapper.insert(eip);
                    imported++;
                } else {
                    boolean changed = !Objects.equals(existing.getPublicIp(), snap.publicIp())
                            || !Objects.equals(existing.getStatus(), targetStatus)
                            || !Objects.equals(existing.getBoundEcsId(), boundEcsId);
                    if (changed) {
                        existing.setPublicIp(snap.publicIp());
                        existing.setStatus(targetStatus);
                        existing.setBoundEcsId(boundEcsId);
                        existing.setUpdatedAt(now);
                        cloudEipMapper.updateById(existing);
                        updated++;
                    } else {
                        skipped++;
                    }
                }
            }
        }
        return successDetail("EIP", wave, discovered, imported, updated, skipped, truncated);
    }

    private ResourceSyncDetailVO syncObsBuckets(Long ownerUserId, String region, int wave) {
        PaginationGuard.clearLastTruncated();
        List<CloudObsClient.CloudBucketSnapshot> list = cloudObsClient.listCloudBuckets();
        boolean truncated = PaginationGuard.consumeLastTruncated();
        int discovered = list != null ? list.size() : 0;
        int imported = 0, updated = 0, skipped = 0;
        LocalDateTime now = LocalDateTime.now();

        if (list != null) {
            for (var snap : list) {
                if (!StringUtils.hasText(snap.bucketName())) continue;
                CloudObsBucket existing = cloudObsBucketMapper.selectOne(
                        new LambdaQueryWrapper<CloudObsBucket>()
                                .eq(CloudObsBucket::getBucketName, snap.bucketName())
                                .last("LIMIT 1")
                );
                String targetRegion = StringUtils.hasText(snap.region()) ? snap.region() : region;
                String targetClass = StringUtils.hasText(snap.storageClass()) ? snap.storageClass() : "STANDARD";
                String targetAcl = StringUtils.hasText(snap.acl()) ? snap.acl() : "PRIVATE";
                if (existing == null) {
                    CloudObsBucket bucket = new CloudObsBucket();
                    bucket.setUserId(ownerUserId);
                    bucket.setBucketName(snap.bucketName());
                    bucket.setRegion(targetRegion);
                    bucket.setStorageClass(targetClass);
                    bucket.setAcl(targetAcl);
                    bucket.setObjectCount(0);
                    bucket.setTotalSizeBytes(0L);
                    bucket.setCreatedAt(now);
                    bucket.setUpdatedAt(now);
                    cloudObsBucketMapper.insert(bucket);
                    imported++;
                } else {
                    boolean changed = !Objects.equals(existing.getRegion(), targetRegion)
                            || !Objects.equals(existing.getStorageClass(), targetClass);
                    if (changed) {
                        existing.setRegion(targetRegion);
                        existing.setStorageClass(targetClass);
                        existing.setUpdatedAt(now);
                        cloudObsBucketMapper.updateById(existing);
                        updated++;
                    } else {
                        skipped++;
                    }
                }
            }
        }
        return successDetail("OBS", wave, discovered, imported, updated, skipped, truncated);
    }

    private Long findLocalVpcId(String cloudVpcId) {
        if (!StringUtils.hasText(cloudVpcId)) return null;
        CloudVpc vpc = cloudVpcMapper.selectOne(
                new LambdaQueryWrapper<CloudVpc>().eq(CloudVpc::getCloudVpcId, cloudVpcId).last("LIMIT 1")
        );
        return vpc != null ? vpc.getId() : null;
    }

    private Long findLocalSubnetId(String cloudSubnetId) {
        if (!StringUtils.hasText(cloudSubnetId)) return null;
        CloudSubnet subnet = cloudSubnetMapper.selectOne(
                new LambdaQueryWrapper<CloudSubnet>().eq(CloudSubnet::getCloudSubnetId, cloudSubnetId).last("LIMIT 1")
        );
        return subnet != null ? subnet.getId() : null;
    }

    private Long findLocalSgId(String cloudSgId) {
        if (!StringUtils.hasText(cloudSgId)) return null;
        CloudSecurityGroup sg = cloudSecurityGroupMapper.selectOne(
                new LambdaQueryWrapper<CloudSecurityGroup>().eq(CloudSecurityGroup::getCloudSgId, cloudSgId).last("LIMIT 1")
        );
        return sg != null ? sg.getId() : null;
    }

    private CloudKeyPair findLocalKeyPair(String cloudKeypairName) {
        if (!StringUtils.hasText(cloudKeypairName)) return null;
        return cloudKeyPairMapper.selectOne(
                new LambdaQueryWrapper<CloudKeyPair>().eq(CloudKeyPair::getCloudKeypairName, cloudKeypairName).last("LIMIT 1")
        );
    }

    private Long findLocalEcsId(String cloudInstanceId) {
        if (!StringUtils.hasText(cloudInstanceId)) return null;
        CloudEcsInstance ecs = cloudEcsInstanceMapper.selectOne(
                new LambdaQueryWrapper<CloudEcsInstance>()
                        .eq(CloudEcsInstance::getCloudInstanceId, cloudInstanceId)
                        .ne(CloudEcsInstance::getStatus, "DELETED")
                        .last("LIMIT 1")
        );
        return ecs != null ? ecs.getId() : null;
    }

    private ResourceSyncDetailVO successDetail(String type,
                                               int wave,
                                               int discovered,
                                               int imported,
                                               int updated,
                                               int skipped,
                                               boolean truncated) {
        return ResourceSyncDetailVO.builder()
                .resourceType(type)
                .wave(wave)
                .discovered(discovered)
                .imported(imported)
                .updated(updated)
                .skipped(skipped)
                .failed(0)
                .truncated(truncated)
                .status("SUCCESS")
                .build();
    }
}
