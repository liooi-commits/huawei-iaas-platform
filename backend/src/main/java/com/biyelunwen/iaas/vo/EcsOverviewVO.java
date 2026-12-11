package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EcsOverviewVO {

    private EcsInstanceVO instance;
    private VpcVO vpc;
    private SubnetVO subnet;
    private SecurityGroupVO securityGroup;
    private List<SecurityGroupRuleVO> securityGroupRules;
    private List<EvsVolumeVO> attachedVolumes;
    private EipVO boundEip;
    private EcsConnectGuideVO connectGuide;
    private List<AlertRecordVO> recentAlerts;
    private List<AuditLogVO> recentAuditLogs;
}
