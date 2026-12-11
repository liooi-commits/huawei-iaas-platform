package com.biyelunwen.iaas.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "cloud")
public class CloudProperties {

    private String mode = "mock";
    private Mock mock = new Mock();
    private HuaweiCloud huaweicloud = new HuaweiCloud();

    @Data
    public static class Mock {
        private long asyncDelayMs = 1500L;
        private String obsStorageDir = "./uploads/mock-obs";
    }

    @Data
    public static class HuaweiCloud {
        private String ak = "";
        private String sk = "";
        private String projectId = "";
        private String region = "cn-north-4";
        private String obsEndpoint = "https://obs.cn-north-4.myhuaweicloud.com";
    }
}
