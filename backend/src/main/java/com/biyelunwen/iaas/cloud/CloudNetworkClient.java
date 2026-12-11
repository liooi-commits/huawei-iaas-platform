package com.biyelunwen.iaas.cloud;

import java.util.List;

public interface CloudNetworkClient {

    String providerMode();

    default String probeConnectivity() {
        return "VPC/EIP adapter ready (" + providerMode() + ")";
    }

    String createVpc(String vpcName, String cidrBlock, String region);

    void deleteVpc(String cloudVpcId);

    String createSubnet(String cloudVpcId, String subnetName, String cidrBlock, String gatewayIp, String availabilityZone);

    void deleteSubnet(String cloudVpcId, String cloudSubnetId);

    String createSecurityGroup(String sgName, String cloudVpcId, String description);

    void deleteSecurityGroup(String cloudSgId);

    String createSecurityGroupRule(SgRuleSpec spec);

    void deleteSecurityGroupRule(String cloudRuleId);

    EipAllocateOutcome allocateEip(int bandwidthMbps, String chargeMode, String region);

    void bindEip(String cloudEipId, String cloudServerId);

    void unbindEip(String cloudEipId);

    void releaseEip(String cloudEipId);

    default List<CloudVpcSnapshot> listCloudVpcs() {
        return List.of();
    }

    default List<CloudSubnetSnapshot> listCloudSubnets() {
        return List.of();
    }

    default List<CloudSecurityGroupSnapshot> listCloudSecurityGroups() {
        return List.of();
    }

    default List<CloudEipSnapshot> listCloudEips() {
        return List.of();
    }

    record SgRuleSpec(
            String cloudSgId,
            String direction,
            String ethertype,
            String protocol,
            String portRange,
            String remoteIpPrefix,
            String action
    ) {
        public SgRuleSpec(
                String cloudSgId,
                String direction,
                String ethertype,
                String protocol,
                String portRange,
                String remoteIpPrefix) {
            this(cloudSgId, direction, ethertype, protocol, portRange, remoteIpPrefix, "allow");
        }
    }

    record EipAllocateOutcome(String cloudEipId, String publicIp) {
    }

    record CloudVpcSnapshot(
            String cloudVpcId,
            String vpcName,
            String cidrBlock,
            String region,
            String status
    ) {
    }

    record CloudSubnetSnapshot(
            String cloudSubnetId,
            String cloudVpcId,
            String subnetName,
            String cidrBlock,
            String gatewayIp,
            String availabilityZone,
            String status
    ) {
    }

    record CloudSecurityGroupSnapshot(
            String cloudSgId,
            String cloudVpcId,
            String sgName,
            String description
    ) {
    }

    record CloudEipSnapshot(
            String cloudEipId,
            String publicIp,
            int bandwidthMbps,
            String chargeMode,
            String status,
            String boundServerCloudId
    ) {
    }
}
