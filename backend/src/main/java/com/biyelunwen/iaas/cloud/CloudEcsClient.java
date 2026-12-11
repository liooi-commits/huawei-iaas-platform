package com.biyelunwen.iaas.cloud;

import java.util.List;
import java.util.Map;

public interface CloudEcsClient {

    String providerMode();

    default String probeConnectivity() {
        return "ECS adapter ready (" + providerMode() + ")";
    }

    EcsCreateOutcome createInstance(EcsCreateSpec spec);

    void startInstance(String cloudInstanceId);

    void stopInstance(String cloudInstanceId);

    void rebootInstance(String cloudInstanceId);

    void resetPassword(String cloudInstanceId, String newPassword);

    void deleteInstance(String cloudInstanceId);

    String queryInstanceStatus(String cloudInstanceId);

    default String syncInstanceStatus(String cloudInstanceId, String currentLocalStatus) {
        return queryInstanceStatus(cloudInstanceId);
    }

    default void syncInstanceTags(String cloudInstanceId, Map<String, String> tags) {
    }

    default RemoteConsoleOutcome getRemoteConsole(String cloudInstanceId) {
        throw new UnsupportedOperationException("Remote console not supported by this ECS adapter");
    }

    default List<CloudServerSnapshot> listCloudServers() {
        return List.of();
    }

    default List<ResizeFlavorCandidate> listResizeFlavors(String cloudInstanceId, String currentFlavorId) {
        return List.of();
    }

    default String resizeServer(String cloudInstanceId, String targetFlavorId, String mode) {
        throw new UnsupportedOperationException("Resize server not supported by this ECS adapter");
    }

    default String rebootServer(String cloudInstanceId, String rebootType) {
        rebootInstance(cloudInstanceId);
        return null;
    }

    default String reinstallServerOs(String cloudInstanceId,
                                     String authType,
                                     String adminPass,
                                     String keypairCloudName,
                                     String userDataBase64) {
        throw new UnsupportedOperationException("Reinstall OS not supported by this ECS adapter");
    }

    default String changeServerOs(String cloudInstanceId,
                                  String imageId,
                                  String authType,
                                  String adminPass,
                                  String keypairCloudName,
                                  String userDataBase64) {
        throw new UnsupportedOperationException("Change OS not supported by this ECS adapter");
    }

    record ResizeFlavorCandidate(
            String flavorId,
            String name,
            int vcpu,
            int memoryGb,
            boolean disabled
    ) {
    }

    record RemoteConsoleOutcome(String url, String protocol, String type) {
    }

    record CloudServerSnapshot(
            String cloudInstanceId,
            String name,
            String flavorId,
            int vcpu,
            int memoryGb,
            String imageId,
            String status,
            String privateIp,
            String publicIp,
            int systemDiskGb,
            String systemDiskType,
            String keypairCloudName,
            String vpcCloudId,
            String subnetCloudId,
            String securityGroupCloudId,
            Map<String, String> tags
    ) {
    }

    record EcsCreateSpec(
            String instanceName,
            String region,
            String flavorId,
            String imageId,
            String adminPassword,
            String vpcCloudId,
            String subnetCloudId,
            Integer systemDiskGb,
            String systemDiskType,
            String keypairCloudName,
            String securityGroupCloudId,
            String userDataBase64,
            String authType,
            boolean allocateEip,
            int eipBandwidthMbps,
            String availabilityZone,
            Map<String, String> tags
    ) {
        public EcsCreateSpec(
                String instanceName,
                String region,
                String flavorId,
                String imageId,
                String adminPassword,
                String vpcCloudId,
                String subnetCloudId) {
            this(instanceName, region, flavorId, imageId, adminPassword, vpcCloudId, subnetCloudId,
                    40, "GPSSD", null, null, null, "PASSWORD", false, 5, null, null);
        }

        public EcsCreateSpec(
                String instanceName,
                String region,
                String flavorId,
                String imageId,
                String adminPassword,
                String vpcCloudId,
                String subnetCloudId,
                Integer systemDiskGb,
                String systemDiskType) {
            this(instanceName, region, flavorId, imageId, adminPassword, vpcCloudId, subnetCloudId,
                    systemDiskGb, systemDiskType, null, null, null, "PASSWORD", false, 5, null, null);
        }

        public EcsCreateSpec(
                String instanceName,
                String region,
                String flavorId,
                String imageId,
                String adminPassword,
                String vpcCloudId,
                String subnetCloudId,
                Integer systemDiskGb,
                String systemDiskType,
                String keypairCloudName,
                String securityGroupCloudId,
                String userDataBase64,
                String authType,
                boolean allocateEip,
                int eipBandwidthMbps) {
            this(instanceName, region, flavorId, imageId, adminPassword, vpcCloudId, subnetCloudId,
                    systemDiskGb, systemDiskType, keypairCloudName, securityGroupCloudId,
                    userDataBase64, authType, allocateEip, eipBandwidthMbps, null, null);
        }
    }

    record EcsCreateOutcome(
            String cloudInstanceId,
            String cloudJobId,
            String privateIp,
            String status
    ) {
    }
}
