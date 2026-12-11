package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.dto.SecurityGroupRuleCreateRequest;
import com.biyelunwen.iaas.entity.CloudSecurityGroup;
import com.biyelunwen.iaas.entity.CloudSecurityGroupRule;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupRuleMapper;
import com.biyelunwen.iaas.mapper.CloudVpcMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.SecurityGroupRuleVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SecurityGroupServiceTest {

    @Mock
    private CloudSecurityGroupMapper sgMapper;
    @Mock
    private CloudSecurityGroupRuleMapper ruleMapper;
    @Mock
    private CloudVpcMapper vpcMapper;
    @Mock
    private SysUserMapper userMapper;
    @Mock
    private CloudNetworkClient cloudNetworkClient;

    private SecurityGroupService sgService;

    @BeforeEach
    void setUp() {
        sgService = new SecurityGroupService(sgMapper, ruleMapper, vpcMapper, userMapper, cloudNetworkClient);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void validatesRuleFieldsAndEnforcesOwnership() {
        CloudSecurityGroup ownSg = new CloudSecurityGroup();
        ownSg.setId(5L);
        ownSg.setUserId(2L);
        ownSg.setCloudSgId("mock-sg-5");
        when(sgMapper.selectById(5L)).thenReturn(ownSg);

        // Cross-user rejected with 403
        setSession(3L, "other-student", "USER");
        assertThatThrownBy(() -> sgService.listRules(5L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);

        setSession(2L, "student01", "USER");

        // Invalid direction -> 400
        SecurityGroupRuleCreateRequest badDir = ruleReq("BOTH", "TCP", "80", "0.0.0.0/0");
        assertThatThrownBy(() -> sgService.addRule(5L, badDir))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);

        // Invalid port range -> 400
        SecurityGroupRuleCreateRequest badPort = ruleReq("INGRESS", "TCP", "9000-8000", "0.0.0.0/0");
        assertThatThrownBy(() -> sgService.addRule(5L, badPort))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);

        // Invalid CIDR -> 400
        SecurityGroupRuleCreateRequest badCidr = ruleReq("INGRESS", "TCP", "22", "10.0.0.1/24");
        assertThatThrownBy(() -> sgService.addRule(5L, badCidr))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);

        // Valid rule succeeds
        when(cloudNetworkClient.createSecurityGroupRule(any())).thenReturn("mock-sgr-10");
        SecurityGroupRuleCreateRequest okRule = ruleReq("INGRESS", "TCP", "8080-8090", "192.168.0.0/16");
        SecurityGroupRuleVO created = sgService.addRule(5L, okRule);
        assertThat(created.getCloudRuleId()).isEqualTo("mock-sgr-10");
        assertThat(created.getPortRange()).isEqualTo("8080-8090");

        // Deleting rule belonging to a different SG -> 404
        CloudSecurityGroupRule wrongParentRule = new CloudSecurityGroupRule();
        wrongParentRule.setId(99L);
        wrongParentRule.setSgId(88L);
        when(ruleMapper.selectById(99L)).thenReturn(wrongParentRule);
        assertThatThrownBy(() -> sgService.deleteRule(5L, 99L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(404);

        // Deleting own rule succeeds
        CloudSecurityGroupRule ownRule = new CloudSecurityGroupRule();
        ownRule.setId(100L);
        ownRule.setSgId(5L);
        ownRule.setCloudRuleId("mock-sgr-10");
        when(ruleMapper.selectById(100L)).thenReturn(ownRule);
        sgService.deleteRule(5L, 100L);
        verify(cloudNetworkClient).deleteSecurityGroupRule("mock-sgr-10");
        verify(ruleMapper).deleteById(100L);
    }

    private SecurityGroupRuleCreateRequest ruleReq(String dir, String proto, String port, String cidr) {
        SecurityGroupRuleCreateRequest req = new SecurityGroupRuleCreateRequest();
        req.setDirection(dir);
        req.setProtocol(proto);
        req.setPortRange(port);
        req.setRemoteCidr(cidr);
        return req;
    }

    private void setSession(Long userId, String username, String roleCode) {
        UserContextHolder.set(UserSession.builder()
                .userId(userId)
                .username(username)
                .roleCode(roleCode)
                .build());
    }
}
