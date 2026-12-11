package com.biyelunwen.iaas.util;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.vo.MetricDatapointVO;
import com.biyelunwen.iaas.vo.MetricSeriesVO;
import com.huaweicloud.sdk.ces.v1.model.ShowMetricDataRequest;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class CesMetricSupport {

    private CesMetricSupport() {
    }

    public record MetricDefinition(String metricName, String label, String unit, boolean bytesPerSecond) {
    }

    public record RangeSpec(
            String key,
            long durationSeconds,
            long stepSeconds,
            int pointCount,
            ShowMetricDataRequest.PeriodEnum cesPeriod
    ) {
    }

    public static final List<MetricDefinition> CORE_METRICS = List.of(
            new MetricDefinition("cpu_util", "CPU 利用率", "%", false),
            new MetricDefinition("disk_read_bytes_rate", "磁盘读速率", "KB/s", true),
            new MetricDefinition("disk_write_bytes_rate", "磁盘写速率", "KB/s", true),
            new MetricDefinition("network_incoming_bytes_rate", "网络入带宽", "KB/s", true),
            new MetricDefinition("network_outgoing_bytes_rate", "网络出带宽", "KB/s", true)
    );

    private static final Map<String, MetricDefinition> METRIC_MAP = CORE_METRICS.stream()
            .collect(Collectors.toUnmodifiableMap(MetricDefinition::metricName, Function.identity()));

    private static final Map<String, RangeSpec> RANGE_MAP = Map.of(
            "15m", new RangeSpec("15m", 15L * 60, 60L, 15, ShowMetricDataRequest.PeriodEnum.NUMBER_1),
            "1h", new RangeSpec("1h", 60L * 60, 300L, 12, ShowMetricDataRequest.PeriodEnum.NUMBER_1),
            "6h", new RangeSpec("6h", 6L * 3600, 900L, 24, ShowMetricDataRequest.PeriodEnum.NUMBER_300),
            "24h", new RangeSpec("24h", 24L * 3600, 3600L, 24, ShowMetricDataRequest.PeriodEnum.NUMBER_1200)
    );

    public static MetricDefinition requireMetric(String metricName) {
        if (!StringUtils.hasText(metricName)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "监控指标名称不能为空");
        }
        MetricDefinition def = METRIC_MAP.get(metricName.trim());
        if (def == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的监控指标: " + metricName + "，仅支持 " + METRIC_MAP.keySet());
        }
        return def;
    }

    public static MetricDefinition findMetric(String metricName) {
        return metricName == null ? null : METRIC_MAP.get(metricName.trim());
    }

    public static RangeSpec requireRange(String range) {
        String key = StringUtils.hasText(range) ? range.trim().toLowerCase(Locale.ROOT) : "1h";
        RangeSpec spec = RANGE_MAP.get(key);
        if (spec == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的时间范围: " + range + "，仅支持 15m、1h、6h、24h");
        }
        return spec;
    }

    public static String toDbOperator(String operator) {
        if (!StringUtils.hasText(operator)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "比较运算符不能为空");
        }
        return switch (operator.trim().toUpperCase(Locale.ROOT)) {
            case "GT", ">" -> ">";
            case "GTE", ">=" -> ">=";
            case "LT", "<" -> "<";
            case "LTE", "<=" -> "<=";
            default -> throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的比较运算符: " + operator + "，仅支持 GT、GTE、LT、LTE");
        };
    }

    public static String toApiOperator(String dbOperator) {
        if (!StringUtils.hasText(dbOperator)) {
            return "GT";
        }
        return switch (dbOperator.trim().toUpperCase(Locale.ROOT)) {
            case ">", "GT" -> "GT";
            case ">=", "GTE" -> "GTE";
            case "<", "LT" -> "LT";
            case "<=", "LTE" -> "LTE";
            default -> dbOperator.trim().toUpperCase(Locale.ROOT);
        };
    }

    public static String normalizeSeverity(String severity) {
        if (!StringUtils.hasText(severity)) {
            return "WARNING";
        }
        return switch (severity.trim().toUpperCase(Locale.ROOT)) {
            case "INFO" -> "INFO";
            case "WARN", "WARNING" -> "WARNING";
            case "CRITICAL" -> "CRITICAL";
            default -> throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的告警级别: " + severity + "，仅支持 INFO、WARN、WARNING、CRITICAL");
        };
    }

    public static boolean isBreached(BigDecimal observed, String operator, BigDecimal threshold) {
        if (observed == null || threshold == null) {
            return false;
        }
        int cmp = observed.compareTo(threshold);
        return switch (toDbOperator(operator)) {
            case ">" -> cmp > 0;
            case ">=" -> cmp >= 0;
            case "<" -> cmp < 0;
            case "<=" -> cmp <= 0;
            default -> false;
        };
    }

    public static MetricSeriesVO buildSeries(MetricDefinition def, List<MetricDatapointVO> datapoints) {
        if (datapoints == null || datapoints.isEmpty()) {
            return MetricSeriesVO.builder()
                    .metricName(def.metricName())
                    .label(def.label())
                    .unit(def.unit())
                    .latestValue(0.0)
                    .avgValue(0.0)
                    .maxValue(0.0)
                    .datapoints(List.of())
                    .build();
        }
        double sum = 0.0;
        double max = Double.NEGATIVE_INFINITY;
        Double latestNonNull = null;
        int validCount = 0;
        for (MetricDatapointVO point : datapoints) {
            if (point.getValue() == null) {
                continue;
            }
            double v = point.getValue();
            sum += v;
            if (v > max) {
                max = v;
            }
            latestNonNull = v;
            validCount++;
        }
        if (validCount == 0) {
            return MetricSeriesVO.builder()
                    .metricName(def.metricName())
                    .label(def.label())
                    .unit(def.unit())
                    .latestValue(0.0)
                    .avgValue(0.0)
                    .maxValue(0.0)
                    .datapoints(datapoints)
                    .build();
        }
        double avg = round2(sum / validCount);
        return MetricSeriesVO.builder()
                .metricName(def.metricName())
                .label(def.label())
                .unit(def.unit())
                .latestValue(round2(latestNonNull))
                .avgValue(avg)
                .maxValue(round2(max == Double.NEGATIVE_INFINITY ? 0.0 : max))
                .datapoints(datapoints)
                .build();
    }

    public static List<MetricSeriesVO> buildZeroMetrics(RangeSpec rangeSpec, long endEpochMs) {
        return buildZeroMetrics(rangeSpec, endEpochMs, null);
    }

    public static List<MetricSeriesVO> buildZeroMetrics(RangeSpec rangeSpec, long endEpochMs, LocalDateTime createdAt) {
        long stepMs = rangeSpec.stepSeconds() * 1000L;
        Long createdAtMs = toEpochMs(createdAt);
        long gridEndMs = createdAtMs != null ? endEpochMs : (endEpochMs / stepMs) * stepMs;
        long startMs = gridEndMs - (long) (rangeSpec.pointCount() - 1) * stepMs;

        List<MetricSeriesVO> result = new ArrayList<>(CORE_METRICS.size());
        for (MetricDefinition def : CORE_METRICS) {
            List<MetricDatapointVO> points = new ArrayList<>(rangeSpec.pointCount());
            for (int i = 0; i < rangeSpec.pointCount(); i++) {
                long ts = startMs + i * stepMs;
                Double val = (createdAtMs != null && ts < createdAtMs && i < rangeSpec.pointCount() - 1)
                        ? null
                        : 0.0;
                points.add(new MetricDatapointVO(ts, val));
            }
            result.add(buildSeries(def, points));
        }
        return result;
    }

    public static Long toEpochMs(LocalDateTime dateTime) {
        if (dateTime == null) {
            return null;
        }
        return dateTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    public static double round2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
