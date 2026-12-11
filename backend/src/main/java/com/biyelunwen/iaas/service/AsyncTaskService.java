package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.entity.CloudAsyncTask;
import com.biyelunwen.iaas.mapper.CloudAsyncTaskMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.AsyncTaskVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AsyncTaskService {

    private final CloudAsyncTaskMapper cloudAsyncTaskMapper;
    private final EcsCacheService ecsCacheService;

    public CloudAsyncTask createPendingTask(Long userId, String resourceType, Long resourceId, String action) {
        String taskId = "task-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        LocalDateTime now = LocalDateTime.now();

        CloudAsyncTask task = new CloudAsyncTask();
        task.setTaskId(taskId);
        task.setUserId(userId);
        task.setResourceType(resourceType);
        task.setResourceId(resourceId);
        task.setAction(action);
        task.setStatus("PENDING");
        task.setProgress(10);
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        cloudAsyncTaskMapper.insert(task);

        ecsCacheService.cacheTask(toVO(task));
        return task;
    }

    public void updateTaskState(String taskId, String status, int progress, String cloudJobId, String errorMsg) {
        CloudAsyncTask task = cloudAsyncTaskMapper.selectOne(
                new LambdaQueryWrapper<CloudAsyncTask>().eq(CloudAsyncTask::getTaskId, taskId)
        );
        if (task == null) {
            return;
        }
        task.setStatus(status);
        task.setProgress(progress);
        if (StringUtils.hasText(cloudJobId)) {
            task.setCloudJobId(cloudJobId);
        }
        task.setErrorMsg(errorMsg);
        task.setUpdatedAt(LocalDateTime.now());
        cloudAsyncTaskMapper.updateById(task);

        ecsCacheService.cacheTask(toVO(task));
    }

    public AsyncTaskVO getTask(String taskId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();

        AsyncTaskVO cached = ecsCacheService.getCachedTask(taskId);
        if (cached != null) {
            verifyOwnership(currentUser, cached.getUserId());
            return cached;
        }

        CloudAsyncTask task = cloudAsyncTaskMapper.selectOne(
                new LambdaQueryWrapper<CloudAsyncTask>().eq(CloudAsyncTask::getTaskId, taskId)
        );
        if (task == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "异步任务不存在");
        }
        verifyOwnership(currentUser, task.getUserId());

        AsyncTaskVO vo = toVO(task);
        ecsCacheService.cacheTask(vo);
        return vo;
    }

    public PageResult<AsyncTaskVO> listTasks(long pageNum, long pageSize, String resourceType, String status) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();

        LambdaQueryWrapper<CloudAsyncTask> wrapper = new LambdaQueryWrapper<>();
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())) {
            wrapper.eq(CloudAsyncTask::getUserId, currentUser.getUserId());
        }
        if (StringUtils.hasText(resourceType)) {
            wrapper.eq(CloudAsyncTask::getResourceType, resourceType.trim().toUpperCase());
        }
        if (StringUtils.hasText(status)) {
            wrapper.eq(CloudAsyncTask::getStatus, status.trim().toUpperCase());
        }
        wrapper.orderByDesc(CloudAsyncTask::getCreatedAt, CloudAsyncTask::getId);

        Page<CloudAsyncTask> page = cloudAsyncTaskMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
        List<AsyncTaskVO> records = page.getRecords().stream().map(this::toVO).toList();
        return new PageResult<>(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    private void verifyOwnership(UserSession currentUser, Long ownerUserId) {
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(ownerUserId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权查看其他用户的异步任务");
        }
    }

    public AsyncTaskVO toVO(CloudAsyncTask task) {
        return AsyncTaskVO.builder()
                .taskId(task.getTaskId())
                .userId(task.getUserId())
                .resourceType(task.getResourceType())
                .resourceId(task.getResourceId())
                .action(task.getAction())
                .cloudJobId(task.getCloudJobId())
                .status(task.getStatus())
                .progress(task.getProgress())
                .errorMsg(task.getErrorMsg())
                .createdAt(task.getCreatedAt())
                .updatedAt(task.getUpdatedAt())
                .build();
    }
}
