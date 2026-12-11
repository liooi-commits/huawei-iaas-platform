package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.util.HuaweiFlavorCatalog;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.util.StringUtils;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockCloudEcsClient implements CloudEcsClient {

    private final CloudProperties cloudProperties;
    private final Map<String, String> instanceStatuses = new ConcurrentHashMap<>();

    @Override
    public String providerMode() {
        return "mock";
    }

    @Override
    public String probeConnectivity() {
        return "Mock ECS 计算引擎适配器就绪（支持异步创建、状态机与 VNC 模拟）";
    }

    @Override
    public RemoteConsoleOutcome getRemoteConsole(String cloudInstanceId) {
        if (cloudInstanceId != null && cloudInstanceId.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud VNC error");
        }
        return new RemoteConsoleOutcome("mock://novnc-console/" + cloudInstanceId, "vnc", "novnc");
    }

    @Override
    public List<CloudServerSnapshot> listCloudServers() {
        return List.of(
                new CloudServerSnapshot(
                        "cloud-ecs-existing-01",
                        "cloud-existing-web",
                        "s6.large.2",
                        2,
                        4,
                        "ubuntu-22.04-server-amd64",
                        "RUNNING",
                        "10.88.1.18",
                        "121.36.88.10",
                        40,
                        "GPSSD",
                        "cloud-existing-key",
                        "cloud-vpc-existing-01",
                        "cloud-subnet-existing-01",
                        "cloud-sg-existing-01",
                        Map.of("env", "adopted", "source", "huaweicloud")
                )
        );
    }

    @Override
    public EcsCreateOutcome createInstance(EcsCreateSpec spec) {
        simulateDelay();
        if (spec.instanceName() != null && spec.instanceName().contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud ECS API error");
        }
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String cloudInstanceId = "mock-ecs-" + suffix;
        String cloudJobId = "mock-job-" + suffix;
        int hostOctet = ThreadLocalRandom.current().nextInt(10, 250);
        String privateIp = "192.168.10." + hostOctet;
        instanceStatuses.put(cloudInstanceId, "RUNNING");
        return new EcsCreateOutcome(cloudInstanceId, cloudJobId, privateIp, "RUNNING");
    }

    @Override
    public void startInstance(String cloudInstanceId) {
        simulateDelay();
        instanceStatuses.put(cloudInstanceId, "RUNNING");
    }

    @Override
    public void stopInstance(String cloudInstanceId) {
        simulateDelay();
        instanceStatuses.put(cloudInstanceId, "STOPPED");
    }

    @Override
    public void rebootInstance(String cloudInstanceId) {
        rebootServer(cloudInstanceId, "SOFT");
    }

    @Override
    public String rebootServer(String cloudInstanceId, String rebootType) {
        simulateDelay();
        checkFailHook(cloudInstanceId, "Simulated Huawei Cloud ECS reboot error");
        instanceStatuses.put(cloudInstanceId, "RUNNING");
        return "mock-job-reboot-" + shortId();
    }

    @Override
    public List<ResizeFlavorCandidate> listResizeFlavors(String cloudInstanceId, String currentFlavorId) {
        checkFailHook(cloudInstanceId, "Simulated Huawei Cloud listResizeFlavors error");
        return HuaweiFlavorCatalog.OFFICIAL_FLAVORS.stream()
                .map(f -> new ResizeFlavorCandidate(f.flavorId(), f.name(), f.vcpu(), f.memoryGb(), false))
                .toList();
    }

    @Override
    public String resizeServer(String cloudInstanceId, String targetFlavorId, String mode) {
        simulateDelay();
        checkFailHook(cloudInstanceId, "Simulated Huawei Cloud ECS resize error");
        instanceStatuses.put(cloudInstanceId, "STOPPED");
        return "mock-job-resize-" + shortId();
    }

    @Override
    public String reinstallServerOs(String cloudInstanceId,
                                    String authType,
                                    String adminPass,
                                    String keypairCloudName,
                                    String userDataBase64) {
        simulateDelay();
        checkFailHook(cloudInstanceId, "Simulated Huawei Cloud ECS reinstall OS error");
        instanceStatuses.put(cloudInstanceId, "RUNNING");
        return "mock-job-reinstall-" + shortId();
    }

    @Override
    public String changeServerOs(String cloudInstanceId,
                                 String imageId,
                                 String authType,
                                 String adminPass,
                                 String keypairCloudName,
                                 String userDataBase64) {
        simulateDelay();
        checkFailHook(cloudInstanceId, "Simulated Huawei Cloud ECS change OS error");
        instanceStatuses.put(cloudInstanceId, "RUNNING");
        return "mock-job-changeos-" + shortId();
    }

    @Override
    public void resetPassword(String cloudInstanceId, String newPassword) {
        simulateDelay();
        checkFailHook(cloudInstanceId, "Simulated Huawei Cloud ECS reset password error");
        if (newPassword == null || newPassword.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "新密码不能为空");
        }
    }

    private void checkFailHook(String cloudInstanceId, String message) {
        if (cloudInstanceId != null && cloudInstanceId.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, message);
        }
    }

    private String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    @Override
    public void deleteInstance(String cloudInstanceId) {
        simulateDelay();
        if (cloudInstanceId != null && cloudInstanceId.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud ECS delete error");
        }
        instanceStatuses.remove(cloudInstanceId);
    }

    @Override
    public String queryInstanceStatus(String cloudInstanceId) {
        return instanceStatuses.getOrDefault(cloudInstanceId, "RUNNING");
    }

    @Override
    public String syncInstanceStatus(String cloudInstanceId, String currentLocalStatus) {
        if (cloudInstanceId != null && cloudInstanceId.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud ECS status query error");
        }
        if (cloudInstanceId != null && cloudInstanceId.contains("drift-stopped")) {
            return "STOPPED";
        }
        if (cloudInstanceId != null && cloudInstanceId.contains("drift-running")) {
            return "RUNNING";
        }
        return StringUtils.hasText(currentLocalStatus) ? currentLocalStatus : queryInstanceStatus(cloudInstanceId);
    }

    @Override
    public void syncInstanceTags(String cloudInstanceId, Map<String, String> tags) {
        if (cloudInstanceId != null && cloudInstanceId.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud ECS tag sync error");
        }
    }

    private void simulateDelay() {
        long delayMs = cloudProperties.getMock() != null ? cloudProperties.getMock().getAsyncDelayMs() : 0L;
        if (delayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
