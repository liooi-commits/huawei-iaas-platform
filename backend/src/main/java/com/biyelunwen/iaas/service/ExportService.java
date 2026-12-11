package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.entity.CloudApiLog;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.mapper.CloudApiLogMapper;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.util.CsvExportUtils;
import com.biyelunwen.iaas.vo.EcsInstanceVO;
import com.biyelunwen.iaas.vo.EipVO;
import com.biyelunwen.iaas.vo.EvsVolumeVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Generates enterprise-safe UTF-8 BOM CSV exports for cloud resources and admin audit logs.
 */
@Service
@RequiredArgsConstructor
public class ExportService {

    private static final long EXPORT_ROW_LIMIT = 5000L;
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final EcsService ecsService;
    private final EvsService evsService;
    private final EipService eipService;
    private final SysAuditLogMapper sysAuditLogMapper;
    private final CloudApiLogMapper cloudApiLogMapper;

    public byte[] exportResourcesCsv(String type) {
        String normalized = type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "ecs" -> exportEcsCsv();
            case "evs" -> exportEvsCsv();
            case "eip" -> exportEipCsv();
            default -> throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的导出资源类型: " + type + "，仅支持 ecs | evs | eip");
        };
    }

    public byte[] exportAuditLogsCsv(String module, String action) {
        LambdaQueryWrapper<SysAuditLog> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(module)) {
            wrapper.eq(SysAuditLog::getModule, module.trim().toUpperCase(Locale.ROOT));
        }
        if (StringUtils.hasText(action)) {
            wrapper.eq(SysAuditLog::getAction, action.trim().toUpperCase(Locale.ROOT));
        }
        wrapper.orderByDesc(SysAuditLog::getCreatedAt, SysAuditLog::getId);

        Page<SysAuditLog> page = sysAuditLogMapper.selectPage(new Page<>(1, EXPORT_ROW_LIMIT), wrapper);
        List<SysAuditLog> records = page != null && page.getRecords() != null ? page.getRecords() : List.of();

        List<String> headers = List.of(
                "日志ID", "操作用户", "功能模块", "操作动作", "HTTP方法", "请求URI",
                "脱敏请求参数", "执行状态", "响应码", "耗时(ms)", "客户端IP", "操作时间"
        );
        List<List<String>> rows = new ArrayList<>(records.size());
        for (SysAuditLog log : records) {
            rows.add(List.of(
                    str(log.getId()),
                    str(log.getUsername()),
                    str(log.getModule()),
                    str(log.getAction()),
                    str(log.getRequestMethod()),
                    str(log.getRequestUri()),
                    str(log.getRequestParams()),
                    str(log.getStatus()),
                    str(log.getResponseCode()),
                    str(log.getCostMs()),
                    str(log.getClientIp()),
                    formatTime(log.getCreatedAt())
            ));
        }
        return CsvExportUtils.toUtf8BomCsvBytes(headers, rows);
    }

    public byte[] exportCloudApiLogsCsv(String serviceName, Boolean success) {
        QueryWrapper<CloudApiLog> wrapper = new QueryWrapper<>();
        if (StringUtils.hasText(serviceName)) {
            wrapper.eq("service_name", serviceName.trim().toUpperCase(Locale.ROOT));
        }
        if (success != null) {
            wrapper.eq("success", success);
        }
        wrapper.orderByDesc("created_at").orderByDesc("id");

        Page<CloudApiLog> page = cloudApiLogMapper.selectPage(new Page<>(1, EXPORT_ROW_LIMIT), wrapper);
        List<CloudApiLog> records = page != null && page.getRecords() != null ? page.getRecords() : List.of();

        List<String> headers = List.of(
                "日志ID", "云服务", "接口操作", "地域", "运行模式", "调用结果",
                "HTTP状态", "错误码", "诊断分类", "脱敏错误信息", "X-Request-Id",
                "重试次数", "耗时(ms)", "触发来源", "调用时间"
        );
        List<List<String>> rows = new ArrayList<>(records.size());
        for (CloudApiLog log : records) {
            rows.add(List.of(
                    str(log.getId()),
                    str(log.getServiceName()),
                    str(log.getOperation()),
                    str(log.getRegion()),
                    str(log.getCloudMode()),
                    Boolean.TRUE.equals(log.getSuccess()) ? "SUCCESS" : "FAILED",
                    str(log.getHttpStatus()),
                    str(log.getErrorCode()),
                    str(log.getErrorCategory()),
                    str(log.getErrorMessage()),
                    str(log.getRequestId()),
                    str(log.getRetryCount()),
                    str(log.getLatencyMs()),
                    str(log.getTriggeredBy()),
                    formatTime(log.getCreatedAt())
            ));
        }
        return CsvExportUtils.toUtf8BomCsvBytes(headers, rows);
    }

    private byte[] exportEcsCsv() {
        List<EcsInstanceVO> records = ecsService.listInstances(1, EXPORT_ROW_LIMIT, null, null, null, false).getRecords();
        List<String> headers = List.of(
                "实例ID", "实例名称", "云端实例ID", "归属用户", "地域", "规格ID", "vCPU", "内存(GiB)",
                "系统盘(GiB)", "系统盘类型", "私网IP", "公网IP", "状态", "删除保护", "自动关机", "创建时间"
        );
        List<List<String>> rows = new ArrayList<>(records.size());
        for (EcsInstanceVO vo : records) {
            rows.add(List.of(
                    str(vo.getId()),
                    str(vo.getInstanceName()),
                    str(vo.getCloudInstanceId()),
                    str(vo.getOwnerUsername()),
                    str(vo.getRegion()),
                    str(vo.getFlavorId()),
                    str(vo.getVcpu()),
                    str(vo.getMemoryGb()),
                    str(vo.getSystemDiskGb()),
                    str(vo.getSystemDiskType()),
                    str(vo.getPrivateIp()),
                    str(vo.getPublicIp()),
                    str(vo.getStatus()),
                    Boolean.TRUE.equals(vo.getDeletionProtection()) ? "开启" : "关闭",
                    Boolean.TRUE.equals(vo.getAutoShutdownEnabled()) ? "开启" : "关闭",
                    formatTime(vo.getCreatedAt())
            ));
        }
        return CsvExportUtils.toUtf8BomCsvBytes(headers, rows);
    }

    private byte[] exportEvsCsv() {
        List<EvsVolumeVO> records = evsService.listVolumes(1, EXPORT_ROW_LIMIT, null, null, null).getRecords();
        List<String> headers = List.of(
                "云盘ID", "云盘名称", "云端盘ID", "归属用户", "磁盘类型", "容量(GiB)",
                "可用区", "状态", "挂载实例", "挂载点", "创建时间"
        );
        List<List<String>> rows = new ArrayList<>(records.size());
        for (EvsVolumeVO vo : records) {
            rows.add(List.of(
                    str(vo.getId()),
                    str(vo.getVolumeName()),
                    str(vo.getCloudVolumeId()),
                    str(vo.getOwnerUsername()),
                    str(vo.getVolumeType()),
                    str(vo.getSizeGb()),
                    str(vo.getAvailabilityZone()),
                    str(vo.getStatus()),
                    str(vo.getAttachedEcsName()),
                    str(vo.getDeviceName()),
                    formatTime(vo.getCreatedAt())
            ));
        }
        return CsvExportUtils.toUtf8BomCsvBytes(headers, rows);
    }

    private byte[] exportEipCsv() {
        List<EipVO> records = eipService.listEips(1, EXPORT_ROW_LIMIT, null, null).getRecords();
        List<String> headers = List.of(
                "EIP_ID", "公网IP", "云端EIP_ID", "归属用户", "带宽(Mbps)", "计费模式",
                "状态", "绑定实例", "绑定私网IP", "创建时间"
        );
        List<List<String>> rows = new ArrayList<>(records.size());
        for (EipVO vo : records) {
            rows.add(List.of(
                    str(vo.getId()),
                    str(vo.getPublicIp()),
                    str(vo.getCloudEipId()),
                    str(vo.getOwnerUsername()),
                    str(vo.getBandwidthMbps()),
                    str(vo.getChargeMode()),
                    str(vo.getStatus()),
                    str(vo.getBoundEcsName()),
                    str(vo.getBoundPrivateIp()),
                    formatTime(vo.getCreatedAt())
            ));
        }
        return CsvExportUtils.toUtf8BomCsvBytes(headers, rows);
    }

    private String str(Object val) {
        return val == null ? "" : String.valueOf(val);
    }

    private String formatTime(LocalDateTime time) {
        return time == null ? "" : time.format(TS_FMT);
    }
}
