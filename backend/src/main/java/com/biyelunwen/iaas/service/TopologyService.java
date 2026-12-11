package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEip;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.CloudSubnet;
import com.biyelunwen.iaas.entity.CloudVpc;
import com.biyelunwen.iaas.entity.MonitorAlertRecord;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEipMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.CloudSubnetMapper;
import com.biyelunwen.iaas.mapper.CloudVpcMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRecordMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.TopologyGraphVO;
import com.biyelunwen.iaas.vo.TopologyLinkVO;
import com.biyelunwen.iaas.vo.TopologyNodeVO;
import com.biyelunwen.iaas.vo.TopologySummaryVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class TopologyService {

    private final CloudVpcMapper cloudVpcMapper;
    private final CloudSubnetMapper cloudSubnetMapper;
    private final CloudEcsInstanceMapper cloudEcsInstanceMapper;
    private final CloudEvsVolumeMapper cloudEvsVolumeMapper;
    private final CloudEipMapper cloudEipMapper;
    private final MonitorAlertRecordMapper monitorAlertRecordMapper;

    public TopologyGraphVO getTopology() {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());
        Long userId = currentUser.getUserId();

        LambdaQueryWrapper<CloudVpc> vpcWrapper = new LambdaQueryWrapper<>();
        LambdaQueryWrapper<CloudSubnet> subnetWrapper = new LambdaQueryWrapper<>();
        LambdaQueryWrapper<CloudEcsInstance> ecsWrapper = new LambdaQueryWrapper<CloudEcsInstance>()
                .ne(CloudEcsInstance::getStatus, "DELETED");
        LambdaQueryWrapper<CloudEvsVolume> evsWrapper = new LambdaQueryWrapper<CloudEvsVolume>()
                .ne(CloudEvsVolume::getStatus, "DELETED");
        LambdaQueryWrapper<CloudEip> eipWrapper = new LambdaQueryWrapper<CloudEip>()
                .notIn(CloudEip::getStatus, "RELEASED", "DELETED");
        LambdaQueryWrapper<MonitorAlertRecord> alertWrapper = new LambdaQueryWrapper<MonitorAlertRecord>()
                .eq(MonitorAlertRecord::getIsRead, 0);

        if (!isAdmin) {
            vpcWrapper.eq(CloudVpc::getUserId, userId);
            subnetWrapper.eq(CloudSubnet::getUserId, userId);
            ecsWrapper.eq(CloudEcsInstance::getUserId, userId);
            evsWrapper.eq(CloudEvsVolume::getUserId, userId);
            eipWrapper.eq(CloudEip::getUserId, userId);
            alertWrapper.eq(MonitorAlertRecord::getUserId, userId);
        }

        List<CloudVpc> vpcs = safeList(cloudVpcMapper.selectList(vpcWrapper));
        List<CloudSubnet> subnets = safeList(cloudSubnetMapper.selectList(subnetWrapper));
        List<CloudEcsInstance> ecsList = safeList(cloudEcsInstanceMapper.selectList(ecsWrapper));
        List<CloudEvsVolume> evsList = safeList(cloudEvsVolumeMapper.selectList(evsWrapper));
        List<CloudEip> eipList = safeList(cloudEipMapper.selectList(eipWrapper));
        List<MonitorAlertRecord> unreadAlerts = safeList(monitorAlertRecordMapper.selectList(alertWrapper));

        Map<Long, Integer> unreadAlertByEcs = new HashMap<>();
        for (MonitorAlertRecord alert : unreadAlerts) {
            if (alert.getEcsId() != null) {
                unreadAlertByEcs.merge(alert.getEcsId(), 1, Integer::sum);
            }
        }

        List<TopologyNodeVO> nodes = new ArrayList<>();
        Set<String> nodeIdSet = new HashSet<>();

        for (CloudVpc vpc : vpcs) {
            String nodeId = "vpc-" + vpc.getId();
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("cloudVpcId", vpc.getCloudVpcId());
            meta.put("cidrBlock", vpc.getCidrBlock());
            meta.put("region", vpc.getRegion());

            nodes.add(TopologyNodeVO.builder()
                    .id(nodeId)
                    .resourceId(vpc.getId())
                    .name(vpc.getVpcName())
                    .category("VPC")
                    .status(vpc.getStatus() != null ? vpc.getStatus() : "OK")
                    .unreadAlertCount(0)
                    .routePath("/network")
                    .meta(meta)
                    .build());
            nodeIdSet.add(nodeId);
        }

        for (CloudSubnet subnet : subnets) {
            String nodeId = "subnet-" + subnet.getId();
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("vpcId", subnet.getVpcId());
            meta.put("cloudSubnetId", subnet.getCloudSubnetId());
            meta.put("cidrBlock", subnet.getCidrBlock());
            meta.put("gatewayIp", subnet.getGatewayIp());
            meta.put("availabilityZone", subnet.getAvailabilityZone());

            nodes.add(TopologyNodeVO.builder()
                    .id(nodeId)
                    .resourceId(subnet.getId())
                    .name(subnet.getSubnetName())
                    .category("SUBNET")
                    .status(subnet.getStatus() != null ? subnet.getStatus() : "ACTIVE")
                    .unreadAlertCount(0)
                    .routePath("/network")
                    .meta(meta)
                    .build());
            nodeIdSet.add(nodeId);
        }

        int alertingEcsCount = 0;
        for (CloudEcsInstance ecs : ecsList) {
            String nodeId = "ecs-" + ecs.getId();
            int alertCount = unreadAlertByEcs.getOrDefault(ecs.getId(), 0);
            if (alertCount > 0) {
                alertingEcsCount++;
            }
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("cloudInstanceId", ecs.getCloudInstanceId());
            meta.put("flavorId", ecs.getFlavorId());
            meta.put("vcpu", ecs.getVcpu());
            meta.put("memoryGb", ecs.getMemoryGb());
            meta.put("systemDiskGb", ecs.getSystemDiskGb());
            meta.put("systemDiskType", ecs.getSystemDiskType());
            meta.put("privateIp", ecs.getPrivateIp());
            meta.put("publicIp", ecs.getPublicIp());
            meta.put("leaseExpireAt", ecs.getLeaseExpireAt());
            meta.put("leaseAction", ecs.getLeaseAction());

            nodes.add(TopologyNodeVO.builder()
                    .id(nodeId)
                    .resourceId(ecs.getId())
                    .name(ecs.getInstanceName())
                    .category("ECS")
                    .status(ecs.getStatus())
                    .unreadAlertCount(alertCount)
                    .routePath("/ecs")
                    .meta(meta)
                    .build());
            nodeIdSet.add(nodeId);
        }

        for (CloudEvsVolume evs : evsList) {
            String nodeId = "evs-" + evs.getId();
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("cloudVolumeId", evs.getCloudVolumeId());
            meta.put("volumeType", evs.getVolumeType());
            meta.put("sizeGb", evs.getSizeGb());
            meta.put("deviceName", evs.getDeviceName());
            meta.put("attachedEcsId", evs.getAttachedEcsId());
            meta.put("availabilityZone", evs.getAvailabilityZone());

            nodes.add(TopologyNodeVO.builder()
                    .id(nodeId)
                    .resourceId(evs.getId())
                    .name(evs.getVolumeName())
                    .category("EVS")
                    .status(evs.getStatus())
                    .unreadAlertCount(0)
                    .routePath("/storage")
                    .meta(meta)
                    .build());
            nodeIdSet.add(nodeId);
        }

        for (CloudEip eip : eipList) {
            String nodeId = "eip-" + eip.getId();
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("cloudEipId", eip.getCloudEipId());
            meta.put("publicIp", eip.getPublicIp());
            meta.put("bandwidthMbps", eip.getBandwidthMbps());
            meta.put("chargeMode", eip.getChargeMode());
            meta.put("boundEcsId", eip.getBoundEcsId());

            nodes.add(TopologyNodeVO.builder()
                    .id(nodeId)
                    .resourceId(eip.getId())
                    .name(eip.getPublicIp())
                    .category("EIP")
                    .status(eip.getStatus())
                    .unreadAlertCount(0)
                    .routePath("/network")
                    .meta(meta)
                    .build());
            nodeIdSet.add(nodeId);
        }

        List<TopologyLinkVO> links = new ArrayList<>();
        for (CloudSubnet subnet : subnets) {
            if (subnet.getVpcId() != null) {
                addLinkIfPresent(links, nodeIdSet, "vpc-" + subnet.getVpcId(), "subnet-" + subnet.getId(), "CONTAINS");
            }
        }
        for (CloudEcsInstance ecs : ecsList) {
            String ecsNodeId = "ecs-" + ecs.getId();
            if (ecs.getSubnetId() != null && nodeIdSet.contains("subnet-" + ecs.getSubnetId())) {
                links.add(new TopologyLinkVO("subnet-" + ecs.getSubnetId(), ecsNodeId, "HOSTS"));
            } else if (ecs.getVpcId() != null) {
                addLinkIfPresent(links, nodeIdSet, "vpc-" + ecs.getVpcId(), ecsNodeId, "HOSTS");
            }
        }
        for (CloudEvsVolume evs : evsList) {
            if (evs.getAttachedEcsId() != null) {
                addLinkIfPresent(links, nodeIdSet, "ecs-" + evs.getAttachedEcsId(), "evs-" + evs.getId(), "ATTACHED_DISK");
            }
        }
        for (CloudEip eip : eipList) {
            if (eip.getBoundEcsId() != null) {
                addLinkIfPresent(links, nodeIdSet, "ecs-" + eip.getBoundEcsId(), "eip-" + eip.getId(), "BOUND_EIP");
            }
        }

        TopologySummaryVO summary = TopologySummaryVO.builder()
                .vpcCount(vpcs.size())
                .subnetCount(subnets.size())
                .ecsCount(ecsList.size())
                .evsCount(evsList.size())
                .eipCount(eipList.size())
                .alertingEcsCount(alertingEcsCount)
                .build();

        return TopologyGraphVO.builder()
                .nodes(nodes)
                .links(links)
                .summary(summary)
                .build();
    }

    private void addLinkIfPresent(List<TopologyLinkVO> links,
                                  Set<String> nodeIdSet,
                                  String source,
                                  String target,
                                  String relation) {
        if (nodeIdSet.contains(source) && nodeIdSet.contains(target)) {
            links.add(new TopologyLinkVO(source, target, relation));
        }
    }

    private <T> List<T> safeList(List<T> list) {
        return list == null ? List.of() : list;
    }
}
