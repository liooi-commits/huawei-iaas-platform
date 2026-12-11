package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.util.CidrUtils;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.huaweicloud.sdk.core.auth.BasicCredentials;
import com.huaweicloud.sdk.core.exception.SdkException;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.huaweicloud.sdk.eip.v2.EipClient;
import com.huaweicloud.sdk.eip.v2.model.CreatePublicipBandwidthOption;
import com.huaweicloud.sdk.eip.v2.model.CreatePublicipOption;
import com.huaweicloud.sdk.eip.v2.model.CreatePublicipRequest;
import com.huaweicloud.sdk.eip.v2.model.CreatePublicipRequestBody;
import com.huaweicloud.sdk.eip.v2.model.CreatePublicipResponse;
import com.huaweicloud.sdk.eip.v2.model.DeletePublicipRequest;
import com.huaweicloud.sdk.eip.v2.model.ListPublicipsRequest;
import com.huaweicloud.sdk.eip.v2.model.ListPublicipsResponse;
import com.huaweicloud.sdk.eip.v2.model.PublicipShowResp;
import com.huaweicloud.sdk.eip.v2.model.UpdatePublicipOption;
import com.huaweicloud.sdk.eip.v2.model.UpdatePublicipRequest;
import com.huaweicloud.sdk.eip.v2.model.UpdatePublicipsRequestBody;
import com.huaweicloud.sdk.eip.v2.region.EipRegion;
import com.huaweicloud.sdk.vpc.v2.VpcClient;
import com.huaweicloud.sdk.vpc.v2.model.CreateSecurityGroupOption;
import com.huaweicloud.sdk.vpc.v2.model.CreateSecurityGroupRequest;
import com.huaweicloud.sdk.vpc.v2.model.CreateSecurityGroupRequestBody;
import com.huaweicloud.sdk.vpc.v2.model.CreateSecurityGroupResponse;
import com.huaweicloud.sdk.vpc.v2.model.CreateSecurityGroupRuleOption;
import com.huaweicloud.sdk.vpc.v2.model.CreateSecurityGroupRuleRequest;
import com.huaweicloud.sdk.vpc.v2.model.CreateSecurityGroupRuleRequestBody;
import com.huaweicloud.sdk.vpc.v2.model.CreateSecurityGroupRuleResponse;
import com.huaweicloud.sdk.vpc.v2.model.CreateSubnetOption;
import com.huaweicloud.sdk.vpc.v2.model.CreateSubnetRequest;
import com.huaweicloud.sdk.vpc.v2.model.CreateSubnetRequestBody;
import com.huaweicloud.sdk.vpc.v2.model.CreateSubnetResponse;
import com.huaweicloud.sdk.vpc.v2.model.CreateVpcOption;
import com.huaweicloud.sdk.vpc.v2.model.CreateVpcRequest;
import com.huaweicloud.sdk.vpc.v2.model.CreateVpcRequestBody;
import com.huaweicloud.sdk.vpc.v2.model.CreateVpcResponse;
import com.huaweicloud.sdk.vpc.v2.model.DeleteSecurityGroupRequest;
import com.huaweicloud.sdk.vpc.v2.model.DeleteSecurityGroupRuleRequest;
import com.huaweicloud.sdk.vpc.v2.model.DeleteSubnetRequest;
import com.huaweicloud.sdk.vpc.v2.model.DeleteVpcRequest;
import com.huaweicloud.sdk.vpc.v2.model.ListPortsRequest;
import com.huaweicloud.sdk.vpc.v2.model.ListPortsResponse;
import com.huaweicloud.sdk.vpc.v2.model.ListSecurityGroupsRequest;
import com.huaweicloud.sdk.vpc.v2.model.ListSecurityGroupsResponse;
import com.huaweicloud.sdk.vpc.v2.model.ListSubnetsRequest;
import com.huaweicloud.sdk.vpc.v2.model.ListSubnetsResponse;
import com.huaweicloud.sdk.vpc.v2.model.ListVpcsRequest;
import com.huaweicloud.sdk.vpc.v2.model.ListVpcsResponse;
import com.huaweicloud.sdk.vpc.v2.model.Port;
import com.huaweicloud.sdk.vpc.v2.model.SecurityGroup;
import com.huaweicloud.sdk.vpc.v2.model.Subnet;
import com.huaweicloud.sdk.vpc.v2.model.Vpc;
import com.huaweicloud.sdk.vpc.v2.region.VpcRegion;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "huaweicloud")
public class HuaweiCloudNetworkClient implements CloudNetworkClient {

