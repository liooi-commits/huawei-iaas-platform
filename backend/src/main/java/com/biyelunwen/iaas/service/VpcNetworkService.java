package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.SubnetCreateRequest;
import com.biyelunwen.iaas.dto.VpcCreateRequest;
import com.biyelunwen.iaas.entity.CloudSubnet;
import com.biyelunwen.iaas.entity.CloudVpc;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudSubnetMapper;
import com.biyelunwen.iaas.mapper.CloudVpcMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.CidrUtils;
import com.biyelunwen.iaas.vo.SubnetVO;
import com.biyelunwen.iaas.vo.VpcVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class VpcNetworkService {

    private final CloudVpcMapper cloudVpcMapper;
    private final CloudSubnetMapper cloudSubnetMapper;
    private final SysUserMapper sysUserMapper;
    private final CloudNetworkClient cloudNetworkClient;
    private final CloudProperties cloudProperties;

    public PageResult<VpcVO> listVpcs(long page, long size, String keyword) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<CloudVpc> wrapper = new LambdaQueryWrapper<>();
        if (!isAdmin) {
            wrapper.eq(CloudVpc::getUserId, currentUser.getUserId());
        }
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            wrapper.and(w -> w.like(CloudVpc::getVpcName, trimmed)
                    .or().like(CloudVpc::getCidrBlock, trimmed));
        }
        wrapper.orderByDesc(CloudVpc::getCreatedAt, CloudVpc::getId);

        Page<CloudVpc> dbPage = cloudVpcMapper.selectPage(new Page<>(page, size), wrapper);
        List<CloudVpc> vpcs = dbPage.getRecords();
        Map<Long, String> usernameMap = resolveUsernames(vpcs);
        Map<Long, Integer> subnetCounts = resolveSubnetCounts(vpcs);

        List<VpcVO> records = vpcs.stream()
                .map(vpc -> toVpcVO(vpc, usernameMap.get(vpc.getUserId()), subnetCounts.getOrDefault(vpc.getId(), 0)))
                .toList();

        return new PageResult<>(records, dbPage.getTotal(), dbPage.getCurrent(), dbPage.getSize());
    }

    public VpcVO createVpc(VpcCreateRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        String cidr = request.getCidrBlock().trim();
        if (!CidrUtils.isPrivateVpcCidr(cidr)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "VPC 网段必须为合法的 RFC 1918 私网 CIDR（10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16，掩码 8-24 位）");
        }

        String vpcName = request.getVpcName().trim();
        String region = StringUtils.hasText(request.getRegion())
                ? request.getRegion().trim()
                : cloudProperties.getHuaweicloud().getRegion();

        String cloudVpcId = cloudNetworkClient.createVpc(vpcName, cidr, region);

        LocalDateTime now = LocalDateTime.now();
        CloudVpc vpc = new CloudVpc();
        vpc.setUserId(currentUser.getUserId());
        vpc.setCloudVpcId(cloudVpcId);
        vpc.setVpcName(vpcName);
        vpc.setCidrBlock(cidr);
        vpc.setRegion(region);
        vpc.setStatus("OK");
        vpc.setCreatedAt(now);
        vpc.setUpdatedAt(now);
        cloudVpcMapper.insert(vpc);

        return toVpcVO(vpc, currentUser.getUsername(), 0);
    }

    public void deleteVpc(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudVpc vpc = requireAccessibleVpc(currentUser, id);

        Long subnetCount = cloudSubnetMapper.selectCount(
                new LambdaQueryWrapper<CloudSubnet>().eq(CloudSubnet::getVpcId, id)
        );
        if (subnetCount != null && subnetCount > 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "VPC 下仍存在子网，请先删除所有子网后再删除 VPC");
        }

        cloudNetworkClient.deleteVpc(vpc.getCloudVpcId());
        cloudVpcMapper.deleteById(id);
    }

    public PageResult<SubnetVO> listSubnets(long page, long size, Long vpcId, String keyword) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        if (vpcId != null) {
            requireAccessibleVpc(currentUser, vpcId);
        }

        LambdaQueryWrapper<CloudSubnet> wrapper = new LambdaQueryWrapper<>();
        if (vpcId != null) {
            wrapper.eq(CloudSubnet::getVpcId, vpcId);
        } else if (!isAdmin) {
            wrapper.eq(CloudSubnet::getUserId, currentUser.getUserId());
        }
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            wrapper.and(w -> w.like(CloudSubnet::getSubnetName, trimmed)
                    .or().like(CloudSubnet::getCidrBlock, trimmed));
        }
        wrapper.orderByDesc(CloudSubnet::getCreatedAt, CloudSubnet::getId);

        Page<CloudSubnet> dbPage = cloudSubnetMapper.selectPage(new Page<>(page, size), wrapper);
        List<CloudSubnet> subnets = dbPage.getRecords();
        Map<Long, String> vpcNames = resolveVpcNames(subnets);

        List<SubnetVO> records = subnets.stream()
                .map(sub -> toSubnetVO(sub, vpcNames.get(sub.getVpcId())))
                .toList();

        return new PageResult<>(records, dbPage.getTotal(), dbPage.getCurrent(), dbPage.getSize());
    }

    public SubnetVO createSubnet(SubnetCreateRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudVpc vpc = requireAccessibleVpc(currentUser, request.getVpcId());

        String subnetCidr = request.getCidrBlock().trim();
        if (!CidrUtils.isSubnetContainedInVpc(subnetCidr, vpc.getCidrBlock())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "子网网段 " + subnetCidr + " 必须合法且包含在所属 VPC 网段 " + vpc.getCidrBlock() + " 内");
        }

        List<CloudSubnet> siblings = cloudSubnetMapper.selectList(
                new LambdaQueryWrapper<CloudSubnet>().eq(CloudSubnet::getVpcId, vpc.getId())
        );
        if (siblings != null) {
            for (CloudSubnet existing : siblings) {
                if (CidrUtils.cidrsOverlap(subnetCidr, existing.getCidrBlock())) {
                    throw new BusinessException(ErrorCode.CONFLICT,
                            "子网网段 " + subnetCidr + " 与同一 VPC 下已有子网 " + existing.getCidrBlock() + " 重叠");
                }
            }
        }

        String gatewayIp = request.getGatewayIp().trim();
        if (!CidrUtils.isValidGatewayInSubnet(gatewayIp, subnetCidr)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "网关 IP " + gatewayIp + " 必须为子网 " + subnetCidr + " 内的有效可用主机地址");
        }

        String subnetName = request.getSubnetName().trim();
        String az = StringUtils.hasText(request.getAvailabilityZone())
                ? request.getAvailabilityZone().trim()
                : vpc.getRegion() + "a";

        String cloudSubnetId = cloudNetworkClient.createSubnet(
                vpc.getCloudVpcId(), subnetName, subnetCidr, gatewayIp, az
        );

        LocalDateTime now = LocalDateTime.now();
        CloudSubnet subnet = new CloudSubnet();
        subnet.setUserId(currentUser.getUserId());
        subnet.setVpcId(vpc.getId());
        subnet.setCloudSubnetId(cloudSubnetId);
        subnet.setSubnetName(subnetName);
        subnet.setCidrBlock(subnetCidr);
        subnet.setGatewayIp(gatewayIp);
        subnet.setAvailabilityZone(az);
        subnet.setStatus("ACTIVE");
        subnet.setCreatedAt(now);
        subnet.setUpdatedAt(now);
        cloudSubnetMapper.insert(subnet);

        return toSubnetVO(subnet, vpc.getVpcName());
    }

    public void deleteSubnet(Long id) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudSubnet subnet = cloudSubnetMapper.selectById(id);
        if (subnet == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "子网不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(subnet.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权删除其他用户的子网");
        }

        CloudVpc vpc = cloudVpcMapper.selectById(subnet.getVpcId());
        String cloudVpcId = vpc != null ? vpc.getCloudVpcId() : null;
        cloudNetworkClient.deleteSubnet(cloudVpcId, subnet.getCloudSubnetId());
        cloudSubnetMapper.deleteById(id);
    }

    public CloudVpc requireAccessibleVpc(UserSession currentUser, Long vpcId) {
        CloudVpc vpc = cloudVpcMapper.selectById(vpcId);
        if (vpc == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "VPC 不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(vpc.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问或操作其他用户的 VPC");
        }
        return vpc;
    }

    private Map<Long, String> resolveUsernames(List<CloudVpc> vpcs) {
        if (vpcs == null || vpcs.isEmpty()) {
            return Map.of();
        }
        List<Long> userIds = vpcs.stream().map(CloudVpc::getUserId).distinct().toList();
        List<SysUser> users = sysUserMapper.selectByIds(userIds);
        if (users == null) {
            return Map.of();
        }
        return users.stream().collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a));
    }

    private Map<Long, Integer> resolveSubnetCounts(List<CloudVpc> vpcs) {
        if (vpcs == null || vpcs.isEmpty()) {
            return Map.of();
        }
        List<Long> vpcIds = vpcs.stream().map(CloudVpc::getId).toList();
        List<CloudSubnet> subnets = cloudSubnetMapper.selectList(
                new LambdaQueryWrapper<CloudSubnet>().in(CloudSubnet::getVpcId, vpcIds)
        );
        if (subnets == null) {
            return Map.of();
        }
        return subnets.stream().collect(Collectors.groupingBy(
                CloudSubnet::getVpcId,
                Collectors.collectingAndThen(Collectors.counting(), Long::intValue)
        ));
    }

    private Map<Long, String> resolveVpcNames(List<CloudSubnet> subnets) {
        if (subnets == null || subnets.isEmpty()) {
            return Map.of();
        }
        List<Long> vpcIds = subnets.stream().map(CloudSubnet::getVpcId).distinct().toList();
        List<CloudVpc> vpcs = cloudVpcMapper.selectByIds(vpcIds);
        if (vpcs == null) {
            return Map.of();
        }
        return vpcs.stream().collect(Collectors.toMap(CloudVpc::getId, CloudVpc::getVpcName, (a, b) -> a));
    }

    private VpcVO toVpcVO(CloudVpc entity, String ownerUsername, int subnetCount) {
        return VpcVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .ownerUsername(ownerUsername)
                .cloudVpcId(entity.getCloudVpcId())
                .vpcName(entity.getVpcName())
                .cidrBlock(entity.getCidrBlock())
                .region(entity.getRegion())
                .status(entity.getStatus())
                .subnetCount(subnetCount)
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private SubnetVO toSubnetVO(CloudSubnet entity, String vpcName) {
        return SubnetVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .vpcId(entity.getVpcId())
                .vpcName(vpcName)
                .cloudSubnetId(entity.getCloudSubnetId())
                .subnetName(entity.getSubnetName())
                .cidrBlock(entity.getCidrBlock())
                .gatewayIp(entity.getGatewayIp())
                .availabilityZone(entity.getAvailabilityZone())
                .status(entity.getStatus())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }
}
