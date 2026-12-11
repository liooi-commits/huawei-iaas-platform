package com.biyelunwen.iaas.service;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TopologyServiceTest {

    @Mock
    private CloudVpcMapper cloudVpcMapper;
    @Mock
    private CloudSubnetMapper cloudSubnetMapper;
    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private CloudEvsVolumeMapper cloudEvsVolumeMapper;
    @Mock
    private CloudEipMapper cloudEipMapper;
    @Mock
    private MonitorAlertRecordMapper monitorAlertRecordMapper;

    private TopologyService topologyService;

    @BeforeEach
    void setUp() {
        topologyService = new TopologyService(
                cloudVpcMapper,
                cloudSubnetMapper,
                cloudEcsInstanceMapper,
                cloudEvsVolumeMapper,
                cloudEipMapper,
                monitorAlertRecordMapper
        );
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void buildsConnectedGraphPreservesStandaloneNodesAndCountsAlerts() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudVpc vpc = new CloudVpc();
        vpc.setId(1L);
        vpc.setVpcName("vpc-main");
        vpc.setCidrBlock("192.168.0.0/16");
        vpc.setStatus("OK");

        CloudSubnet subnet = new CloudSubnet();
        subnet.setId(10L);
        subnet.setVpcId(1L);
        subnet.setSubnetName("subnet-web");
        subnet.setCidrBlock("192.168.1.0/24");
        subnet.setStatus("ACTIVE");

        CloudEcsInstance ecsBound = new CloudEcsInstance();
        ecsBound.setId(100L);
        ecsBound.setInstanceName("web-01");
        ecsBound.setVpcId(1L);
        ecsBound.setSubnetId(10L);
        ecsBound.setStatus("RUNNING");

        CloudEcsInstance ecsStandalone = new CloudEcsInstance();
        ecsStandalone.setId(101L);
        ecsStandalone.setInstanceName("standalone-02");
        ecsStandalone.setStatus("STOPPED");

        CloudEvsVolume evsAttached = new CloudEvsVolume();
        evsAttached.setId(200L);
        evsAttached.setVolumeName("data-disk-1");
        evsAttached.setAttachedEcsId(100L);
        evsAttached.setStatus("IN_USE");

        CloudEvsVolume evsFree = new CloudEvsVolume();
        evsFree.setId(201L);
        evsFree.setVolumeName("free-disk-2");
        evsFree.setStatus("AVAILABLE");

        CloudEip eipBound = new CloudEip();
        eipBound.setId(300L);
        eipBound.setPublicIp("121.36.1.10");
        eipBound.setBoundEcsId(100L);
        eipBound.setStatus("BOUND");

        CloudEip eipUnbound = new CloudEip();
        eipUnbound.setId(301L);
        eipUnbound.setPublicIp("121.36.1.11");
        eipUnbound.setStatus("UNBOUND");

        MonitorAlertRecord alert1 = new MonitorAlertRecord();
        alert1.setId(1L);
        alert1.setEcsId(100L);
        alert1.setIsRead(0);

        MonitorAlertRecord alert2 = new MonitorAlertRecord();
        alert2.setId(2L);
        alert2.setEcsId(100L);
        alert2.setIsRead(0);

        when(cloudVpcMapper.selectList(any())).thenReturn(List.of(vpc));
        when(cloudSubnetMapper.selectList(any())).thenReturn(List.of(subnet));
        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of(ecsBound, ecsStandalone));
        when(cloudEvsVolumeMapper.selectList(any())).thenReturn(List.of(evsAttached, evsFree));
        when(cloudEipMapper.selectList(any())).thenReturn(List.of(eipBound, eipUnbound));
        when(monitorAlertRecordMapper.selectList(any())).thenReturn(List.of(alert1, alert2));

        TopologyGraphVO graph = topologyService.getTopology();

        // All 8 nodes preserved (1 VPC + 1 Subnet + 2 ECS + 2 EVS + 2 EIP)
        assertThat(graph.getNodes()).hasSize(8);
        assertThat(graph.getSummary().getVpcCount()).isEqualTo(1);
        assertThat(graph.getSummary().getSubnetCount()).isEqualTo(1);
        assertThat(graph.getSummary().getEcsCount()).isEqualTo(2);
        assertThat(graph.getSummary().getEvsCount()).isEqualTo(2);
        assertThat(graph.getSummary().getEipCount()).isEqualTo(2);
        assertThat(graph.getSummary().getAlertingEcsCount()).isEqualTo(1);

        TopologyNodeVO ecsNode = graph.getNodes().stream()
                .filter(n -> "ecs-100".equals(n.getId()))
                .findFirst()
                .orElseThrow();
        assertThat(ecsNode.getUnreadAlertCount()).isEqualTo(2);

        assertThat(graph.getLinks())
                .extracting(l -> l.getSource() + "->" + l.getTarget() + ":" + l.getRelation())
                .containsExactlyInAnyOrder(
                        "vpc-1->subnet-10:CONTAINS",
                        "subnet-10->ecs-100:HOSTS",
                        "ecs-100->evs-200:ATTACHED_DISK",
                        "ecs-100->eip-300:BOUND_EIP"
                );
    }
}
