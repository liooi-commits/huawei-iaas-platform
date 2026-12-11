package com.biyelunwen.iaas.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "iaas")
public class IaasProperties {

    private Cache cache = new Cache();
    private Scheduler scheduler = new Scheduler();
    private CloudHttp cloudHttp = new CloudHttp();
    private CloudLog cloudLog = new CloudLog();
    private CloudSync cloudSync = new CloudSync();

    @Data
    public static class Cache {
        private long ecsListTtlSeconds = 60L;
        private long cesMetricsTtlSeconds = 30L;
        private long cloudCatalogTtlSeconds = 300L;
        private long cloudPricingTtlSeconds = 1800L;
        private long cloudIamProjectsTtlSeconds = 600L;
        private long cloudBssBalanceTtlSeconds = 300L;
    }

    @Data
    public static class Scheduler {
        private boolean autoShutdownEnabled = true;
        private String autoShutdownCron = "0 0/5 * * * ?";
        private boolean alertEvalEnabled = true;
        private String alertEvalCron = "0 0/2 * * * ?";
        private long alertCooldownSeconds = 300L;
        private boolean leaseReclaimEnabled = true;
        private String leaseReclaimCron = "0 0/5 * * * ?";
    }

    @Data
    public static class CloudHttp {
        private int connectTimeoutMs = 5000;
        private int readTimeoutMs = 15000;
        private int maxRetries = 2;
        private long retryBaseDelayMs = 300L;
    }

    @Data
    public static class CloudLog {
        private int retentionDays = 14;
        private long maxRows = 50000L;
        private String cleanupCron = "0 30 3 * * ?";
    }

    @Data
    public static class CloudSync {
        private int maxPages = 100;
        private long lockTtlSeconds = 300L;
        private long taskTtlSeconds = 1800L;
        private int pageSize = 100;
    }
}
