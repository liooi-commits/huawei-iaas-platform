package com.biyelunwen.iaas.cloud;

import java.util.List;

public interface CloudEvsClient {

    String providerMode();

    default String probeConnectivity() {
        return "EVS adapter ready (" + providerMode() + ")";
    }

    String createVolume(EvsCreateSpec spec);

    void attachVolume(String cloudVolumeId, String cloudServerId, String deviceName);

    void detachVolume(String cloudVolumeId, String cloudServerId);

    void deleteVolume(String cloudVolumeId);

    default void resizeVolume(String cloudVolumeId, int newSizeGb) {
        throw new UnsupportedOperationException("Resize volume not supported by this EVS adapter");
    }

    default String createSnapshot(String cloudVolumeId, String name, String description, boolean force) {
        throw new UnsupportedOperationException("Create snapshot not supported by this EVS adapter");
    }

    default void rollbackSnapshot(String cloudSnapshotId, String cloudVolumeId) {
        throw new UnsupportedOperationException("Rollback snapshot not supported by this EVS adapter");
    }

    default void deleteSnapshot(String cloudSnapshotId) {
        throw new UnsupportedOperationException("Delete snapshot not supported by this EVS adapter");
    }

    default List<CloudVolumeSnapshot> listCloudVolumes() {
        return List.of();
    }

    record EvsCreateSpec(
            String volumeName,
            String volumeType,
            int sizeGb,
            String availabilityZone
    ) {
    }

    record CloudVolumeSnapshot(
            String cloudVolumeId,
            String name,
            String volumeType,
            int sizeGb,
            String availabilityZone,
            String status,
            String attachedServerCloudId,
            String deviceName
    ) {
    }
}
