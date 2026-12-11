package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.util.HuaweiFlavorCatalog;
import com.biyelunwen.iaas.vo.AvailabilityZoneVO;
import com.biyelunwen.iaas.vo.FlavorOptionVO;
import com.biyelunwen.iaas.vo.ImageOptionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockCloudCatalogClient implements CloudCatalogClient {

    private final CloudProperties cloudProperties;

    @Override
    public String probeConnectivity() {
        return "Mock IMS 镜像目录适配器就绪（支持标准 Linux 实验镜像目录）";
    }

    @Override
    public List<AvailabilityZoneVO> listAvailabilityZones() {
        String region = (cloudProperties.getHuaweicloud() != null
                && StringUtils.hasText(cloudProperties.getHuaweicloud().getRegion()))
                ? cloudProperties.getHuaweicloud().getRegion().trim()
                : "cn-north-4";
        return List.of(
                new AvailabilityZoneVO(region + "a", "可用区 1 (" + region + "a)", true),
                new AvailabilityZoneVO(region + "b", "可用区 2 (" + region + "b)", true),
                new AvailabilityZoneVO(region + "c", "可用区 3 (" + region + "c)", true)
        );
    }

    @Override
    public List<ImageOptionVO> listPublicImages() {
        return List.of(
                new ImageOptionVO("ubuntu-22.04-server-amd64", "Ubuntu 22.04 LTS 64bit", "Linux", "22.04", 40, "mock"),
                new ImageOptionVO("centos-7.9-x86_64", "CentOS 7.9 64bit", "Linux", "7.9", 40, "mock"),
                new ImageOptionVO("openeuler-22.03-lts", "openEuler 22.03 LTS 64bit", "Linux", "22.03", 40, "mock")
        );
    }

    @Override
    public List<FlavorOptionVO> listOfficialFlavors(String availabilityZone) {
        return HuaweiFlavorCatalog.OFFICIAL_FLAVORS.stream()
                .map(f -> new FlavorOptionVO(
                        f.flavorId(),
                        f.name(),
                        f.vcpu(),
                        f.memoryGb(),
                        f.hourlyPrice(),
                        f.description(),
                        "mock"
                ))
                .toList();
    }
}
