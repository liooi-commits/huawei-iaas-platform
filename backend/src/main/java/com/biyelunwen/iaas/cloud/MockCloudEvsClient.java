package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockCloudEvsClient implements CloudEvsClient {

    @Override
    public String providerMode() {
        return "mock";
    }

    @Override
    public String createVolume(EvsCreateSpec spec) {
        if (spec.volumeName() != null && spec.volumeName().contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud EVS API error");
        }
        return "mock-evs-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    @Override
    public void attachVolume(String cloudVolumeId, String cloudServerId, String deviceName) {
        if (cloudVolumeId != null && cloudVolumeId.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud EVS attach error");
        }
    }

    @Override
    public void detachVolume(String cloudVolumeId, String cloudServerId) {
        if (cloudVolumeId != null && cloudVolumeId.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud EVS detach error");
        }
    }

    @Override
    public void deleteVolume(String cloudVolumeId) {
        if (cloudVolumeId != null && cloudVolumeId.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud EVS delete error");
        }
    }

    @Override
    public void resizeVolume(String cloudVolumeId, int newSizeGb) {
        if (newSizeGb < 10) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "目标容量不能小于 10 GB");
        }
        if (cloudVolumeId != null && cloudVolumeId.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud EVS resize error");
        }
    }

    @Override
    public String createSnapshot(String cloudVolumeId, String name, String description, boolean force) {
        if ((cloudVolumeId != null && cloudVolumeId.contains("fail-cloud"))
                || (name != null && name.contains("fail-cloud"))) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud EVS create snapshot error");
        }
        return "mock-snap-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    @Override
    public void rollbackSnapshot(String cloudSnapshotId, String cloudVolumeId) {
        if ((cloudSnapshotId != null && cloudSnapshotId.contains("fail-cloud"))
                || (cloudVolumeId != null && cloudVolumeId.contains("fail-cloud"))) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud EVS rollback snapshot error");
        }
    }

    @Override
    public void deleteSnapshot(String cloudSnapshotId) {
        if (cloudSnapshotId != null && cloudSnapshotId.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud EVS delete snapshot error");
        }
    }

    @Override
    public String probeConnectivity() {
        return "Mock EVS 云硬盘适配器就绪（支持挂载/卸载与生命周期模拟）";
    }

    @Override
    public java.util.List<CloudVolumeSnapshot> listCloudVolumes() {
        return java.util.List.of(
                new CloudVolumeSnapshot(
                        "cloud-evs-existing-01",
                        "cloud-existing-data",
                        "GPSSD",
                        100,
                        "cn-north-4a",
                        "IN_USE",
                        "cloud-ecs-existing-01",
                        "/dev/vdb"
                )
        );
    }
}
