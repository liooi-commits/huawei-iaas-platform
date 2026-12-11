package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

@Slf4j
@Component
public class EcsAsyncWorker {

    private final CloudEcsClient cloudEcsClient;
    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final AsyncTaskService asyncTaskService;
    private final EcsCacheService ecsCacheService;
    private final CloudEipMapper cloudEipMapper;
    private final CloudNetworkClient cloudNetworkClient;

    public EcsAsyncWorker(CloudEcsClient cloudEcsClient,
                          CloudEcsInstanceMapper cloudEcsInstanceMapper,
                          AsyncTaskService asyncTaskService,
                          EcsCacheService ecsCacheService) {
        this(cloudEcsClient, cloudEcsInstanceMapper, asyncTaskService, ecsCacheService, null, null);
    }

    @Autowired
    public EcsAsyncWorker(CloudEcsClient cloudEcsClient,
                          CloudEcsInstanceMapper cloudEcsInstanceMapper,
                          AsyncTaskService asyncTaskService,
                          EcsCacheService ecsCacheService,
                          CloudEipMapper cloudEipMapper,
                          CloudNetworkClient cloudNetworkClient) {
        this.cloudEcsClient = cloudEcsClient;
        this.cloudEcsInstanceMapper = cloudEcsInstanceMapper;
        this.asyncTaskService = asyncTaskService;
        this.ecsCacheService = ecsCacheService;
        this.cloudEipMapper = cloudEipMapper;
        this.cloudNetworkClient = cloudNetworkClient;
    }

    @Async("cloudTaskExecutor")
    public void executeCreateEcs(String taskId, Long instanceId, CloudEcsClient.EcsCreateSpec spec) {
        asyncTaskService.updateTaskState(taskId, "RUNNING", 40, null, null);
        try {
            CloudEcsClient.EcsCreateOutcome outcome = cloudEcsClient.createInstance(spec);
            CloudEcsInstance instance = cloudEcsInstanceMapper.selectById(instanceId);
            if (instance != null) {
                if (StringUtils.hasText(outcome.cloudInstanceId())) {
                    instance.setCloudInstanceId(outcome.cloudInstanceId());
                }
                instance.setPrivateIp(outcome.privateIp());
                String targetStatus = StringUtils.hasText(outcome.status()) ? outcome.status() : "RUNNING";
                instance.setStatus(targetStatus);
                LocalDateTime now = LocalDateTime.now();
                if ("RUNNING".equalsIgnoreCase(targetStatus)) {
                    instance.setLastStartedAt(now);
                }
                if (spec.allocateEip() && "RUNNING".equalsIgnoreCase(targetStatus)
                        && cloudNetworkClient != null && cloudEipMapper != null) {
                    try {
                        int bw = spec.eipBandwidthMbps() > 0 ? spec.eipBandwidthMbps() : 5;
                        String region = StringUtils.hasText(spec.region()) ? spec.region() : "cn-north-4";
                        CloudNetworkClient.EipAllocateOutcome eipOutcome =
                                cloudNetworkClient.allocateEip(bw, "traffic", region);
                        cloudNetworkClient.bindEip(eipOutcome.cloudEipId(), instance.getCloudInstanceId());

                        CloudEip eip = new CloudEip();
                        eip.setUserId(instance.getUserId());
                        eip.setCloudEipId(eipOutcome.cloudEipId());
                        eip.setPublicIp(eipOutcome.publicIp());
                        eip.setBandwidthMbps(bw);
                        eip.setChargeMode("traffic");
                        eip.setStatus("BOUND");
                        eip.setBoundEcsId(instance.getId());
                        eip.setCreatedAt(now);
                        eip.setUpdatedAt(now);
                        cloudEipMapper.insert(eip);

                        instance.setPublicIp(eipOutcome.publicIp());
                    } catch (Exception eipEx) {
                        log.warn("Auto-allocate/bind EIP failed for instanceId={}: {}", instanceId, eipEx.getMessage());
                    }
                }
                instance.setUpdatedAt(now);
                cloudEcsInstanceMapper.updateById(instance);
            }
            asyncTaskService.updateTaskState(taskId, "SUCCESS", 100, outcome.cloudJobId(), null);
        } catch (Exception ex) {
            log.warn("Async create ECS failed for instanceId={}, taskId={}: {}", instanceId, taskId, ex.getMessage());
            CloudEcsInstance instance = cloudEcsInstanceMapper.selectById(instanceId);
            if (instance != null) {
                instance.setStatus("ERROR");
                instance.setUpdatedAt(LocalDateTime.now());
                cloudEcsInstanceMapper.updateById(instance);
            }
            asyncTaskService.updateTaskState(taskId, "FAILED", 100, null, ex.getMessage());
        } finally {
            ecsCacheService.evictAllEcsLists();
        }
    }

