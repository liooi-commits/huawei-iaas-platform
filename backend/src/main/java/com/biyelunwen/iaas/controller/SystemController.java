package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.CloudResourceSyncRequest;
import com.biyelunwen.iaas.security.RequireRoles;
import com.biyelunwen.iaas.service.CloudApiLogService;
import com.biyelunwen.iaas.service.CloudConnectivityService;
import com.biyelunwen.iaas.service.CloudProjectResolver;
import com.biyelunwen.iaas.service.CloudResourceSyncService;
import com.biyelunwen.iaas.vo.CloudApiLogVO;
import com.biyelunwen.iaas.vo.CloudConnectivityVO;
import com.biyelunwen.iaas.vo.CloudRegionStatusVO;
import com.biyelunwen.iaas.vo.CloudResourceSyncVO;
import com.biyelunwen.iaas.vo.CloudSyncTaskVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/v1/system")
public class SystemController {

    private final CloudConnectivityService cloudConnectivityService;
    private final CloudResourceSyncService cloudResourceSyncService;
    private final CloudApiLogService cloudApiLogService;
    private final CloudProjectResolver cloudProjectResolver;

    @Autowired
    public SystemController(CloudConnectivityService cloudConnectivityService,
                            CloudResourceSyncService cloudResourceSyncService,
                            @Nullable CloudApiLogService cloudApiLogService,
                            @Nullable CloudProjectResolver cloudProjectResolver) {
        this.cloudConnectivityService = cloudConnectivityService;
        this.cloudResourceSyncService = cloudResourceSyncService;
        this.cloudApiLogService = cloudApiLogService;
        this.cloudProjectResolver = cloudProjectResolver;
    }

    @PostMapping("/cloud-connectivity")
    @RequireRoles({"ADMIN"})
    @AuditLog(module = "SYSTEM", action = "CLOUD_CONNECTIVITY_CHECK")
    public Result<CloudConnectivityVO> checkCloudConnectivity() {
        return Result.ok(cloudConnectivityService.checkConnectivity());
    }

    @PostMapping("/cloud-sync")
    @RequireRoles({"ADMIN"})
    @AuditLog(module = "SYSTEM", action = "CLOUD_RESOURCE_SYNC")
    public Result<CloudResourceSyncVO> syncCloudResources(
            @RequestBody(required = false) CloudResourceSyncRequest request) {
        return Result.ok(cloudResourceSyncService.syncCloudResources(request));
    }

    @PostMapping("/cloud-sync/async")
    @RequireRoles({"ADMIN"})
    @AuditLog(module = "SYSTEM", action = "CLOUD_RESOURCE_SYNC_ASYNC")
    public Result<CloudSyncTaskVO> startAsyncCloudSync(
            @RequestBody(required = false) CloudResourceSyncRequest request) {
        return Result.ok(cloudResourceSyncService.startAsyncSync(request));
    }

    @GetMapping("/cloud-sync/{taskId}")
    @RequireRoles({"ADMIN"})
    public Result<CloudSyncTaskVO> getAsyncCloudSyncTask(@PathVariable String taskId) {
        return Result.ok(cloudResourceSyncService.getAsyncSyncTask(taskId));
    }

    @GetMapping("/cloud-api-logs")
    @RequireRoles({"ADMIN"})
    public Result<PageResult<CloudApiLogVO>> listCloudApiLogs(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "20") long pageSize,
            @RequestParam(required = false) String serviceName,
            @RequestParam(required = false) Boolean success,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startTime,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endTime) {
        if (cloudApiLogService == null) {
            return Result.ok(new PageResult<>(List.of(), 0L, pageNum, pageSize));
        }
        return Result.ok(cloudApiLogService.listLogs(
                pageNum, pageSize, serviceName, success, keyword, startTime, endTime));
    }

    @GetMapping("/cloud-regions")
    public Result<List<CloudRegionStatusVO>> listCloudRegions() {
        if (cloudProjectResolver == null) {
            return Result.ok(List.of());
        }
        return Result.ok(cloudProjectResolver.listAvailableRegions());
    }
}