    private final CloudProperties cloudProperties;
    private final CloudProjectResolver cloudProjectResolver;
    private final HuaweiCloudHttpConfigFactory httpConfigFactory;
    private final CloudCallExecutor cloudCallExecutor;
    private volatile VpcClient vpcClient;
    private volatile EipClient eipClient;

    @Autowired
    public HuaweiCloudNetworkClient(CloudProperties cloudProperties,
                                    @Autowired(required = false) CloudProjectResolver cloudProjectResolver,
                                    @Autowired(required = false) HuaweiCloudHttpConfigFactory httpConfigFactory,
                                    @Autowired(required = false) CloudCallExecutor cloudCallExecutor) {
        this.cloudProperties = cloudProperties;
        this.cloudProjectResolver = cloudProjectResolver;
        this.httpConfigFactory = httpConfigFactory != null ? httpConfigFactory : new HuaweiCloudHttpConfigFactory();
        this.cloudCallExecutor = cloudCallExecutor;
    }

    public HuaweiCloudNetworkClient(CloudProperties cloudProperties) {
        this(cloudProperties, null, null, null);
    }

    HuaweiCloudNetworkClient(CloudProperties cloudProperties, VpcClient vpcClient, EipClient eipClient) {
        this(cloudProperties, null, null, null);
        this.vpcClient = vpcClient;
        this.eipClient = eipClient;
    }

    private <T> T call(String serviceName, String operation, boolean readOnly, Supplier<T> action) {
        if (cloudCallExecutor != null) {
            return cloudCallExecutor.execute(serviceName, operation, readOnly, action);
        }
        return action.get();
    }

    @Override
    public String providerMode() {
        return "huaweicloud:" + cloudProperties.getHuaweicloud().getRegion();
    }

