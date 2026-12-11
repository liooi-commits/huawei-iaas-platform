package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.SubnetCreateRequest;
import com.biyelunwen.iaas.dto.VpcCreateRequest;
import com.biyelunwen.iaas.entity.CloudSubnet;
import com.biyelunwen.iaas.entity.CloudVpc;
import com.biyelunwen.iaas.mapper.CloudSubnetMapper;
import com.biyelunwen.iaas.mapper.CloudVpcMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.CidrUtils;
import com.biyelunwen.iaas.vo.SubnetVO;
import com.biyelunwen.iaas.vo.VpcVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VpcAndCidrTest {

    @Mock
    private CloudVpcMapper cloudVpcMapper;
    @Mock
    private CloudSubnetMapper cloudSubnetMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private CloudNetworkClient cloudNetworkClient;

    private VpcNetworkService vpcNetworkService;

    @BeforeEach
    void setUp() {
        vpcNetworkService = new VpcNetworkService(
                cloudVpcMapper,
                cloudSubnetMapper,
                sysUserMapper,
                cloudNetworkClient,
                new CloudProperties()
        );
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void cidrUtilsValidatesPrivateCidrContainmentOverlapAndGateway() {
        assertThat(CidrUtils.isPrivateVpcCidr("10.0.0.0/16")).isTrue();
        assertThat(CidrUtils.isPrivateVpcCidr("172.16.0.0/12")).isTrue();
        assertThat(CidrUtils.isPrivateVpcCidr("192.168.0.0/16")).isTrue();
        assertThat(CidrUtils.isPrivateVpcCidr("8.8.8.0/24")).isFalse();
        assertThat(CidrUtils.isPrivateVpcCidr("192.168.1.5/24")).isFalse();
        assertThat(CidrUtils.isPrivateVpcCidr("192.168.0.0/28")).isFalse();

        assertThat(CidrUtils.isSubnetContainedInVpc("192.168.1.0/24", "192.168.0.0/16")).isTrue();
        assertThat(CidrUtils.isSubnetContainedInVpc("10.0.1.0/24", "192.168.0.0/16")).isFalse();

        assertThat(CidrUtils.cidrsOverlap("192.168.1.0/24", "192.168.1.0/25")).isTrue();
        assertThat(CidrUtils.cidrsOverlap("192.168.1.0/24", "192.168.2.0/24")).isFalse();

        assertThat(CidrUtils.isValidGatewayInSubnet("192.168.1.1", "192.168.1.0/24")).isTrue();
        assertThat(CidrUtils.isValidGatewayInSubnet("192.168.1.0", "192.168.1.0/24")).isFalse();
        assertThat(CidrUtils.isValidGatewayInSubnet("192.168.1.255", "192.168.1.0/24")).isFalse();
        assertThat(CidrUtils.isValidGatewayInSubnet("192.168.2.1", "192.168.1.0/24")).isFalse();
    }

    @Test
    void createVpcAndSubnetValidatesCidrOverlapGatewayAndNonEmptyDelete() {
        setSession(2L, "student01", "USER");

        VpcCreateRequest badVpc = new VpcCreateRequest();
        badVpc.setVpcName("public-vpc");
        badVpc.setCidrBlock("8.8.0.0/16");
        assertThatThrownBy(() -> vpcNetworkService.createVpc(badVpc))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);

        VpcCreateRequest okVpc = new VpcCreateRequest();
        okVpc.setVpcName("lab-vpc");
        okVpc.setCidrBlock("192.168.0.0/16");
        when(cloudNetworkClient.createVpc("lab-vpc", "192.168.0.0/16", "cn-north-4")).thenReturn("mock-vpc-1");
        VpcVO createdVpc = vpcNetworkService.createVpc(okVpc);
        assertThat(createdVpc.getCloudVpcId()).isEqualTo("mock-vpc-1");

        CloudVpc parentVpc = new CloudVpc();
        parentVpc.setId(1L);
        parentVpc.setUserId(2L);
        parentVpc.setCloudVpcId("mock-vpc-1");
        parentVpc.setVpcName("lab-vpc");
        parentVpc.setCidrBlock("192.168.0.0/16");
        parentVpc.setRegion("cn-north-4");
        when(cloudVpcMapper.selectById(1L)).thenReturn(parentVpc);

        // Out-of-range subnet CIDR -> 400
        SubnetCreateRequest outSubnet = new SubnetCreateRequest();
        outSubnet.setVpcId(1L);
        outSubnet.setSubnetName("bad-sub");
        outSubnet.setCidrBlock("10.0.1.0/24");
        outSubnet.setGatewayIp("10.0.1.1");
        assertThatThrownBy(() -> vpcNetworkService.createSubnet(outSubnet))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);

        // Overlapping subnet -> 409
        CloudSubnet existing = new CloudSubnet();
        existing.setId(10L);
        existing.setCidrBlock("192.168.1.0/24");
        when(cloudSubnetMapper.selectList(any())).thenReturn(List.of(existing));

        SubnetCreateRequest overlapSubnet = new SubnetCreateRequest();
        overlapSubnet.setVpcId(1L);
        overlapSubnet.setSubnetName("overlap-sub");
        overlapSubnet.setCidrBlock("192.168.1.0/25");
        overlapSubnet.setGatewayIp("192.168.1.1");
        assertThatThrownBy(() -> vpcNetworkService.createSubnet(overlapSubnet))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);

        // Invalid gateway (broadcast address) -> 400
        SubnetCreateRequest badGwSubnet = new SubnetCreateRequest();
        badGwSubnet.setVpcId(1L);
        badGwSubnet.setSubnetName("badgw-sub");
        badGwSubnet.setCidrBlock("192.168.2.0/24");
        badGwSubnet.setGatewayIp("192.168.2.255");
        assertThatThrownBy(() -> vpcNetworkService.createSubnet(badGwSubnet))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);

        // Valid subnet creation
        SubnetCreateRequest okSubnet = new SubnetCreateRequest();
        okSubnet.setVpcId(1L);
        okSubnet.setSubnetName("app-sub");
        okSubnet.setCidrBlock("192.168.2.0/24");
        okSubnet.setGatewayIp("192.168.2.1");
        when(cloudNetworkClient.createSubnet("mock-vpc-1", "app-sub", "192.168.2.0/24", "192.168.2.1", "cn-north-4a"))
                .thenReturn("mock-subnet-2");
        SubnetVO subVo = vpcNetworkService.createSubnet(okSubnet);
        assertThat(subVo.getCloudSubnetId()).isEqualTo("mock-subnet-2");

        // Non-empty VPC delete rejected with 409
        when(cloudSubnetMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> vpcNetworkService.deleteVpc(1L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);
        verify(cloudNetworkClient, never()).deleteVpc(any());
    }

    @Test
    void crossUserVpcAccessRejectedWith403() {
        setSession(2L, "student01", "USER");
        CloudVpc otherVpc = new CloudVpc();
        otherVpc.setId(9L);
        otherVpc.setUserId(1L);
        when(cloudVpcMapper.selectById(9L)).thenReturn(otherVpc);

        assertThatThrownBy(() -> vpcNetworkService.deleteVpc(9L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);
    }

    private void setSession(Long userId, String username, String roleCode) {
        UserContextHolder.set(UserSession.builder()
                .userId(userId)
                .username(username)
                .roleCode(roleCode)
                .build());
    }
}
