package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.huaweicloud.sdk.core.auth.BasicCredentials;
import com.huaweicloud.sdk.core.exception.SdkException;
import com.huaweicloud.sdk.core.exception.ServiceResponseException;
import com.huaweicloud.sdk.ecs.v2.EcsClient;
import com.huaweicloud.sdk.ecs.v2.model.BatchAddServerTag;
import com.huaweicloud.sdk.ecs.v2.model.BatchCreateServerTagsRequest;
import com.huaweicloud.sdk.ecs.v2.model.BatchCreateServerTagsRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.BatchDeleteServerTagsRequest;
import com.huaweicloud.sdk.ecs.v2.model.BatchDeleteServerTagsRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.BatchRebootServersRequest;
import com.huaweicloud.sdk.ecs.v2.model.BatchRebootServersRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.BatchRebootServersResponse;
import com.huaweicloud.sdk.ecs.v2.model.BatchRebootSeversOption;
import com.huaweicloud.sdk.ecs.v2.model.BatchStartServersOption;
import com.huaweicloud.sdk.ecs.v2.model.BatchStartServersRequest;
import com.huaweicloud.sdk.ecs.v2.model.BatchStartServersRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.BatchStopServersOption;
import com.huaweicloud.sdk.ecs.v2.model.BatchStopServersRequest;
import com.huaweicloud.sdk.ecs.v2.model.BatchStopServersRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.ChangeServerOsWithCloudInitOption;
import com.huaweicloud.sdk.ecs.v2.model.ChangeServerOsWithCloudInitRequest;
import com.huaweicloud.sdk.ecs.v2.model.ChangeServerOsWithCloudInitRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.ChangeServerOsWithCloudInitResponse;
import com.huaweicloud.sdk.ecs.v2.model.ChangeSeversOsMetadata;
import com.huaweicloud.sdk.ecs.v2.model.CreateServersRequest;
import com.huaweicloud.sdk.ecs.v2.model.CreateServersRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.CreateServersResponse;
import com.huaweicloud.sdk.ecs.v2.model.DeleteServersRequest;
import com.huaweicloud.sdk.ecs.v2.model.DeleteServersRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.DeleteServersResponse;
import com.huaweicloud.sdk.ecs.v2.model.GetServerRemoteConsoleOption;
import com.huaweicloud.sdk.ecs.v2.model.ListResizeFlavorsRequest;
import com.huaweicloud.sdk.ecs.v2.model.ListResizeFlavorsResponse;
import com.huaweicloud.sdk.ecs.v2.model.ListResizeFlavorsResult;
import com.huaweicloud.sdk.ecs.v2.model.ListServersDetailsRequest;
import com.huaweicloud.sdk.ecs.v2.model.ListServersDetailsResponse;
import com.huaweicloud.sdk.ecs.v2.model.NovaAvailabilityZone;
import com.huaweicloud.sdk.ecs.v2.model.NovaListAvailabilityZonesRequest;
import com.huaweicloud.sdk.ecs.v2.model.NovaListAvailabilityZonesResponse;
import com.huaweicloud.sdk.ecs.v2.model.PrePaidServer;
import com.huaweicloud.sdk.ecs.v2.model.PrePaidServerNic;
import com.huaweicloud.sdk.ecs.v2.model.PrePaidServerRootVolume;
import com.huaweicloud.sdk.ecs.v2.model.PrePaidServerSecurityGroup;
import com.huaweicloud.sdk.ecs.v2.model.PrePaidServerTag;
import com.huaweicloud.sdk.ecs.v2.model.ReinstallServerWithCloudInitOption;
import com.huaweicloud.sdk.ecs.v2.model.ReinstallServerWithCloudInitRequest;
import com.huaweicloud.sdk.ecs.v2.model.ReinstallServerWithCloudInitRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.ReinstallServerWithCloudInitResponse;
import com.huaweicloud.sdk.ecs.v2.model.ReinstallSeverMetadata;
import com.huaweicloud.sdk.ecs.v2.model.ResetServerPasswordOption;
import com.huaweicloud.sdk.ecs.v2.model.ResetServerPasswordRequest;
import com.huaweicloud.sdk.ecs.v2.model.ResetServerPasswordRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.ResizePrePaidServerOption;
import com.huaweicloud.sdk.ecs.v2.model.ResizeServerRequest;
import com.huaweicloud.sdk.ecs.v2.model.ResizeServerRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.ResizeServerResponse;
import com.huaweicloud.sdk.ecs.v2.model.ServerAddress;
import com.huaweicloud.sdk.ecs.v2.model.ServerDetail;
import com.huaweicloud.sdk.ecs.v2.model.ServerId;
import com.huaweicloud.sdk.ecs.v2.model.ServerRemoteConsole;
import com.huaweicloud.sdk.ecs.v2.model.ServerTag;
import com.huaweicloud.sdk.ecs.v2.model.ShowJobRequest;
import com.huaweicloud.sdk.ecs.v2.model.ShowJobResponse;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerRemoteConsoleRequest;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerRemoteConsoleRequestBody;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerRemoteConsoleResponse;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerRequest;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerResponse;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerTagsRequest;
import com.huaweicloud.sdk.ecs.v2.model.ShowServerTagsResponse;
import com.huaweicloud.sdk.ecs.v2.model.SubJob;
import com.huaweicloud.sdk.ecs.v2.model.SubJobEntities;
import com.huaweicloud.sdk.ecs.v2.region.EcsRegion;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "huaweicloud")
public class HuaweiCloudEcsClient implements CloudEcsClient {

