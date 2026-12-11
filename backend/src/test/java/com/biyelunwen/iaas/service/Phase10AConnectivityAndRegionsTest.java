package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudCatalogClient;
import com.biyelunwen.iaas.cloud.CloudCesClient;
import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.cloud.CloudEvsClient;
import com.biyelunwen.iaas.cloud.CloudIamClient;
import com.biyelunwen.iaas.cloud.CloudIamClient.CloudProjectInfo;
import com.biyelunwen.iaas.cloud.CloudNetworkClient;
import com.biyelunwen.iaas.cloud.CloudObsClient;
import com.biyelunwen.iaas.cloud.MockCloudCatalogClient;
import com.biyelunwen.iaas.cloud.MockCloudCesClient;
import com.biyelunwen.iaas.cloud.MockCloudEcsClient;
import com.biyelunwen.iaas.cloud.MockCloudEvsClient;
import com.biyelunwen.iaas.cloud.MockCloudIamClient;
import com.biyelunwen.iaas.cloud.MockCloudNetworkClient;
import com.biyelunwen.iaas.cloud.MockCloudObsClient;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.biyelunwen.iaas.vo.CloudConnectivityVO;
import com.biyelunwen.iaas.vo.CloudRegionStatusVO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class Phase10AConnectivityAndRegionsTest {

    @Test
    void mockModeConnectivityProbesAllSevenServicesWithIamFirstAndDiscoversRegions() {
        CloudProperties props = new CloudProperties();
        props.setMode("mock");
        props.getHuaweicloud().setRegion("cn-north-4");
        props.getHuaweicloud().setProjectId("");

        CloudIamClient mockIam = new MockCloudIamClient(props);
        CloudProjectResolver resolver = new CloudProjectResolver(props, mockIam);

        CloudConnectivityService service = new CloudConnectivityService(
                props,
                new MockCloudEcsClient(props),
                new MockCloudEvsClient(),
                new MockCloudObsClient(props),
                new MockCloudNetworkClient(),
                new MockCloudCesClient(),
                new MockCloudCatalogClient(props),
                mockIam,
                resolver
        );

        CloudConnectivityVO result = service.checkConnectivity();
        assertThat(result.getOverallStatus()).isEqualTo("UP");
        assertThat(result.getServices()).hasSize(7);
        assertThat(result.getServices())
                .extracting(CloudConnectivityVO.ServiceProbeVO::getServiceName)
                .containsExactly("IAM", "ECS", "IMS", "EVS", "OBS", "VPC_EIP", "CES");
        assertThat(result.getProjectIdSource()).isEqualTo(CloudProjectResolver.SOURCE_IAM_AUTO_DISCOVERED);
        assertThat(result.getMatchedProjectId()).isEqualTo("mock-project-cn-north-4");
        assertThat(result.getDiscoveredProjectCount()).isGreaterThanOrEqualTo(4);
        assertThat(result.getAvailableRegions()).contains("cn-north-4", "cn-east-3");
        assertThat(result.isProjectIdConfigured()).isTrue();

        List<CloudRegionStatusVO> regions = resolver.listAvailableRegions();
        CloudRegionStatusVO bj4 = regions.stream()
                .filter(r -> "cn-north-4".equals(r.getRegionId()))
                .findFirst()
                .orElseThrow();
        assertThat(bj4.isActive()).isTrue();
        assertThat(bj4.isAvailable()).isTrue();
        assertThat(bj4.getProjectId()).isEqualTo("mock-project-cn-north-4");
    }

    @Test
    void huaweicloudModeWithBlankProjectIdAutoDiscoversViaIamBeforeOtherProbes() {
        CloudProperties props = new CloudProperties();
        props.setMode("huaweicloud");
        props.getHuaweicloud().setAk("TEST_AK_UNIT_0001");
        props.getHuaweicloud().setSk("TEST_SK_UNIT_0001");
        props.getHuaweicloud().setRegion("cn-north-4");
        props.getHuaweicloud().setProjectId("");

        CloudIamClient iamClient = mock(CloudIamClient.class);
        when(iamClient.probeConnectivity()).thenReturn("IAM 连通正常");
        when(iamClient.listProjects()).thenReturn(List.of(
                new CloudProjectInfo("discovered-bj4-id", "cn-north-4", "dom-1", true),
                new CloudProjectInfo("discovered-sh1-id", "cn-east-3", "dom-1", true)
        ));

        CloudProjectResolver resolver = new CloudProjectResolver(props, iamClient);

        CloudEcsClient ecs = mock(CloudEcsClient.class);
        CloudCatalogClient ims = mock(CloudCatalogClient.class);
        CloudEvsClient evs = mock(CloudEvsClient.class);
        CloudObsClient obs = mock(CloudObsClient.class);
        CloudNetworkClient net = mock(CloudNetworkClient.class);
        CloudCesClient ces = mock(CloudCesClient.class);

        when(ecs.probeConnectivity()).thenReturn("ECS ok");
        when(ims.probeConnectivity()).thenReturn("IMS ok");
        when(evs.probeConnectivity()).thenReturn("EVS ok");
        when(obs.probeConnectivity()).thenReturn("OBS ok");
        when(net.probeConnectivity()).thenReturn("VPC ok");
        when(ces.probeConnectivity()).thenReturn("CES ok");

        CloudConnectivityService service = new CloudConnectivityService(
                props, ecs, evs, obs, net, ces, ims, iamClient, resolver
        );

        CloudConnectivityVO result = service.checkConnectivity();
        assertThat(result.getOverallStatus()).isEqualTo("UP");
        assertThat(result.isProjectIdConfigured()).isTrue();
        assertThat(result.getProjectIdSource()).isEqualTo(CloudProjectResolver.SOURCE_IAM_AUTO_DISCOVERED);
        assertThat(result.getMatchedProjectId()).isEqualTo("discovered-bj4-id");
        assertThat(result.getServices()).hasSize(7);
        assertThat(result.getServices()).allMatch(s -> "UP".equals(s.getStatus()));
    }

    @Test
    void huaweicloudModeWithoutAkSkReturnsSevenDownMissingCredentialsProbes() {
        CloudProperties props = new CloudProperties();
        props.setMode("huaweicloud");
        props.getHuaweicloud().setAk("your-ak-placeholder");
        props.getHuaweicloud().setSk("your-sk-secret");
        props.getHuaweicloud().setProjectId("");

        CloudIamClient iamClient = mock(CloudIamClient.class);
        CloudProjectResolver resolver = new CloudProjectResolver(props, iamClient);

        CloudConnectivityService service = new CloudConnectivityService(
                props,
                new MockCloudEcsClient(props),
                new MockCloudEvsClient(),
                new MockCloudObsClient(props),
                new MockCloudNetworkClient(),
                new MockCloudCesClient(),
                new MockCloudCatalogClient(props),
                iamClient,
                resolver
        );

        CloudConnectivityVO result = service.checkConnectivity();
        assertThat(result.getOverallStatus()).isEqualTo("DOWN");
        assertThat(result.getProjectIdSource()).isEqualTo(CloudProjectResolver.SOURCE_MISSING);
        assertThat(result.getServices()).hasSize(7);
        assertThat(result.getServices())
                .extracting(CloudConnectivityVO.ServiceProbeVO::getDiagnosticCategory)
                .containsOnly(HuaweiCloudErrorTranslator.CAT_MISSING_CREDENTIALS);
    }
}