    @Async("cloudTaskExecutor")
    public void executeDeleteEcs(String taskId, Long instanceId, String cloudInstanceId, String previousStatus) {
        asyncTaskService.updateTaskState(taskId, "RUNNING", 40, null, null);
        try {
            if (StringUtils.hasText(cloudInstanceId) && !cloudInstanceId.startsWith("pending-")) {
                cloudEcsClient.deleteInstance(cloudInstanceId);
            }
            CloudEcsInstance instance = cloudEcsInstanceMapper.selectById(instanceId);
            if (instance != null) {
                instance.setStatus("DELETED");
                instance.setUpdatedAt(LocalDateTime.now());
                cloudEcsInstanceMapper.updateById(instance);
            }
            asyncTaskService.updateTaskState(taskId, "SUCCESS", 100, null, null);
        } catch (Exception ex) {
            log.warn("Async delete ECS failed for instanceId={}, taskId={}: {}", instanceId, taskId, ex.getMessage());
            CloudEcsInstance instance = cloudEcsInstanceMapper.selectById(instanceId);
            if (instance != null) {
                instance.setStatus(StringUtils.hasText(previousStatus) ? previousStatus : "ERROR");
                instance.setUpdatedAt(LocalDateTime.now());
                cloudEcsInstanceMapper.updateById(instance);
            }
            asyncTaskService.updateTaskState(taskId, "FAILED", 100, null, ex.getMessage());
        } finally {
            ecsCacheService.evictAllEcsLists();
        }
    }

    @Async("cloudTaskExecutor")
    public void executeResizeEcs(String taskId,
                                 Long instanceId,
                                 String cloudInstanceId,
                                 String targetFlavorId,
                                 int targetVcpu,
                                 int targetMemoryGb,
                                 String mode,
                                 String previousStatus) {
        asyncTaskService.updateTaskState(taskId, "RUNNING", 40, null, null);
        try {
            String jobId = cloudEcsClient.resizeServer(cloudInstanceId, targetFlavorId, mode);
            CloudEcsInstance instance = cloudEcsInstanceMapper.selectById(instanceId);
            if (instance != null) {
                LocalDateTime now = LocalDateTime.now();
                instance.setFlavorId(targetFlavorId);
                instance.setVcpu(targetVcpu);
                instance.setMemoryGb(targetMemoryGb);
                String restoredStatus = StringUtils.hasText(previousStatus) ? previousStatus : "STOPPED";
                instance.setStatus(restoredStatus);
                if ("RUNNING".equalsIgnoreCase(restoredStatus)) {
                    instance.setLastStartedAt(now);
                }
                instance.setUpdatedAt(now);
                cloudEcsInstanceMapper.updateById(instance);
            }
            asyncTaskService.updateTaskState(taskId, "SUCCESS", 100, jobId, null);
        } catch (Exception ex) {
            log.warn("Async resize ECS failed for instanceId={}, taskId={}: {}", instanceId, taskId, ex.getMessage());
            rollbackStatus(instanceId, previousStatus, "STOPPED");
            asyncTaskService.updateTaskState(taskId, "FAILED", 100, null, ex.getMessage());
        } finally {
            ecsCacheService.evictAllEcsLists();
        }
    }

    @Async("cloudTaskExecutor")
    public void executeRebootEcs(String taskId,
                                 Long instanceId,
                                 String cloudInstanceId,
                                 String rebootType,
                                 String previousStatus) {
        asyncTaskService.updateTaskState(taskId, "RUNNING", 40, null, null);
        try {
            String jobId = cloudEcsClient.rebootServer(cloudInstanceId, rebootType);
            CloudEcsInstance instance = cloudEcsInstanceMapper.selectById(instanceId);
            if (instance != null) {
                LocalDateTime now = LocalDateTime.now();
                instance.setStatus("RUNNING");
                instance.setLastStartedAt(now);
                instance.setUpdatedAt(now);
                cloudEcsInstanceMapper.updateById(instance);
            }
            asyncTaskService.updateTaskState(taskId, "SUCCESS", 100, jobId, null);
        } catch (Exception ex) {
            log.warn("Async reboot ECS failed for instanceId={}, taskId={}: {}", instanceId, taskId, ex.getMessage());
            rollbackStatus(instanceId, previousStatus, "RUNNING");
            asyncTaskService.updateTaskState(taskId, "FAILED", 100, null, ex.getMessage());
        } finally {
            ecsCacheService.evictAllEcsLists();
        }
    }