    private final CloudProperties cloudProperties;
    private final CloudProjectResolver cloudProjectResolver;
    private final HuaweiCloudHttpConfigFactory httpConfigFactory;
    private final CloudCallExecutor cloudCallExecutor;
    private volatile EcsClient ecsClient;

    @Autowired
    public HuaweiCloudEcsClient(CloudProperties cloudProperties,
                                @Autowired(required = false) CloudProjectResolver cloudProjectResolver,
                                @Autowired(required = false) HuaweiCloudHttpConfigFactory httpConfigFactory,
                                @Autowired(required = false) CloudCallExecutor cloudCallExecutor) {
        this.cloudProperties = cloudProperties;
        this.cloudProjectResolver = cloudProjectResolver;
        this.httpConfigFactory = httpConfigFactory != null ? httpConfigFactory : new HuaweiCloudHttpConfigFactory();
        this.cloudCallExecutor = cloudCallExecutor;
    }

    public HuaweiCloudEcsClient(CloudProperties cloudProperties) {
        this(cloudProperties, null, null, null);
    }

    HuaweiCloudEcsClient(CloudProperties cloudProperties, EcsClient ecsClient) {
        this(cloudProperties, null, null, null);
        this.ecsClient = ecsClient;
    }

    private <T> T call(String operation, boolean readOnly, Supplier<T> action) {
        if (cloudCallExecutor != null) {
            return cloudCallExecutor.execute("ECS", operation, readOnly, action);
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
            NovaListAvailabilityZonesResponse resp = call("probeConnectivity", true,
                    () -> getClient().novaListAvailabilityZones(new NovaListAvailabilityZonesRequest()));
            int count = resp != null && resp.getAvailabilityZoneInfo() != null
                    ? resp.getAvailabilityZoneInfo().size()
                    : 0;
            return "ECS 计算服务 API 连通正常（可用区数: " + count + "）";
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("ECS 连通性探测失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 ECS SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public RemoteConsoleOutcome getRemoteConsole(String cloudInstanceId) {
        try {
            ShowServerRemoteConsoleRequest req = new ShowServerRemoteConsoleRequest()
                    .withServerId(cloudInstanceId)
                    .withBody(new ShowServerRemoteConsoleRequestBody()
                            .withRemoteConsole(new GetServerRemoteConsoleOption()
                                    .withProtocol(GetServerRemoteConsoleOption.ProtocolEnum.VNC)
                                    .withType(GetServerRemoteConsoleOption.TypeEnum.NOVNC)));
            ShowServerRemoteConsoleResponse resp = call("showServerRemoteConsole", false,
                    () -> getClient().showServerRemoteConsole(req));
            ServerRemoteConsole rc = resp != null ? resp.getRemoteConsole() : null;
            if (rc == null || !StringUtils.hasText(rc.getUrl())) {
                throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云未返回有效的 Web VNC 控制台地址");
            }
            return new RemoteConsoleOutcome(
                    rc.getUrl(),
                    StringUtils.hasText(rc.getProtocol()) ? rc.getProtocol() : "vnc",
                    StringUtils.hasText(rc.getType()) ? rc.getType() : "novnc"
            );
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("获取云主机 Web VNC 控制台失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 VNC 控制台 SDK 异常: " + ex.getMessage());
        }
    }

    @Override
    public List<CloudServerSnapshot> listCloudServers() {
        try {
            int limit = httpConfigFactory.getSyncPageSize();
            PaginationGuard.PaginatedResult<ServerDetail> paged = PaginationGuard.paginateByMarker(
                    httpConfigFactory.getMaxSyncPages(),
                    limit,
                    marker -> {
                        ListServersDetailsRequest req = new ListServersDetailsRequest().withLimit(limit);
                        if (StringUtils.hasText(marker)) {
                            req.withMarker(marker);
                        }
                        ListServersDetailsResponse resp = call("listServersDetails", true,
                                () -> getClient().listServersDetails(req));
                        return resp != null && resp.getServers() != null ? resp.getServers() : List.of();
                    },
                    ServerDetail::getId
            );
            return paged.items().stream()
                    .filter(s -> StringUtils.hasText(s.getId()))
                    .map(this::toServerSnapshot)
                    .toList();
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询华为云 ECS 实例列表失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云查询 ECS 列表 SDK 异常: " + ex.getMessage());
        }
    }

    private CloudServerSnapshot toServerSnapshot(ServerDetail detail) {
        String flavorId = detail.getFlavor() != null && StringUtils.hasText(detail.getFlavor().getId())
                ? detail.getFlavor().getId()
                : "unknown";
        int vcpu = parsePositiveInt(detail.getFlavor() != null ? detail.getFlavor().getVcpus() : null, 1);
        int ramMb = parsePositiveInt(detail.getFlavor() != null ? detail.getFlavor().getRam() : null, 1024);
        int memoryGb = Math.max(1, ramMb / 1024);
        String imageId = detail.getImage() != null && StringUtils.hasText(detail.getImage().getId())
                ? detail.getImage().getId()
                : "unknown";
        String privateIp = extractPrivateIp(detail);
        String publicIp = extractPublicIp(detail);
        String vpcCloudId = detail.getMetadata() != null ? detail.getMetadata().get("vpc_id") : null;
        String sgCloudId = (detail.getSecurityGroups() != null && !detail.getSecurityGroups().isEmpty())
                ? detail.getSecurityGroups().get(0).getId()
                : null;
        Map<String, String> parsedTags = new LinkedHashMap<>();
        if (detail.getTags() != null) {
            for (String tagEntry : detail.getTags()) {
                if (StringUtils.hasText(tagEntry)) {
                    int eq = tagEntry.indexOf('=');
                    if (eq > 0) {
                        parsedTags.put(tagEntry.substring(0, eq), tagEntry.substring(eq + 1));
                    } else {
                        parsedTags.put(tagEntry, "");
                    }
                }
            }
        }
        return new CloudServerSnapshot(
                detail.getId(),
                StringUtils.hasText(detail.getName()) ? detail.getName() : detail.getId(),
                flavorId,
                vcpu,
                memoryGb,
                imageId,
                mapCloudStatus(detail.getStatus()),
                privateIp,
                publicIp,
                40,
                "GPSSD",
                detail.getKeyName(),
                vpcCloudId,
                null,
                sgCloudId,
                parsedTags
        );
    }

    private int parsePositiveInt(String val, int fallback) {
        if (!StringUtils.hasText(val)) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(val.trim());
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private String extractPublicIp(ServerDetail detail) {
        Map<String, List<ServerAddress>> addresses = detail.getAddresses();
        if (addresses == null || addresses.isEmpty()) {
            return null;
        }
        return addresses.values().stream()
                .flatMap(List::stream)
                .filter(a -> ServerAddress.OsEXTIPSTypeEnum.FLOATING.equals(a.getOsEXTIPSType()))
                .map(ServerAddress::getAddr)
                .filter(StringUtils::hasText)
                .findFirst()
                .orElse(null);
    }

    private EcsClient getClient() {
        if (ecsClient == null) {
            synchronized (this) {
                if (ecsClient == null) {
                    CloudProperties.HuaweiCloud hc = cloudProperties.getHuaweicloud();
                    String resolvedProjectId = cloudProjectResolver != null
                            ? cloudProjectResolver.resolveProjectId()
                            : hc.getProjectId();
                    if (!StringUtils.hasText(hc.getAk()) || !StringUtils.hasText(hc.getSk())
                            || !StringUtils.hasText(resolvedProjectId)) {
                        throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                                "华为云 AK/SK 或 ProjectId 未配置，无法调用真实 ECS 接口");
                    }
                    BasicCredentials credentials = new BasicCredentials()
                            .withAk(hc.getAk())
                            .withSk(hc.getSk())
                            .withProjectId(resolvedProjectId);
                    ecsClient = EcsClient.newBuilder()
                            .withCredential(credentials)
                            .withRegion(EcsRegion.valueOf(hc.getRegion()))
                            .withHttpConfig(httpConfigFactory.buildHttpConfig())
                            .build();
                }
            }
        }
        return ecsClient;
    }

    @Override
    public EcsCreateOutcome createInstance(EcsCreateSpec spec) {
        try {
            int diskSizeGb = spec.systemDiskGb() != null && spec.systemDiskGb() >= 40
                    ? spec.systemDiskGb()
                    : 40;
            PrePaidServerRootVolume.VolumetypeEnum volumeType = resolveRootVolumeType(spec.systemDiskType());

            PrePaidServer server = new PrePaidServer()
                    .withName(spec.instanceName())
                    .withFlavorRef(spec.flavorId())
                    .withImageRef(spec.imageId())
                    .withCount(1)
                    .withRootVolume(new PrePaidServerRootVolume()
                            .withVolumetype(volumeType)
                            .withSize(diskSizeGb));

            String az = StringUtils.hasText(spec.availabilityZone())
                    ? spec.availabilityZone().trim()
                    : resolveFirstAvailableAz();
            if (StringUtils.hasText(az)) {
                server.withAvailabilityZone(az);
            }

            if (StringUtils.hasText(spec.keypairCloudName())) {
                server.withKeyName(spec.keypairCloudName());
            } else if (StringUtils.hasText(spec.adminPassword())) {
                server.withAdminPass(spec.adminPassword());
            }
            if (StringUtils.hasText(spec.vpcCloudId())) {
                server.withVpcid(spec.vpcCloudId());
            }
            if (StringUtils.hasText(spec.subnetCloudId())) {
                server.withNics(List.of(new PrePaidServerNic().withSubnetId(spec.subnetCloudId())));
            }
            if (StringUtils.hasText(spec.securityGroupCloudId())) {
                server.withSecurityGroups(List.of(new PrePaidServerSecurityGroup().withId(spec.securityGroupCloudId())));
            }
            if (StringUtils.hasText(spec.userDataBase64())) {
                server.withUserData(spec.userDataBase64());
            }
            if (spec.tags() != null && !spec.tags().isEmpty()) {
                List<PrePaidServerTag> serverTags = spec.tags().entrySet().stream()
                        .map(e -> new PrePaidServerTag().withKey(e.getKey()).withValue(e.getValue()))
                        .toList();
                server.withServerTags(serverTags);
            }

            CreateServersRequest request = new CreateServersRequest()
                    .withBody(new CreateServersRequestBody().withServer(server));

            CreateServersResponse response = call("createServers", false,
                    () -> getClient().createServers(request));
            String serverId = (response != null && response.getServerIds() != null && !response.getServerIds().isEmpty())
                    ? response.getServerIds().get(0)
                    : null;
            String jobId = response != null ? response.getJobId() : null;

            if (StringUtils.hasText(jobId)) {
                String resolvedFromJob = waitForJobAndExtractServerId(jobId);
                if (!StringUtils.hasText(serverId) && StringUtils.hasText(resolvedFromJob)) {
                    serverId = resolvedFromJob;
                }
            }

            String privateIp = null;
            String status = "RUNNING";
            if (StringUtils.hasText(serverId)) {
                String targetServerId = serverId;
                ShowServerResponse detailResp = call("showServer", true,
                        () -> getClient().showServer(new ShowServerRequest().withServerId(targetServerId)));
                if (detailResp != null && detailResp.getServer() != null) {
                    privateIp = extractPrivateIp(detailResp.getServer());
                    status = mapCloudStatus(detailResp.getServer().getStatus());
                }
            }
            return new EcsCreateOutcome(serverId, jobId, privateIp, status);
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("创建云主机失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云 ECS SDK 调用异常: " + ex.getMessage());
        }
    }

    @Override
    public void startInstance(String cloudInstanceId) {
        try {
            BatchStartServersRequest req = new BatchStartServersRequest()
                    .withBody(new BatchStartServersRequestBody()
                            .withOsStart(new BatchStartServersOption()
                                    .withServers(List.of(new ServerId().withId(cloudInstanceId)))));
            call("batchStartServers", false, () -> getClient().batchStartServers(req));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("启动云主机失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云启动云主机异常: " + ex.getMessage());
        }
    }

    @Override
    public void stopInstance(String cloudInstanceId) {
        try {
            BatchStopServersRequest req = new BatchStopServersRequest()
                    .withBody(new BatchStopServersRequestBody()
                            .withOsStop(new BatchStopServersOption()
                                    .withType(BatchStopServersOption.TypeEnum.SOFT)
                                    .withServers(List.of(new ServerId().withId(cloudInstanceId)))));
            call("batchStopServers", false, () -> getClient().batchStopServers(req));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("关闭云主机失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云关闭云主机异常: " + ex.getMessage());
        }
    }

    @Override
    public void rebootInstance(String cloudInstanceId) {
        rebootServer(cloudInstanceId, "SOFT");
    }

    @Override
    public String rebootServer(String cloudInstanceId, String rebootType) {
        try {
            BatchRebootSeversOption.TypeEnum typeEnum = "HARD".equalsIgnoreCase(rebootType)
                    ? BatchRebootSeversOption.TypeEnum.HARD
                    : BatchRebootSeversOption.TypeEnum.SOFT;
            BatchRebootServersRequest req = new BatchRebootServersRequest()
                    .withBody(new BatchRebootServersRequestBody()
                            .withReboot(new BatchRebootSeversOption()
                                    .withType(typeEnum)
                                    .withServers(List.of(new ServerId().withId(cloudInstanceId)))));
            BatchRebootServersResponse resp = call("batchRebootServers", false, () -> getClient().batchRebootServers(req));
            String jobId = resp != null ? resp.getJobId() : null;
            if (StringUtils.hasText(jobId)) {
                waitForJobCompletion(jobId, "重启云主机失败", 20);
            }
            return jobId;
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("重启云主机失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云重启云主机异常: " + ex.getMessage());
        }
    }

    @Override
    public List<ResizeFlavorCandidate> listResizeFlavors(String cloudInstanceId, String currentFlavorId) {
        try {
            int limit = httpConfigFactory.getSyncPageSize();
            PaginationGuard.PaginatedResult<ListResizeFlavorsResult> paged = PaginationGuard.paginateByMarker(
                    httpConfigFactory.getMaxSyncPages(),
                    limit,
                    marker -> {
                        ListResizeFlavorsRequest req = new ListResizeFlavorsRequest().withLimit(limit);
                        if (StringUtils.hasText(cloudInstanceId)) {
                            req.withInstanceUuid(cloudInstanceId);
                        } else if (StringUtils.hasText(currentFlavorId)) {
                            req.withSourceFlavorId(currentFlavorId);
                        }
                        if (StringUtils.hasText(marker)) {
                            req.withMarker(marker);
                        }
                        ListResizeFlavorsResponse resp = call("listResizeFlavors", true,
                                () -> getClient().listResizeFlavors(req));
                        return resp != null && resp.getFlavors() != null ? resp.getFlavors() : List.of();
                    },
                    ListResizeFlavorsResult::getId
            );
            return paged.items().stream()
                    .filter(r -> StringUtils.hasText(r.getId()))
                    .map(r -> {
                        int vcpu = parsePositiveInt(r.getVcpus(), 1);
                        int ramMb = r.getRam() != null && r.getRam() > 0 ? r.getRam() : 1024;
                        int memGb = Math.max(1, ramMb / 1024);
                        String displayName = StringUtils.hasText(r.getName()) ? r.getName() : r.getId();
                        boolean disabled = Boolean.TRUE.equals(r.getOsFLVDISABLEDDisabled());
                        return new ResizeFlavorCandidate(r.getId(), displayName, vcpu, memGb, disabled);
                    })
                    .toList();
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询可变更规格列表失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云查询可变更规格异常: " + ex.getMessage());
        }
    }

    @Override
    public String resizeServer(String cloudInstanceId, String targetFlavorId, String mode) {
        try {
            ResizePrePaidServerOption option = new ResizePrePaidServerOption()
                    .withFlavorRef(targetFlavorId);
            if (StringUtils.hasText(mode)) {
                option.withMode(mode.trim());
            }
            ResizeServerRequest req = new ResizeServerRequest()
                    .withServerId(cloudInstanceId)
                    .withBody(new ResizeServerRequestBody().withResize(option));
            ResizeServerResponse resp = call("resizeServer", false, () -> getClient().resizeServer(req));
            String jobId = resp != null ? resp.getJobId() : null;
            if (StringUtils.hasText(jobId)) {
                waitForJobCompletion(jobId, "变更云主机规格失败", 30);
            }
            return jobId;
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("变更云主机规格失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云变更规格异常: " + ex.getMessage());
        }
    }

    @Override
    public String reinstallServerOs(String cloudInstanceId,
                                    String authType,
                                    String adminPass,
                                    String keypairCloudName,
                                    String userDataBase64) {
        try {
            ReinstallServerWithCloudInitOption option = new ReinstallServerWithCloudInitOption();
            if ("KEYPAIR".equalsIgnoreCase(authType) && StringUtils.hasText(keypairCloudName)) {
                option.withKeyname(keypairCloudName);
            } else if (StringUtils.hasText(adminPass)) {
                option.withAdminpass(adminPass);
            }
            if (StringUtils.hasText(userDataBase64)) {
                option.withMetadata(new ReinstallSeverMetadata().withUserData(userDataBase64));
            }
            ReinstallServerWithCloudInitRequest req = new ReinstallServerWithCloudInitRequest()
                    .withServerId(cloudInstanceId)
                    .withBody(new ReinstallServerWithCloudInitRequestBody().withOsReinstall(option));
            ReinstallServerWithCloudInitResponse resp = call("reinstallServerWithCloudInit", false,
                    () -> getClient().reinstallServerWithCloudInit(req));
            String jobId = resp != null ? resp.getJobId() : null;
            if (StringUtils.hasText(jobId)) {
                waitForJobCompletion(jobId, "重装操作系统失败", 30);
            }
            return jobId;
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("重装操作系统失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云重装系统异常: " + ex.getMessage());
        }
    }

    @Override
    public String changeServerOs(String cloudInstanceId,
                                 String imageId,
                                 String authType,
                                 String adminPass,
                                 String keypairCloudName,
                                 String userDataBase64) {
        try {
            ChangeServerOsWithCloudInitOption option = new ChangeServerOsWithCloudInitOption()
                    .withImageid(imageId);
            if ("KEYPAIR".equalsIgnoreCase(authType) && StringUtils.hasText(keypairCloudName)) {
                option.withKeyname(keypairCloudName);
            } else if (StringUtils.hasText(adminPass)) {
                option.withAdminpass(adminPass);
            }
            if (StringUtils.hasText(userDataBase64)) {
                option.withMetadata(new ChangeSeversOsMetadata().withUserData(userDataBase64));
            }
            ChangeServerOsWithCloudInitRequest req = new ChangeServerOsWithCloudInitRequest()
                    .withServerId(cloudInstanceId)
                    .withBody(new ChangeServerOsWithCloudInitRequestBody().withOsChange(option));
            ChangeServerOsWithCloudInitResponse resp = call("changeServerOsWithCloudInit", false,
                    () -> getClient().changeServerOsWithCloudInit(req));
            String jobId = resp != null ? resp.getJobId() : null;
            if (StringUtils.hasText(jobId)) {
                waitForJobCompletion(jobId, "切换操作系统失败", 30);
            }
            return jobId;
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("切换操作系统失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云切换系统异常: " + ex.getMessage());
        }
    }

    @Override
    public void resetPassword(String cloudInstanceId, String newPassword) {
        try {
            ResetServerPasswordRequest req = new ResetServerPasswordRequest()
                    .withServerId(cloudInstanceId)
                    .withBody(new ResetServerPasswordRequestBody()
                            .withResetPassword(new ResetServerPasswordOption()
                                    .withNewPassword(newPassword)
                                    .withIsCheckPassword(true)));
            call("resetServerPassword", false, () -> getClient().resetServerPassword(req));
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("重置密码失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云重置密码异常: " + ex.getMessage());
        }
    }

    @Override
    public void deleteInstance(String cloudInstanceId) {
        try {
            DeleteServersRequest req = new DeleteServersRequest()
                    .withBody(new DeleteServersRequestBody()
                            .withDeletePublicip(false)
                            .withDeleteVolume(false)
                            .withServers(List.of(new ServerId().withId(cloudInstanceId))));
            DeleteServersResponse resp = call("deleteServers", false, () -> getClient().deleteServers(req));
            if (resp != null && StringUtils.hasText(resp.getJobId())) {
                waitForJobAndExtractServerId(resp.getJobId());
            }
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("删除云主机失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云删除云主机异常: " + ex.getMessage());
        }
    }

    @Override
    public String queryInstanceStatus(String cloudInstanceId) {
        try {
            ShowServerResponse resp = call("showServer", true,
                    () -> getClient().showServer(new ShowServerRequest().withServerId(cloudInstanceId)));
            if (resp != null && resp.getServer() != null) {
                return mapCloudStatus(resp.getServer().getStatus());
            }
            return "UNKNOWN";
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("查询云主机状态失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云查询状态异常: " + ex.getMessage());
        }
    }

    @Override
    public void syncInstanceTags(String cloudInstanceId, Map<String, String> desiredTags) {
        if (!StringUtils.hasText(cloudInstanceId) || cloudInstanceId.startsWith("pending-")) {
            return;
        }
        try {
            ShowServerTagsResponse currentResp = call("showServerTags", true,
                    () -> getClient().showServerTags(new ShowServerTagsRequest().withServerId(cloudInstanceId)));
            Map<String, String> existingMap = new LinkedHashMap<>();
            if (currentResp != null && currentResp.getTags() != null) {
                for (ServerTag tag : currentResp.getTags()) {
                    if (StringUtils.hasText(tag.getKey())) {
                        existingMap.put(tag.getKey(), tag.getValue());
                    }
                }
            }

            Map<String, String> targetMap = desiredTags != null ? desiredTags : Map.of();
            List<ServerTag> toDelete = new ArrayList<>();
            for (Map.Entry<String, String> entry : existingMap.entrySet()) {
                if (!targetMap.containsKey(entry.getKey())
                        || !Objects.equals(targetMap.get(entry.getKey()), entry.getValue())) {
                    toDelete.add(new ServerTag().withKey(entry.getKey()).withValue(entry.getValue()));
                }
            }

            if (!toDelete.isEmpty()) {
                call("batchDeleteServerTags", false, () -> getClient().batchDeleteServerTags(new BatchDeleteServerTagsRequest()
                        .withServerId(cloudInstanceId)
                        .withBody(new BatchDeleteServerTagsRequestBody()
                                .withAction(BatchDeleteServerTagsRequestBody.ActionEnum.DELETE)
                                .withTags(toDelete))));
            }

            List<BatchAddServerTag> toAdd = new ArrayList<>();
            for (Map.Entry<String, String> entry : targetMap.entrySet()) {
                if (!existingMap.containsKey(entry.getKey())
                        || !Objects.equals(existingMap.get(entry.getKey()), entry.getValue())) {
                    toAdd.add(new BatchAddServerTag().withKey(entry.getKey()).withValue(entry.getValue()));
                }
            }

            if (!toAdd.isEmpty()) {
                call("batchCreateServerTags", false, () -> getClient().batchCreateServerTags(new BatchCreateServerTagsRequest()
                        .withServerId(cloudInstanceId)
                        .withBody(new BatchCreateServerTagsRequestBody()
                                .withAction(BatchCreateServerTagsRequestBody.ActionEnum.CREATE)
                                .withTags(toAdd))));
            }
        } catch (ServiceResponseException ex) {
            throw HuaweiCloudErrorTranslator.translate("同步云主机标签失败", ex);
        } catch (SdkException ex) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "华为云同步标签异常: " + ex.getMessage());
        }
    }

