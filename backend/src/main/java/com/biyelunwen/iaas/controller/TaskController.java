package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.security.RequirePermissions;
import com.biyelunwen.iaas.service.AsyncTaskService;
import com.biyelunwen.iaas.vo.AsyncTaskVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/tasks")
@RequirePermissions({"ecs:view"})
@RequiredArgsConstructor
public class TaskController {

    private final AsyncTaskService asyncTaskService;

    @GetMapping("/{taskId}")
    public Result<AsyncTaskVO> getTask(@PathVariable String taskId) {
        return Result.ok(asyncTaskService.getTask(taskId));
    }

    @GetMapping
    public Result<PageResult<AsyncTaskVO>> listTasks(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String status) {
        return Result.ok(asyncTaskService.listTasks(pageNum, pageSize, resourceType, status));
    }
}