    @Async("cloudTaskExecutor")
    public void executeReinstallOs(String taskId,
                                   Long instanceId,
                                   String cloudInstanceId,
                                   String authType,
                                   String adminPass,
                                   Long keypairId,
                                   String keypairName,
                                   String keypairCloudName,
                                   String resolvedUserData,
                                   String userDataTemplate,
                                   String userDataBase64,
                                   String previousStatus) {
        executeOsRebuild(taskId, instanceId, cloudInstanceId, null, authType, adminPass,
                keypairId, keypairName, keypairCloudName, resolvedUserData, userDataTemplate, userDataBase64, previousStatus);
    }

    @Async("cloudTaskExecutor")
    public void executeChangeOs(String taskId,
                                Long instanceId,
                                String cloudInstanceId,
                                String targetImageId,
                                String authType,
                                String adminPass,
                                Long keypairId,
                                String keypairName,
                                String keypairCloudName,
                                String resolvedUserData,
                                String userDataTemplate,
                                String userDataBase64,
                                String previousStatus) {
        executeOsRebuild(taskId, instanceId, cloudInstanceId, targetImageId, authType, adminPass,
                keypairId, keypairName, keypairCloudName, resolvedUserData, userDataTemplate, userDataBase64, previousStatus);
    }

    private void executeOsRebuild(String taskId,
                                  Long instanceId,
                                  String cloudInstanceId,
                                  String targetImageId,
                                  String authType,
                                  String adminPass,
                                  Long keypairId,
                                  String keypairName,
                                  String keypairCloudName,
                                  String resolvedUserData,
                                  String userDataTemplate,
                                  String userDataBase64,
                                  String previousStatus) {
        boolean isChangeOs = StringUtils.hasText(targetImageId);
        asyncTaskService.updateTaskState(taskId, "RUNNING", 40, null, null);
        try {
            String jobId = isChangeOs
                    ? cloudEcsClient.changeServerOs(cloudInstanceId, targetImageId, authType, adminPass, keypairCloudName, userDataBase64)
                    : cloudEcsClient.reinstallServerOs(cloudInstanceId, authType, adminPass, keypairCloudName, userDataBase64);
            CloudEcsInstance instance = cloudEcsInstanceMapper.selectById(instanceId);
            if (instance != null) {
                LocalDateTime now = LocalDateTime.now();
                if (isChangeOs) {
                    instance.setImageId(targetImageId);
                }
                instance.setAuthType(authType);
                instance.setKeypairId("KEYPAIR".equals(authType) ? keypairId : null);
                instance.setKeypairName("KEYPAIR".equals(authType) ? keypairName : null);
                if (StringUtils.hasText(resolvedUserData)) {
                    instance.setUserData(resolvedUserData);
                    instance.setUserDataTemplate(StringUtils.hasText(userDataTemplate) ? userDataTemplate : null);
                }
                instance.setStatus("RUNNING");
                instance.setLastStartedAt(now);
                instance.setUpdatedAt(now);
                cloudEcsInstanceMapper.updateById(instance);
            }
            asyncTaskService.updateTaskState(taskId, "SUCCESS", 100, jobId, null);
        } catch (Exception ex) {
            log.warn("Async {} failed for instanceId={}, taskId={}: {}",
                    isChangeOs ? "change OS" : "reinstall OS", instanceId, taskId, ex.getMessage());
            rollbackStatus(instanceId, previousStatus, "STOPPED");
            asyncTaskService.updateTaskState(taskId, "FAILED", 100, null, ex.getMessage());
        } finally {
            ecsCacheService.evictAllEcsLists();
        }
    }

    private void rollbackStatus(Long instanceId, String previousStatus, String defaultFallback) {
        CloudEcsInstance instance = cloudEcsInstanceMapper.selectById(instanceId);
        if (instance != null) {
            instance.setStatus(StringUtils.hasText(previousStatus) ? previousStatus : defaultFallback);
            instance.setUpdatedAt(LocalDateTime.now());
            cloudEcsInstanceMapper.updateById(instance);
        }
    }
}