    private String resolveFirstAvailableAz() {
        try {
            NovaListAvailabilityZonesResponse azResp = call("novaListAvailabilityZones", true,
                    () -> getClient().novaListAvailabilityZones(new NovaListAvailabilityZonesRequest()));
            if (azResp == null || azResp.getAvailabilityZoneInfo() == null) {
                return null;
            }
            return azResp.getAvailabilityZoneInfo().stream()
                    .filter(z -> StringUtils.hasText(z.getZoneName()))
                    .filter(z -> z.getZoneState() == null || Boolean.TRUE.equals(z.getZoneState().getAvailable()))
                    .map(NovaAvailabilityZone::getZoneName)
                    .findFirst()
                    .orElse(null);
        } catch (Exception ex) {
            return null;
        }
    }

    private String waitForJobAndExtractServerId(String jobId) {
        ShowJobResponse job = pollJob(jobId, "华为云任务执行失败", 15, false);
        return job != null ? extractServerIdFromJob(job) : null;
    }

    private void waitForJobCompletion(String jobId, String actionPrefix, int maxAttempts) {
        pollJob(jobId, actionPrefix, maxAttempts, true);
    }

    private ShowJobResponse pollJob(String jobId, String actionPrefix, int maxAttempts, boolean throwOnTimeout) {
        for (int i = 0; i < maxAttempts; i++) {
            ShowJobResponse job = call("showJob", true,
                    () -> getClient().showJob(new ShowJobRequest().withJobId(jobId)));
            if (job == null || job.getStatus() == null) {
                return null;
            }
            if (ShowJobResponse.StatusEnum.SUCCESS.equals(job.getStatus())) {
                return job;
            }
            if (ShowJobResponse.StatusEnum.FAIL.equals(job.getStatus())) {
                throw translateJobFailure(actionPrefix, job);
            }
            if (i + 1 >= maxAttempts) {
                break;
            }
            try {
                Thread.sleep(2000L);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                if (throwOnTimeout) {
                    throw new BusinessException(ErrorCode.CLOUD_API_ERROR, actionPrefix + "（等待云端异步任务被中断）");
                }
                return null;
            }
        }
        if (throwOnTimeout) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                    actionPrefix + "（云端异步任务超时未完成，jobId=" + jobId + "）");
        }
        return null;
    }

    private BusinessException translateJobFailure(String actionPrefix, ShowJobResponse job) {
        String subErrorCode = null;
        StringBuilder subReasons = new StringBuilder();
        if (job.getEntities() != null && job.getEntities().getSubJobs() != null) {
            for (SubJob sub : job.getEntities().getSubJobs()) {
                boolean subFailed = SubJob.StatusEnum.FAIL.equals(sub.getStatus())
                        || StringUtils.hasText(sub.getErrorCode())
                        || StringUtils.hasText(sub.getFailReason());
                SubJobEntities subEntities = sub.getEntities();
                String subEntityMsg = subEntities != null ? subEntities.getErrorcodeMessage() : null;
                if (subFailed || StringUtils.hasText(subEntityMsg)) {
                    if (!StringUtils.hasText(subErrorCode) && StringUtils.hasText(sub.getErrorCode())) {
                        subErrorCode = sub.getErrorCode();
                    }
                    appendReason(subReasons, sub.getFailReason());
                    appendReason(subReasons, subEntityMsg);
                }
            }
        }
        String effectiveCode = StringUtils.hasText(subErrorCode) ? subErrorCode : job.getErrorCode();
        StringBuilder combinedReason = new StringBuilder();
        appendReason(combinedReason, subReasons.toString());
        if (!StringUtils.hasText(subReasons.toString())) {
            appendReason(combinedReason, job.getFailReason());
        } else if (StringUtils.hasText(job.getFailReason())
                && !subReasons.toString().contains(job.getFailReason())) {
            appendReason(combinedReason, job.getFailReason());
        }
        String reason = combinedReason.length() > 0 ? combinedReason.toString() : "云端任务执行失败";
        return HuaweiCloudErrorTranslator.translateJobFailure(actionPrefix, effectiveCode, reason);
    }

    private static void appendReason(StringBuilder sb, String part) {
        if (!StringUtils.hasText(part)) {
            return;
        }
        String trimmed = part.trim();
        if (sb.indexOf(trimmed) >= 0) {
            return;
        }
        if (sb.length() > 0) {
            sb.append("；");
        }
        sb.append(trimmed);
    }

    private String extractServerIdFromJob(ShowJobResponse job) {
        if (job.getEntities() == null) {
            return null;
        }
        if (StringUtils.hasText(job.getEntities().getServerId())) {
            return job.getEntities().getServerId();
        }
        if (job.getEntities().getSubJobs() != null) {
            for (SubJob sub : job.getEntities().getSubJobs()) {
                if (sub.getEntities() != null && StringUtils.hasText(sub.getEntities().getServerId())) {
                    return sub.getEntities().getServerId();
                }
            }
        }
        return null;
    }

    private String extractPrivateIp(ServerDetail detail) {
        Map<String, List<ServerAddress>> addresses = detail.getAddresses();
        if (addresses == null || addresses.isEmpty()) {
            return null;
        }
        return addresses.values().stream()
                .flatMap(List::stream)
                .map(ServerAddress::getAddr)
                .filter(StringUtils::hasText)
                .findFirst()
                .orElse(null);
    }

    private String mapCloudStatus(String cloudStatus) {
        if (!StringUtils.hasText(cloudStatus)) {
            return "ERROR";
        }
        return switch (cloudStatus.toUpperCase()) {
            case "ACTIVE" -> "RUNNING";
            case "SHUTOFF" -> "STOPPED";
            case "BUILD" -> "CREATING";
            case "REBOOT", "HARD_REBOOT" -> "REBOOTING";
            case "RESIZE", "VERIFY_RESIZE", "REVERT_RESIZE" -> "RESIZING";
            case "REBUILD" -> "REINSTALLING";
            case "DELETED" -> "DELETED";
            default -> cloudStatus.toUpperCase();
        };
    }

    private PrePaidServerRootVolume.VolumetypeEnum resolveRootVolumeType(String diskType) {
        if (!StringUtils.hasText(diskType)) {
            return PrePaidServerRootVolume.VolumetypeEnum.GPSSD;
        }
        return switch (diskType.trim().toUpperCase()) {
            case "SSD" -> PrePaidServerRootVolume.VolumetypeEnum.SSD;
            case "SAS" -> PrePaidServerRootVolume.VolumetypeEnum.SAS;
            default -> PrePaidServerRootVolume.VolumetypeEnum.GPSSD;
        };
    }
}
