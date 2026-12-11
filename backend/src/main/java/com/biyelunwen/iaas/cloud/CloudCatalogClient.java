package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.vo.AvailabilityZoneVO;
import com.biyelunwen.iaas.vo.FlavorOptionVO;
import com.biyelunwen.iaas.vo.ImageOptionVO;

import java.util.List;

public interface CloudCatalogClient {

    default String probeConnectivity() {
        return "IMS catalog adapter ready";
    }

    List<AvailabilityZoneVO> listAvailabilityZones();

    List<ImageOptionVO> listPublicImages();

    List<FlavorOptionVO> listOfficialFlavors(String availabilityZone);
}
