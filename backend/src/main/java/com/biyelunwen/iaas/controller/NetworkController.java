package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.EipAllocateRequest;
import com.biyelunwen.iaas.dto.EipBindRequest;
import com.biyelunwen.iaas.dto.SecurityGroupCreateRequest;
import com.biyelunwen.iaas.dto.SecurityGroupRuleCreateRequest;
import com.biyelunwen.iaas.dto.SubnetCreateRequest;
import com.biyelunwen.iaas.dto.VpcCreateRequest;
import com.biyelunwen.iaas.security.RequirePermissions;
import com.biyelunwen.iaas.service.EipService;
import com.biyelunwen.iaas.service.SecurityGroupService;
import com.biyelunwen.iaas.service.VpcNetworkService;
import com.biyelunwen.iaas.vo.EipVO;
import com.biyelunwen.iaas.vo.SecurityGroupRuleTemplateVO;
import com.biyelunwen.iaas.vo.SecurityGroupRuleVO;
import com.biyelunwen.iaas.vo.SecurityGroupVO;
import com.biyelunwen.iaas.vo.SubnetVO;
import com.biyelunwen.iaas.vo.VpcVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/network")
@RequirePermissions({"network:manage"})
@RequiredArgsConstructor
public class NetworkController {

    private final VpcNetworkService vpcNetworkService;
    private final SecurityGroupService securityGroupService;
    private final EipService eipService;

    // ==================== VPC ====================

    @GetMapping("/vpcs")
    public Result<PageResult<VpcVO>> listVpcs(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String keyword) {
        return Result.ok(vpcNetworkService.listVpcs(page, size, keyword));
    }

    @PostMapping("/vpcs")
    @AuditLog(module = "NETWORK", action = "CREATE_VPC")
    public Result<VpcVO> createVpc(@Valid @RequestBody VpcCreateRequest request) {
        return Result.ok(vpcNetworkService.createVpc(request));
    }

    @DeleteMapping("/vpcs/{id}")
    @AuditLog(module = "NETWORK", action = "DELETE_VPC")
    public Result<Void> deleteVpc(@PathVariable Long id) {
        vpcNetworkService.deleteVpc(id);
        return Result.ok();
    }

    // ==================== Subnet ====================

    @GetMapping("/subnets")
    public Result<PageResult<SubnetVO>> listSubnets(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) Long vpcId,
            @RequestParam(required = false) String keyword) {
        return Result.ok(vpcNetworkService.listSubnets(page, size, vpcId, keyword));
    }

    @PostMapping("/subnets")
    @AuditLog(module = "NETWORK", action = "CREATE_SUBNET")
    public Result<SubnetVO> createSubnet(@Valid @RequestBody SubnetCreateRequest request) {
        return Result.ok(vpcNetworkService.createSubnet(request));
    }

    @DeleteMapping("/subnets/{id}")
    @AuditLog(module = "NETWORK", action = "DELETE_SUBNET")
    public Result<Void> deleteSubnet(@PathVariable Long id) {
        vpcNetworkService.deleteSubnet(id);
        return Result.ok();
    }

    // ==================== Security Group & Rules ====================

    @GetMapping("/security-groups")
    public Result<PageResult<SecurityGroupVO>> listSecurityGroups(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String keyword) {
        return Result.ok(securityGroupService.listSecurityGroups(page, size, keyword));
    }

    @GetMapping("/security-groups/rule-templates")
    public Result<List<SecurityGroupRuleTemplateVO>> listRuleTemplates() {
        return Result.ok(securityGroupService.listRuleTemplates());
    }

    @PostMapping("/security-groups")
    @AuditLog(module = "NETWORK", action = "CREATE_SECURITY_GROUP")
    public Result<SecurityGroupVO> createSecurityGroup(@Valid @RequestBody SecurityGroupCreateRequest request) {
        return Result.ok(securityGroupService.createSecurityGroup(request));
    }

    @DeleteMapping("/security-groups/{id}")
    @AuditLog(module = "NETWORK", action = "DELETE_SECURITY_GROUP")
    public Result<Void> deleteSecurityGroup(@PathVariable Long id) {
        securityGroupService.deleteSecurityGroup(id);
        return Result.ok();
    }

    @GetMapping("/security-groups/{sgId}/rules")
    public Result<List<SecurityGroupRuleVO>> listRules(@PathVariable Long sgId) {
        return Result.ok(securityGroupService.listRules(sgId));
    }

    @PostMapping("/security-groups/{sgId}/rules")
    @AuditLog(module = "NETWORK", action = "ADD_SG_RULE")
    public Result<SecurityGroupRuleVO> addRule(
            @PathVariable Long sgId,
            @Valid @RequestBody SecurityGroupRuleCreateRequest request) {
        return Result.ok(securityGroupService.addRule(sgId, request));
    }

    @DeleteMapping("/security-groups/{sgId}/rules/{ruleId}")
    @AuditLog(module = "NETWORK", action = "DELETE_SG_RULE")
    public Result<Void> deleteRule(@PathVariable Long sgId, @PathVariable Long ruleId) {
        securityGroupService.deleteRule(sgId, ruleId);
        return Result.ok();
    }

    // ==================== Elastic IP ====================

    @GetMapping("/eips")
    public Result<PageResult<EipVO>> listEips(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status) {
        return Result.ok(eipService.listEips(page, size, keyword, status));
    }

    @PostMapping("/eips")
    @AuditLog(module = "NETWORK", action = "ALLOCATE_EIP")
    public Result<EipVO> allocateEip(@Valid @RequestBody EipAllocateRequest request) {
        return Result.ok(eipService.allocateEip(request));
    }

    @PostMapping({"/eips/{id}/associate", "/eips/{id}/bind"})
    @AuditLog(module = "NETWORK", action = "BIND_EIP")
    public Result<EipVO> bindEip(@PathVariable Long id, @Valid @RequestBody EipBindRequest request) {
        return Result.ok(eipService.bindEip(id, request));
    }

    @PostMapping({"/eips/{id}/disassociate", "/eips/{id}/unbind"})
    @AuditLog(module = "NETWORK", action = "UNBIND_EIP")
    public Result<EipVO> unbindEip(@PathVariable Long id) {
        return Result.ok(eipService.unbindEip(id));
    }

    @DeleteMapping("/eips/{id}")
    @AuditLog(module = "NETWORK", action = "RELEASE_EIP")
    public Result<Void> releaseEip(@PathVariable Long id) {
        eipService.releaseEip(id);
        return Result.ok();
    }
}