    @Override
    public String probeConnectivity() {
        try {
            ListVpcsResponse resp = call("VPC", "probeConnectivity", true,
                    () -> getVpcClient().listVpcs(new ListVpcsRequest().withLimit(1)));
            int count = resp != null && resp.getVpcs() != null ? resp.getVpcs().size() : 0;
            return "VPC/EIP 网络 API 连通正常（探测 VPC 样本数: " + count + "）";
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("VPC/EIP 连通性探测失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 VPC/EIP SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public List<CloudVpcSnapshot> listCloudVpcs() {
        try {
            int limit = httpConfigFactory.getSyncPageSize();
            PaginationGuard.PaginatedResult<Vpc> paged = PaginationGuard.paginateByMarker(
                    httpConfigFactory.getMaxSyncPages(),
                    limit,
                    marker -> {
                        ListVpcsRequest req = new ListVpcsRequest().withLimit(limit);
                        if (StringUtils.hasText(marker)) {
                            req.withMarker(marker);
                        }
                        ListVpcsResponse resp = call("VPC", "listVpcs", true, () -> getVpcClient().listVpcs(req));
                        return resp != null && resp.getVpcs() != null ? resp.getVpcs() : List.of();
                    },
                    Vpc::getId
            );
            String region = cloudProperties.getHuaweicloud().getRegion();
            return paged.items().stream()
                    .filter(v -> StringUtils.hasText(v.getId()))
                    .map(v -> new CloudVpcSnapshot(
                            v.getId(),
                            StringUtils.hasText(v.getName()) ? v.getName() : v.getId(),
                            v.getCidr(),
                            region,
                            v.getStatus() != null ? v.getStatus().getValue() : "OK"
                    ))
                    .toList();
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询华为云 VPC 列表失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云查询 VPC 列表 SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public List<CloudSubnetSnapshot> listCloudSubnets() {
        try {
            int limit = httpConfigFactory.getSyncPageSize();
            PaginationGuard.PaginatedResult<Subnet> paged = PaginationGuard.paginateByMarker(
                    httpConfigFactory.getMaxSyncPages(),
                    limit,
                    marker -> {
                        ListSubnetsRequest req = new ListSubnetsRequest().withLimit(limit);
                        if (StringUtils.hasText(marker)) {
                            req.withMarker(marker);
                        }
                        ListSubnetsResponse resp = call("VPC", "listSubnets", true, () -> getVpcClient().listSubnets(req));
                        return resp != null && resp.getSubnets() != null ? resp.getSubnets() : List.of();
                    },
                    Subnet::getId
            );
            return paged.items().stream()
                    .filter(s -> StringUtils.hasText(s.getId()))
                    .map(s -> new CloudSubnetSnapshot(
                            s.getId(),
                            s.getVpcId(),
                            StringUtils.hasText(s.getName()) ? s.getName() : s.getId(),
                            s.getCidr(),
                            s.getGatewayIp(),
                            s.getAvailabilityZone(),
                            s.getStatus() != null ? s.getStatus().getValue() : "ACTIVE"
                    ))
                    .toList();
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询华为云子网列表失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云查询子网列表 SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public List<CloudSecurityGroupSnapshot> listCloudSecurityGroups() {
        try {
            int limit = httpConfigFactory.getSyncPageSize();
            PaginationGuard.PaginatedResult<SecurityGroup> paged = PaginationGuard.paginateByMarker(
                    httpConfigFactory.getMaxSyncPages(),
                    limit,
                    marker -> {
                        ListSecurityGroupsRequest req = new ListSecurityGroupsRequest().withLimit(limit);
                        if (StringUtils.hasText(marker)) {
                            req.withMarker(marker);
                        }
                        ListSecurityGroupsResponse resp = call("VPC", "listSecurityGroups", true,
                                () -> getVpcClient().listSecurityGroups(req));
                        return resp != null && resp.getSecurityGroups() != null ? resp.getSecurityGroups() : List.of();
                    },
                    SecurityGroup::getId
            );
            return paged.items().stream()
                    .filter(sg -> StringUtils.hasText(sg.getId()))
                    .map(sg -> new CloudSecurityGroupSnapshot(
                            sg.getId(),
                            sg.getVpcId(),
                            StringUtils.hasText(sg.getName()) ? sg.getName() : sg.getId(),
                            sg.getDescription()
                    ))
                    .toList();
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询华为云安全组列表失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云查询安全组列表 SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public List<CloudEipSnapshot> listCloudEips() {
        try {
            int limit = httpConfigFactory.getSyncPageSize();
            PaginationGuard.PaginatedResult<PublicipShowResp> paged = PaginationGuard.paginateByMarker(
                    httpConfigFactory.getMaxSyncPages(),
                    limit,
                    marker -> {
                        ListPublicipsRequest req = new ListPublicipsRequest().withLimit(limit);
                        if (StringUtils.hasText(marker)) {
                            req.withMarker(marker);
                        }
                        ListPublicipsResponse resp = call("EIP", "listPublicips", true,
                                () -> getEipClient().listPublicips(req));
                        return resp != null && resp.getPublicips() != null ? resp.getPublicips() : List.of();
                    },
                    PublicipShowResp::getId
            );
            boolean eipsTruncated = paged.truncated();
            List<PublicipShowResp> eips = paged.items();
            Map<String, String> portToDevice = new HashMap<>();
            boolean hasBoundPort = eips.stream().anyMatch(e -> StringUtils.hasText(e.getPortId()));
            if (hasBoundPort) {
                try {
                    ListPortsResponse portsResp = call("VPC", "listPorts", true,
                            () -> getVpcClient().listPorts(new ListPortsRequest()));
                    if (portsResp != null && portsResp.getPorts() != null) {
                        for (Port port : portsResp.getPorts()) {
                            if (StringUtils.hasText(port.getId()) && StringUtils.hasText(port.getDeviceId())) {
                                portToDevice.put(port.getId(), port.getDeviceId());
                            }
                        }
                    }
                } catch (Exception ignored) {
                    // Best-effort port->server resolution
                }
            }
            PaginationGuard.markLastTruncated(eipsTruncated);
            return eips.stream()
                    .filter(e -> StringUtils.hasText(e.getId()))
                    .map(e -> {
                        String boundServer = StringUtils.hasText(e.getPortId())
                                ? portToDevice.get(e.getPortId())
                                : null;
                        String status = StringUtils.hasText(e.getPortId()) ? "BOUND" : "UNBOUND";
                        return new CloudEipSnapshot(
                                e.getId(),
                                e.getPublicIpAddress(),
                                e.getBandwidthSize() != null ? e.getBandwidthSize() : 5,
                                "traffic",
                                status,
                                boundServer
                        );
                    })
                    .toList();
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询华为云 EIP 列表失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云查询 EIP 列表 SDK 异常: " + ex.getMessage());
        }
    }

    private BasicCredentials buildCredentials() {
        CloudProperties.HuaweiCloud hc = cloudProperties.getHuaweicloud();
        String resolvedProjectId = cloudProjectResolver != null
                ? cloudProjectResolver.resolveProjectId()
                : hc.getProjectId();
        if (!StringUtils.hasText(hc.getAk()) || !StringUtils.hasText(hc.getSk())
                || !StringUtils.hasText(resolvedProjectId)) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                    "华为云 AK/SK 或 ProjectId 未配置，无法调用真实网络接口");
        }
        return new BasicCredentials()
                .withAk(hc.getAk())
                .withSk(hc.getSk())
                .withProjectId(resolvedProjectId);
    }

    private VpcClient getVpcClient() {
        if (vpcClient == null) {
            synchronized (this) {
                if (vpcClient == null) {
                    vpcClient = VpcClient.newBuilder()
                            .withCredential(buildCredentials())
                            .withRegion(VpcRegion.valueOf(cloudProperties.getHuaweicloud().getRegion()))
                            .withHttpConfig(httpConfigFactory.buildHttpConfig())
                            .build();
                }
            }
        }
        return vpcClient;
    }

    private EipClient getEipClient() {
        if (eipClient == null) {
            synchronized (this) {
                if (eipClient == null) {
                    eipClient = EipClient.newBuilder()
                            .withCredential(buildCredentials())
                            .withRegion(EipRegion.valueOf(cloudProperties.getHuaweicloud().getRegion()))
                            .withHttpConfig(httpConfigFactory.buildHttpConfig())
                            .build();
                }
            }
        }
        return eipClient;
    }

    @Override
    public String createVpc(String vpcName, String cidrBlock, String region) {
        try {
            CreateVpcRequest req = new CreateVpcRequest()
                    .withBody(new CreateVpcRequestBody()
                            .withVpc(new CreateVpcOption().withName(vpcName).withCidr(cidrBlock)));
            CreateVpcResponse resp = call("VPC", "createVpc", false, () -> getVpcClient().createVpc(req));
            return resp != null && resp.getVpc() != null ? resp.getVpc().getId() : null;
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("创建 VPC 失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 VPC SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public void deleteVpc(String cloudVpcId) {
        try {
            call("VPC", "deleteVpc", false,
                    () -> getVpcClient().deleteVpc(new DeleteVpcRequest().withVpcId(cloudVpcId)));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("删除 VPC 失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云删除 VPC 异常: " + ex.getMessage());
        }
    }

    @Override
    public String createSubnet(String cloudVpcId, String subnetName, String cidrBlock, String gatewayIp, String availabilityZone) {
        try {
            CreateSubnetOption option = new CreateSubnetOption()
                    .withVpcId(cloudVpcId)
                    .withName(subnetName)
                    .withCidr(cidrBlock)
                    .withGatewayIp(gatewayIp)
                    .withDhcpEnable(true);
            if (StringUtils.hasText(availabilityZone)) {
                option.withAvailabilityZone(availabilityZone);
            }
            CreateSubnetRequest req = new CreateSubnetRequest()
                    .withBody(new CreateSubnetRequestBody().withSubnet(option));
            CreateSubnetResponse resp = call("VPC", "createSubnet", false, () -> getVpcClient().createSubnet(req));
            return resp != null && resp.getSubnet() != null ? resp.getSubnet().getId() : null;
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("创建子网失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云创建子网异常: " + ex.getMessage());
        }
    }

    @Override
    public void deleteSubnet(String cloudVpcId, String cloudSubnetId) {
        try {
            call("VPC", "deleteSubnet", false,
                    () -> getVpcClient().deleteSubnet(new DeleteSubnetRequest().withVpcId(cloudVpcId).withSubnetId(cloudSubnetId)));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("删除子网失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云删除子网异常: " + ex.getMessage());
        }
    }

    @Override
    public String createSecurityGroup(String sgName, String cloudVpcId, String description) {
        try {
            CreateSecurityGroupOption option = new CreateSecurityGroupOption().withName(sgName);
            if (StringUtils.hasText(cloudVpcId)) {
                option.withVpcId(cloudVpcId);
            }
            CreateSecurityGroupRequest req = new CreateSecurityGroupRequest()
                    .withBody(new CreateSecurityGroupRequestBody().withSecurityGroup(option));
            CreateSecurityGroupResponse resp = call("VPC", "createSecurityGroup", false,
                    () -> getVpcClient().createSecurityGroup(req));
            return resp != null && resp.getSecurityGroup() != null ? resp.getSecurityGroup().getId() : null;
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("创建安全组失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云创建安全组异常: " + ex.getMessage());
        }
    }

    @Override
    public void deleteSecurityGroup(String cloudSgId) {
        try {
            call("VPC", "deleteSecurityGroup", false,
                    () -> getVpcClient().deleteSecurityGroup(new DeleteSecurityGroupRequest().withSecurityGroupId(cloudSgId)));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("删除安全组失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云删除安全组异常: " + ex.getMessage());
        }
    }

    @Override
    public String createSecurityGroupRule(SgRuleSpec spec) {
        if (StringUtils.hasText(spec.action()) && "deny".equalsIgnoreCase(spec.action().trim())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "华为云 VPC v2 安全组接口仅支持 ALLOW 放行规则，不支持 DENY 规则");
        }
        try {
            CreateSecurityGroupRuleOption option = new CreateSecurityGroupRuleOption()
                    .withSecurityGroupId(spec.cloudSgId())
                    .withDirection(spec.direction().toLowerCase())
                    .withEthertype(StringUtils.hasText(spec.ethertype()) ? spec.ethertype() : "IPv4")
                    .withRemoteIpPrefix(spec.remoteIpPrefix());

            String proto = spec.protocol().toLowerCase();
            if (!"any".equals(proto)) {
                option.withProtocol(proto);
            }
            if (("tcp".equals(proto) || "udp".equals(proto))
                    && StringUtils.hasText(spec.portRange())
                    && !"ALL".equalsIgnoreCase(spec.portRange())) {
                int[] bounds = CidrUtils.parsePortBounds(spec.portRange());
                option.withPortRangeMin(bounds[0]).withPortRangeMax(bounds[1]);
            }

            CreateSecurityGroupRuleRequest req = new CreateSecurityGroupRuleRequest()
                    .withBody(new CreateSecurityGroupRuleRequestBody().withSecurityGroupRule(option));
            CreateSecurityGroupRuleResponse resp = call("VPC", "createSecurityGroupRule", false,
                    () -> getVpcClient().createSecurityGroupRule(req));
            return resp != null && resp.getSecurityGroupRule() != null ? resp.getSecurityGroupRule().getId() : null;
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("创建安全组规则失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云创建安全组规则异常: " + ex.getMessage());
        }
    }

    @Override
    public void deleteSecurityGroupRule(String cloudRuleId) {
        try {
            call("VPC", "deleteSecurityGroupRule", false, () -> getVpcClient().deleteSecurityGroupRule(
                    new DeleteSecurityGroupRuleRequest().withSecurityGroupRuleId(cloudRuleId)
            ));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("删除安全组规则失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云删除安全组规则异常: " + ex.getMessage());
        }
    }

    @Override
    public EipAllocateOutcome allocateEip(int bandwidthMbps, String chargeMode, String region) {
        try {
            CreatePublicipBandwidthOption.ChargeModeEnum mode = "bandwidth".equalsIgnoreCase(chargeMode)
                    ? CreatePublicipBandwidthOption.ChargeModeEnum.BANDWIDTH
                    : CreatePublicipBandwidthOption.ChargeModeEnum.TRAFFIC;

            CreatePublicipRequest req = new CreatePublicipRequest()
                    .withBody(new CreatePublicipRequestBody()
                            .withPublicip(new CreatePublicipOption().withType("5_bgp"))
                            .withBandwidth(new CreatePublicipBandwidthOption()
                                    .withName("iaas-eip-bw-" + System.currentTimeMillis())
                                    .withSize(bandwidthMbps)
                                    .withShareType(CreatePublicipBandwidthOption.ShareTypeEnum.PER)
                                    .withChargeMode(mode)));
            CreatePublicipResponse resp = call("EIP", "createPublicip", false,
                    () -> getEipClient().createPublicip(req));
            if (resp != null && resp.getPublicip() != null) {
                return new EipAllocateOutcome(resp.getPublicip().getId(), resp.getPublicip().getPublicIpAddress());
            }
            return new EipAllocateOutcome(null, null);
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("申请弹性公网 IP 失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云申请 EIP 异常: " + ex.getMessage());
        }
    }

    @Override
    public void bindEip(String cloudEipId, String cloudServerId) {
        try {
            ListPortsResponse portsResp = call("VPC", "listPorts", true, () -> getVpcClient().listPorts(
                    new ListPortsRequest().withDeviceId(cloudServerId)
            ));
            if (portsResp == null || portsResp.getPorts() == null || portsResp.getPorts().isEmpty()) {
                throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "未找到云主机对应的网卡端口: " + cloudServerId);
            }
            String portId = portsResp.getPorts().get(0).getId();
            UpdatePublicipRequest req = new UpdatePublicipRequest()
                    .withPublicipId(cloudEipId)
                    .withBody(new UpdatePublicipsRequestBody()
                            .withPublicip(new UpdatePublicipOption().withPortId(portId)));
            call("EIP", "updatePublicip", false, () -> getEipClient().updatePublicip(req));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("绑定 EIP 失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云绑定 EIP 异常: " + ex.getMessage());
        }
    }

    @Override
    public void unbindEip(String cloudEipId) {
        try {
            UpdatePublicipRequest req = new UpdatePublicipRequest()
                    .withPublicipId(cloudEipId)
                    .withBody(new UpdatePublicipsRequestBody()
                            .withPublicip(new UpdatePublicipOption().withPortId(null)));
            call("EIP", "updatePublicip", false, () -> getEipClient().updatePublicip(req));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("解绑 EIP 失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云解绑 EIP 异常: " + ex.getMessage());
        }
    }

    @Override
    public void releaseEip(String cloudEipId) {
        try {
            call("EIP", "deletePublicip", false,
                    () -> getEipClient().deletePublicip(new DeletePublicipRequest().withPublicipId(cloudEipId)));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("释放 EIP 失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云释放 EIP 异常: " + ex.getMessage());
        }
    }
}
