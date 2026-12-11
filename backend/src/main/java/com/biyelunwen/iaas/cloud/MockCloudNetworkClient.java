package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockCloudNetworkClient implements CloudNetworkClient {

    @Override
    public String providerMode() {
        return "mock";
    }

    @Override
    public String createVpc(String vpcName, String cidrBlock, String region) {
        checkFailHook(vpcName);
        return "mock-vpc-" + shortUuid();
    }

    @Override
    public void deleteVpc(String cloudVpcId) {
        checkFailHook(cloudVpcId);
    }

    @Override
    public String createSubnet(String cloudVpcId, String subnetName, String cidrBlock, String gatewayIp, String availabilityZone) {
        checkFailHook(subnetName);
        return "mock-subnet-" + shortUuid();
    }

    @Override
    public void deleteSubnet(String cloudVpcId, String cloudSubnetId) {
        checkFailHook(cloudSubnetId);
    }

    @Override
    public String createSecurityGroup(String sgName, String cloudVpcId, String description) {
        checkFailHook(sgName);
        checkFailHook(description);
        return "mock-sg-" + shortUuid();
    }

    @Override
    public void deleteSecurityGroup(String cloudSgId) {
        checkFailHook(cloudSgId);
    }

    @Override
    public String createSecurityGroupRule(SgRuleSpec spec) {
        checkFailHook(spec.cloudSgId());
        return "mock-sgr-" + shortUuid();
    }

    @Override
    public void deleteSecurityGroupRule(String cloudRuleId) {
        checkFailHook(cloudRuleId);
    }

    @Override
    public EipAllocateOutcome allocateEip(int bandwidthMbps, String chargeMode, String region) {
        int oct3 = ThreadLocalRandom.current().nextInt(1, 250);
        int oct4 = ThreadLocalRandom.current().nextInt(2, 250);
        return new EipAllocateOutcome("mock-eip-" + shortUuid(), "121.36." + oct3 + "." + oct4);
    }

    @Override
    public void bindEip(String cloudEipId, String cloudServerId) {
        checkFailHook(cloudEipId);
        checkFailHook(cloudServerId);
    }

    @Override
    public void unbindEip(String cloudEipId) {
        checkFailHook(cloudEipId);
    }

    @Override
    public void releaseEip(String cloudEipId) {
        checkFailHook(cloudEipId);
    }

    @Override
    public String probeConnectivity() {
        return "Mock VPC/EIP 网络适配器就绪（支持 RFC1918 VPC、子网、安全组与 EIP）";
    }

    @Override
    public java.util.List<CloudVpcSnapshot> listCloudVpcs() {
        return java.util.List.of(
                new CloudVpcSnapshot("cloud-vpc-existing-01", "cloud-existing-vpc", "10.88.0.0/16", "cn-north-4", "OK")
        );
    }

    @Override
    public java.util.List<CloudSubnetSnapshot> listCloudSubnets() {
        return java.util.List.of(
                new CloudSubnetSnapshot(
                        "cloud-subnet-existing-01", "cloud-vpc-existing-01",
                        "cloud-existing-subnet", "10.88.1.0/24", "10.88.1.1", "cn-north-4a", "ACTIVE"
                )
        );
    }

    @Override
    public java.util.List<CloudSecurityGroupSnapshot> listCloudSecurityGroups() {
        return java.util.List.of(
                new CloudSecurityGroupSnapshot(
                        "cloud-sg-existing-01", "cloud-vpc-existing-01",
                        "cloud-existing-sg", "存量云端默认安全组"
                )
        );
    }

    @Override
    public java.util.List<CloudEipSnapshot> listCloudEips() {
        return java.util.List.of(
                new CloudEipSnapshot(
                        "cloud-eip-existing-01", "121.36.88.10",
                        10, "traffic", "BOUND", "cloud-ecs-existing-01"
                )
        );
    }

    private void checkFailHook(String value) {
        if (value != null && value.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud Network API error");
        }
    }

    private String shortUuid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}
