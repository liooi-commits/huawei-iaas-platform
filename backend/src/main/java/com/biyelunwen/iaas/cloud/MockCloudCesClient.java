package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.util.CesMetricSupport;
import com.biyelunwen.iaas.util.CesMetricSupport.MetricDefinition;
import com.biyelunwen.iaas.util.CesMetricSupport.RangeSpec;
import com.biyelunwen.iaas.vo.MetricDatapointVO;
import com.biyelunwen.iaas.vo.MetricSeriesVO;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockCloudCesClient implements CloudCesClient {

    private static final long BOOT_BURST_WINDOW_MS = 120_000L;

    @Override
    public String providerMode() {
        return "mock";
    }

    @Override
    public String probeConnectivity() {
        return "Mock CES 云监控适配器就绪（支持拟真时序曲线与压测演练）";
    }

    @Override
    public List<MetricSeriesVO> queryEcsMetrics(String cloudInstanceId, String instanceName, String range) {
        return queryEcsMetrics(cloudInstanceId, instanceName, range, CesQueryContext.empty());
    }

    @Override
    public List<MetricSeriesVO> queryEcsMetrics(String cloudInstanceId,
                                                String instanceName,
                                                String range,
                                                CesQueryContext context) {
        checkFailHook(cloudInstanceId, instanceName);
        RangeSpec rangeSpec = CesMetricSupport.requireRange(range);
        CesQueryContext ctx = context != null ? context : CesQueryContext.empty();
        String effectiveProfile = resolveEffectiveProfile(cloudInstanceId, instanceName, ctx.mockLoadProfile());
        boolean stopped = StringUtils.hasText(ctx.status()) && !"RUNNING".equalsIgnoreCase(ctx.status());

        long nowMs = System.currentTimeMillis();
        long stepMs = rangeSpec.stepSeconds() * 1000L;
        Long createdAtMs = CesMetricSupport.toEpochMs(ctx.createdAt());
        Long bootRefMs = ctx.lastStartedAt() != null
                ? CesMetricSupport.toEpochMs(ctx.lastStartedAt())
                : createdAtMs;

        long gridEndMs = createdAtMs != null ? nowMs : (nowMs / stepMs) * stepMs;
        long startMs = gridEndMs - (long) (rangeSpec.pointCount() - 1) * stepMs;

        List<MetricSeriesVO> seriesList = new ArrayList<>(CesMetricSupport.CORE_METRICS.size());
        for (MetricDefinition def : CesMetricSupport.CORE_METRICS) {
            List<MetricDatapointVO> datapoints = new ArrayList<>(rangeSpec.pointCount());
            for (int i = 0; i < rangeSpec.pointCount(); i++) {
                long ts = startMs + i * stepMs;
                boolean isLast = i == rangeSpec.pointCount() - 1;
                if (createdAtMs != null && ts < createdAtMs && !isLast) {
                    datapoints.add(new MetricDatapointVO(ts, null));
                } else if (stopped) {
                    datapoints.add(new MetricDatapointVO(ts, 0.0));
                } else {
                    long effectiveTs = (createdAtMs != null && ts < createdAtMs) ? Math.max(nowMs, createdAtMs) : ts;
                    double value = generateValue(
                            cloudInstanceId,
                            def.metricName(),
                            effectiveTs,
                            stepMs,
                            bootRefMs,
                            effectiveProfile,
                            isLegacyHighLoad(cloudInstanceId, instanceName)
                    );
                    datapoints.add(new MetricDatapointVO(ts, value));
                }
            }
            seriesList.add(CesMetricSupport.buildSeries(def, datapoints));
        }
        return seriesList;
    }

    @Override
    public double queryLatestMetric(String cloudInstanceId, String instanceName, String metricName) {
        return queryLatestMetric(cloudInstanceId, instanceName, metricName, CesQueryContext.empty());
    }

    @Override
    public double queryLatestMetric(String cloudInstanceId,
                                    String instanceName,
                                    String metricName,
                                    CesQueryContext context) {
        checkFailHook(cloudInstanceId, instanceName);
        MetricDefinition def = CesMetricSupport.requireMetric(metricName);
        CesQueryContext ctx = context != null ? context : CesQueryContext.empty();
        if (StringUtils.hasText(ctx.status()) && !"RUNNING".equalsIgnoreCase(ctx.status())) {
            return 0.0;
        }
        RangeSpec rangeSpec = CesMetricSupport.requireRange("15m");
        long stepMs = rangeSpec.stepSeconds() * 1000L;
        long nowMs = System.currentTimeMillis();
        long ts = ctx.createdAt() != null ? nowMs : (nowMs / stepMs) * stepMs;
        Long bootRefMs = ctx.lastStartedAt() != null
                ? CesMetricSupport.toEpochMs(ctx.lastStartedAt())
                : CesMetricSupport.toEpochMs(ctx.createdAt());

        return generateValue(
                cloudInstanceId,
                def.metricName(),
                ts,
                stepMs,
                bootRefMs,
                resolveEffectiveProfile(cloudInstanceId, instanceName, ctx.mockLoadProfile()),
                isLegacyHighLoad(cloudInstanceId, instanceName)
        );
    }

    private void checkFailHook(String cloudInstanceId, String instanceName) {
        if (containsIgnoreCase(cloudInstanceId, "fail-cloud")
                || containsIgnoreCase(instanceName, "fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud CES API error");
        }
    }

    private boolean isLegacyHighLoad(String cloudInstanceId, String instanceName) {
        return containsIgnoreCase(cloudInstanceId, "high-load")
                || containsIgnoreCase(instanceName, "high-load");
    }

    private String resolveEffectiveProfile(String cloudInstanceId, String instanceName, String requestedProfile) {
        if (StringUtils.hasText(requestedProfile) && !"NORMAL".equalsIgnoreCase(requestedProfile)) {
            return requestedProfile.trim().toUpperCase(Locale.ROOT);
        }
        if (isLegacyHighLoad(cloudInstanceId, instanceName)) {
            return "CPU_SPIKE";
        }
        return "NORMAL";
    }

    private boolean containsIgnoreCase(String value, String token) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(token);
    }

    private double generateValue(String cloudInstanceId,
                                 String metricName,
                                 long timestampMs,
                                 long stepMs,
                                 Long bootRefMs,
                                 String profile,
                                 boolean legacyHighLoad) {
        int seed = Objects.hash(cloudInstanceId == null ? "" : cloudInstanceId, metricName);
        double seedPhase = (Math.abs(seed % 360)) * Math.PI / 180.0;
        long bucket = timestampMs / Math.max(1L, stepMs);
        double phase = seedPhase + bucket * 0.45;
        double wave = Math.sin(phase);
        double ripple = Math.cos(phase * 1.7) * 0.5;
        double jitter = ((Math.abs(Objects.hash(seed, bucket)) % 100) / 100.0 - 0.5) * 1.6;

        double bootDecay = 0.0;
        if (bootRefMs != null) {
            long uptimeMs = timestampMs - bootRefMs;
            if (uptimeMs >= 0 && uptimeMs <= BOOT_BURST_WINDOW_MS) {
                bootDecay = 1.0 - (uptimeMs / (double) BOOT_BURST_WINDOW_MS);
            }
        }

        double raw = switch (metricName) {
            case "cpu_util" -> {
                if ("CPU_SPIKE".equals(profile)) {
                    yield 92.0 + 3.2 * wave + 0.6 * ripple;
                }
                double steady = 18.0 + 5.2 * wave + 1.8 * ripple + jitter;
                double bootBoost = bootDecay > 0 ? 38.0 * bootDecay : 0.0;
                yield steady + bootBoost;
            }
            case "disk_read_bytes_rate" -> {
                if ("DISK_IO_SPIKE".equals(profile)) {
                    yield 27000.0 + 6500.0 * wave + 1500.0 * ripple;
                }
                if (legacyHighLoad) {
                    yield 18000.0 + 4200.0 * wave + 800.0 * ripple;
                }
                yield 420.0 + 200.0 * wave + 80.0 * ripple + (bootDecay * 1800.0);
            }
            case "disk_write_bytes_rate" -> {
                if ("DISK_IO_SPIKE".equals(profile)) {
                    yield 24000.0 + 5000.0 * Math.cos(phase) + 1200.0 * ripple;
                }
                if (legacyHighLoad) {
                    yield 13500.0 + 3100.0 * Math.cos(phase) + 600.0 * ripple;
                }
                yield 280.0 + 150.0 * Math.cos(phase) + 60.0 * ripple + (bootDecay * 900.0);
            }
            case "network_incoming_bytes_rate" -> {
                if ("NET_SPIKE".equals(profile)) {
                    yield 36000.0 + 9000.0 * wave + 2000.0 * ripple;
                }
                if (legacyHighLoad) {
                    yield 10500.0 + 2800.0 * wave + 500.0 * ripple;
                }
                yield 390.0 + 190.0 * wave + 75.0 * ripple;
            }
            case "network_outgoing_bytes_rate" -> {
                if ("NET_SPIKE".equals(profile)) {
                    yield 32000.0 + 7000.0 * Math.cos(phase) + 1500.0 * ripple;
                }
                if (legacyHighLoad) {
                    yield 8800.0 + 2200.0 * Math.cos(phase) + 450.0 * ripple;
                }
                yield 260.0 + 140.0 * Math.cos(phase) + 55.0 * ripple;
            }
            default -> 0.0;
        };

        if ("cpu_util".equals(metricName)) {
            if ("CPU_SPIKE".equals(profile)) {
                raw = Math.max(88.0, Math.min(96.0, raw));
            } else if (bootDecay > 0) {
                raw = Math.max(45.0, Math.min(68.0, raw));
            } else {
                raw = Math.max(10.0, Math.min(26.0, raw));
            }
        } else if ("DISK_IO_SPIKE".equals(profile) && metricName.startsWith("disk_")) {
            raw = Math.max(18000.0, Math.min(36000.0, raw));
        } else if ("NET_SPIKE".equals(profile) && metricName.startsWith("network_")) {
            raw = Math.max(24000.0, Math.min(48000.0, raw));
        } else {
            raw = Math.max(10.0, raw);
        }
        return CesMetricSupport.round2(raw);
    }
}
