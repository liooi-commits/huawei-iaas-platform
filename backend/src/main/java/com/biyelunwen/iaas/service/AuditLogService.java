package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.AuditLogVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AuditLogService {

    private final SysAuditLogMapper sysAuditLogMapper;

    public PageResult<AuditLogVO> listAuditLogs(long pageNum,
                                                long pageSize,
                                                String module,
                                                String status,
                                                String keyword,
                                                LocalDateTime startTime,
                                                LocalDateTime endTime) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();

        LambdaQueryWrapper<SysAuditLog> wrapper = new LambdaQueryWrapper<>();
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())) {
            wrapper.eq(SysAuditLog::getUserId, currentUser.getUserId());
        }
        if (StringUtils.hasText(module)) {
            wrapper.eq(SysAuditLog::getModule, module.trim());
        }
        if (StringUtils.hasText(status)) {
            wrapper.eq(SysAuditLog::getStatus, status.trim().toUpperCase());
        }
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            wrapper.and(w -> w.like(SysAuditLog::getUsername, trimmed)
                    .or().like(SysAuditLog::getAction, trimmed)
                    .or().like(SysAuditLog::getRequestUri, trimmed));
        }
        if (startTime != null) {
            wrapper.ge(SysAuditLog::getCreatedAt, startTime);
        }
        if (endTime != null) {
            wrapper.le(SysAuditLog::getCreatedAt, endTime);
        }
        wrapper.orderByDesc(SysAuditLog::getCreatedAt, SysAuditLog::getId);

        Page<SysAuditLog> page = sysAuditLogMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
        List<AuditLogVO> records = page.getRecords().stream().map(this::toVO).toList();
        return new PageResult<>(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    private AuditLogVO toVO(SysAuditLog log) {
        return AuditLogVO.builder()
                .id(log.getId())
                .userId(log.getUserId())
                .username(log.getUsername())
                .module(log.getModule())
                .action(log.getAction())
                .requestMethod(log.getRequestMethod())
                .requestUri(log.getRequestUri())
                .requestParams(log.getRequestParams())
                .status(log.getStatus())
                .responseCode(log.getResponseCode())
                .errorMsg(log.getErrorMsg())
                .clientIp(log.getClientIp())
                .costMs(log.getCostMs())
                .createdAt(log.getCreatedAt())
                .build();
    }
}
