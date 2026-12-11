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
public class EcsSpecVO {

    private String cloudMode;
    private String region;
    private String defaultAuthType;
    private List<FlavorOption> flavors;
    private List<ImageOption> images;
    private List<AvailabilityZoneVO> availabilityZones;
    private CustomOptions customOptions;
    private List<OfficialFlavorItem> officialFlavorMap;
    private List<UserDataTemplateItem> userDataTemplates;

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class FlavorOption {
        private String flavorId;
        private String name;
        private Integer vcpu;
        private Integer memoryGb;
        private String description;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class ImageOption {
        private String imageId;
        private String name;
        private String osType;
        private String osVersion;
        private Integer minDiskGb;
        private String source;

        public ImageOption(String imageId, String name, String osType) {
            this(imageId, name, osType, null, 40, "mock");
        }
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CustomOptions {
        private List<Integer> vcpuOptions;
        private List<Integer> memoryOptions;
        private List<String> diskTypes;
        private int minSystemDiskGb;
        private int maxSystemDiskGb;
        private List<Integer> leasePresets;
        private int maxLeaseHoursForUser;
        private int maxLeaseHoursForAdmin;
        private String defaultLeaseAction;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class OfficialFlavorItem {
        private String flavorId;
        private String name;
        private int vcpu;
        private int memoryGb;
        private double hourlyPrice;
        private String description;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class UserDataTemplateItem {
        private String id;
        private String name;
        private String description;
        private String script;
    }
}
