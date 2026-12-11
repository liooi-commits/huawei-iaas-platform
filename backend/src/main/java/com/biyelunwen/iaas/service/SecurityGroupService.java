package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.dto.SecurityGroupCreateRequest;
import com.biyelunwen.iaas.dto.SecurityGroupRuleCreateRequest;
import com.biyelunwen.iaas.entity.CloudSecurityGroup;
import com.biyelunwen.iaas.entity.CloudSecurityGroupRule;
import com.biyelunwen.iaas.entity.CloudVpc;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupMapper;
import com.biyelunwen.iaas.mapper.CloudSecurityGroupRuleMapper;
import com.biyelunwen.iaas.mapper.CloudVpcMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.CidrUtils;
import com.biyelunwen.iaas.util.SecurityGroupRiskUtils;
import com.biyelunwen.iaas.vo.SecurityGroupRuleTemplateVO;
import com.biyelunwen.iaas.vo.SecurityGroupRuleVO;
import com.biyelunwen.iaas.vo.SecurityGroupVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class SecurityGroupService {

    private static final Set<String> VALID_DIRECTIONS = Set.of("INGRESS", "EGRESS");
    private static final Set<String> VALID_PROTOCOLS = Set.of("TCP", "UDP", "ICMP", "ANY");

    private final CloudSecurityGroupMapper securityGroupMapper;
    private final CloudSecurityGroupRuleMapper securityGroupRuleMapper;
    private final CloudVpcMapper cloudVpcMapper;
    private final SysUserMapper sysUserMapper;
    private final CloudNetworkClient cloudNetworkClient;

    public PageResult<SecurityGroupVO> listSecurityGroups(long page, long size, String keyword) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<CloudSecurityGroup> wrapper = new LambdaQueryWrapper<>();
        if (!isAdmin) {
            wrapper.eq(CloudSecurityGroup::getUserId, currentUser.getUserId());
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.like(CloudSecurityGroup::getSgName, keyword.trim());
        }
        wrapper.orderByDesc(CloudSecurityGroup::getCreatedAt, CloudSecurityGroup::getId);

        Page<CloudSecurityGroup> dbPage = securityGroupMapper.selectPage(new Page<>(page, size), wrapper);
        List<CloudSecurityGroup> groups = dbPage.getRecords();
        Map<Long, String> usernames = resolveUsernames(groups);
        Map<Long, String> vpcNames = resolveVpcNames(groups);
        Map<Long, Integer> ruleCounts = resolveRuleCounts(groups);
        Map<Long, Integer> highRiskCounts = resolveHighRiskRuleCounts(groups);

        List<SecurityGroupVO> records = groups.stream()
                .map(sg -> toGroupVO(
                        sg,
                        usernames.get(sg.getUserId()),
                        sg.getVpcId() != null ? vpcNames.get(sg.getVpcId()) : null,
                        ruleCounts.getOrDefault(sg.getId(), 0),
                        highRiskCounts.getOrDefault(sg.getId(), 0)
                ))
                .toList();

        return new PageResult<>(records, dbPage.getTotal(), dbPage.getCurrent(), dbPage.getSize());
    }

    public SecurityGroupVO createSecurityGroup(SecurityGroupCreateRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        String cloudVpcId = null;
        String vpcName = null;
        if (request.getVpcId() != null) {
            CloudVpc vpc = cloudVpcMapper.selectById(request.getVpcId());
            if (vpc == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "关联 VPC 不存在");
            }
            if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                    && !currentUser.getUserId().equals(vpc.getUserId())) {
                throw new BusinessException(ErrorCode.FORBIDDEN, "无权关联其他用户的 VPC");
            }
            cloudVpcId = vpc.getCloudVpcId();
            vpcName = vpc.getVpcName();
        }

        String sgName = request.getSgName().trim();
        String description = StringUtils.hasText(request.getDescription()) ? request.getDescription().trim() : null;
        String cloudSgId = cloudNetworkClient.createSecurityGroup(sgName, cloudVpcId, description);

        LocalDateTime now = LocalDateTime.now();
        CloudSecurityGroup sg = new CloudSecurityGroup();
        sg.setUserId(currentUser.getUserId());
        sg.setCloudSgId(cloudSgId);
        sg.setSgName(sgName);
        sg.setVpcId(request.getVpcId());
        sg.setDescription(description);
        sg.setCreatedAt(now);
        sg.setUpdatedAt(now);
        securityGroupMapper.insert(sg);

        return toGroupVO(sg, currentUser.getUsername(), vpcName, 0);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteSecurityGroup(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudSecurityGroup sg = requireAccessibleGroup(currentUser, id);

        cloudNetworkClient.deleteSecurityGroup(sg.getCloudSgId());
        securityGroupRuleMapper.delete(
                new LambdaQueryWrapper<CloudSecurityGroupRule>().eq(CloudSecurityGroupRule::getSgId, id)
        );
        securityGroupMapper.deleteById(id);
    }

    public List<SecurityGroupRuleVO> listRules(Long sgId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        requireAccessibleGroup(currentUser, sgId);

        List<CloudSecurityGroupRule> rules = securityGroupRuleMapper.selectList(
                new LambdaQueryWrapper<CloudSecurityGroupRule>()
                        .eq(CloudSecurityGroupRule::getSgId, sgId)
                        .orderByAsc(CloudSecurityGroupRule::getPriority, CloudSecurityGroupRule::getId)
        );
        return rules.stream().map(this::toRuleVO).toList();
    }

    public SecurityGroupRuleVO addRule(Long sgId, SecurityGroupRuleCreateRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudSecurityGroup sg = requireAccessibleGroup(currentUser, sgId);

        String direction = request.getDirection().trim().toUpperCase();
        if (!VALID_DIRECTIONS.contains(direction)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "规则方向仅支持 INGRESS 或 EGRESS");
        }

        String protocol = request.getProtocol().trim().toUpperCase();
        if (!VALID_PROTOCOLS.contains(protocol)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "协议类型仅支持 TCP / UDP / ICMP / ANY");
        }

        if (!CidrUtils.isValidPortRange(protocol, request.getPortRange())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "端口范围格式非法（TCP/UDP 需为 1-65535、min-max 或 ALL）");
        }

        String remoteCidr = request.getRemoteCidr().trim();
        if (!CidrUtils.isValidCidr(remoteCidr)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "远端 CIDR 格式非法: " + remoteCidr);
        }

        String portRange = ("ANY".equals(protocol) || "ICMP".equals(protocol) || !StringUtils.hasText(request.getPortRange()))
                ? "ALL"
                : request.getPortRange().trim().toUpperCase();
        String ethertype = StringUtils.hasText(request.getEthertype()) ? request.getEthertype().trim() : "IPv4";
        String action = StringUtils.hasText(request.getAction()) ? request.getAction().trim().toLowerCase() : "allow";
        int priority = request.getPriority() != null ? request.getPriority() : 1;

        String cloudRuleId = cloudNetworkClient.createSecurityGroupRule(
                new CloudNetworkClient.SgRuleSpec(
                        sg.getCloudSgId(),
                        direction.toLowerCase(),
                        ethertype,
                        protocol.toLowerCase(),
                        portRange,
                        remoteCidr,
                        action
                )
        );

        CloudSecurityGroupRule rule = new CloudSecurityGroupRule();
        rule.setSgId(sgId);
        rule.setCloudRuleId(cloudRuleId);
        rule.setDirection(direction);
        rule.setEthertype(ethertype);
        rule.setProtocol(protocol);
        rule.setPortRange(portRange);
        rule.setRemoteIpPrefix(remoteCidr);
        rule.setAction(action);
        rule.setPriority(priority);
        rule.setCreatedAt(LocalDateTime.now());
        securityGroupRuleMapper.insert(rule);

        return toRuleVO(rule);
    }

    public void deleteRule(Long sgId, Long ruleId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        requireAccessibleGroup(currentUser, sgId);

        CloudSecurityGroupRule rule = securityGroupRuleMapper.selectById(ruleId);
        if (rule == null || !sgId.equals(rule.getSgId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "安全组规则不存在");
        }

        cloudNetworkClient.deleteSecurityGroupRule(rule.getCloudRuleId());
        securityGroupRuleMapper.deleteById(ruleId);
    }

    private CloudSecurityGroup requireAccessibleGroup(UserSession currentUser, Long sgId) {
        CloudSecurityGroup sg = securityGroupMapper.selectById(sgId);
        if (sg == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "安全组不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(sg.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他用户的安全组");
        }
        return sg;
    }

    private Map<Long, String> resolveUsernames(List<CloudSecurityGroup> groups) {
        if (groups == null || groups.isEmpty()) {
            return Map.of();
        }
        List<Long> userIds = groups.stream().map(CloudSecurityGroup::getUserId).distinct().toList();
        List<SysUser> users = sysUserMapper.selectByIds(userIds);
        if (users == null) {
            return Map.of();
        }
        return users.stream().collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a));
    }

    private Map<Long, String> resolveVpcNames(List<CloudSecurityGroup> groups) {
        if (groups == null || groups.isEmpty()) {
            return Map.of();
        }
        List<Long> vpcIds = groups.stream()
                .map(CloudSecurityGroup::getVpcId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (vpcIds.isEmpty()) {
            return Map.of();
        }
        List<CloudVpc> vpcs = cloudVpcMapper.selectByIds(vpcIds);
        if (vpcs == null) {
            return Map.of();
        }
        return vpcs.stream().collect(Collectors.toMap(CloudVpc::getId, CloudVpc::getVpcName, (a, b) -> a));
    }

    public List<SecurityGroupRuleTemplateVO> listRuleTemplates() {
        return SecurityGroupRiskUtils.RULE_TEMPLATES;
    }

    private Map<Long, Integer> resolveRuleCounts(List<CloudSecurityGroup> groups) {
        if (groups == null || groups.isEmpty()) {
            return Map.of();
        }
        List<Long> sgIds = groups.stream().map(CloudSecurityGroup::getId).toList();
        List<CloudSecurityGroupRule> rules = securityGroupRuleMapper.selectList(
                new LambdaQueryWrapper<CloudSecurityGroupRule>().in(CloudSecurityGroupRule::getSgId, sgIds)
        );
        if (rules == null) {
            return Map.of();
        }
        return rules.stream().collect(Collectors.groupingBy(
                CloudSecurityGroupRule::getSgId,
                Collectors.collectingAndThen(Collectors.counting(), Long::intValue)
        ));
    }

    private Map<Long, Integer> resolveHighRiskRuleCounts(List<CloudSecurityGroup> groups) {
        if (groups == null || groups.isEmpty()) {
            return Map.of();
        }
        List<Long> sgIds = groups.stream().map(CloudSecurityGroup::getId).toList();
        List<CloudSecurityGroupRule> rules = securityGroupRuleMapper.selectList(
                new LambdaQueryWrapper<CloudSecurityGroupRule>().in(CloudSecurityGroupRule::getSgId, sgIds)
        );
        if (rules == null) {
            return Map.of();
        }
        return rules.stream()
                .filter(rule -> "HIGH".equals(SecurityGroupRiskUtils.evaluateRule(rule).riskLevel()))
                .collect(Collectors.groupingBy(
                        CloudSecurityGroupRule::getSgId,
                        Collectors.collectingAndThen(Collectors.counting(), Long::intValue)
                ));
    }

    private SecurityGroupVO toGroupVO(CloudSecurityGroup entity, String ownerUsername, String vpcName, int ruleCount) {
        return toGroupVO(entity, ownerUsername, vpcName, ruleCount, 0);
    }

    private SecurityGroupVO toGroupVO(CloudSecurityGroup entity,
                                      String ownerUsername,
                                      String vpcName,
                                      int ruleCount,
                                      int highRiskRuleCount) {
        return SecurityGroupVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .ownerUsername(ownerUsername)
                .cloudSgId(entity.getCloudSgId())
                .sgName(entity.getSgName())
                .vpcId(entity.getVpcId())
                .vpcName(vpcName)
                .description(entity.getDescription())
                .ruleCount(ruleCount)
                .highRiskRuleCount(highRiskRuleCount)
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private SecurityGroupRuleVO toRuleVO(CloudSecurityGroupRule entity) {
        SecurityGroupRiskUtils.RiskAssessment risk = SecurityGroupRiskUtils.evaluateRule(entity);
        return SecurityGroupRuleVO.builder()
                .id(entity.getId())
                .sgId(entity.getSgId())
                .cloudRuleId(entity.getCloudRuleId())
                .direction(entity.getDirection())
                .ethertype(entity.getEthertype())
                .protocol(entity.getProtocol())
                .portRange(entity.getPortRange())
                .remoteCidr(entity.getRemoteIpPrefix())
                .action(entity.getAction())
                .priority(entity.getPriority())
                .riskLevel(risk.riskLevel())
                .riskMessage(risk.riskMessage())
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
