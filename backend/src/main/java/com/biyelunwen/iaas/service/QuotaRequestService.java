package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.dto.QuotaRequestCreateDTO;
import com.biyelunwen.iaas.dto.QuotaRequestReviewDTO;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.entity.UserQuotaRequest;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.mapper.UserQuotaRequestMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.QuotaRequestVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class QuotaRequestService {

    private final UserQuotaRequestMapper userQuotaRequestMapper;
    private final UserQuotaMapper userQuotaMapper;
    private final SysUserMapper sysUserMapper;

    public QuotaRequestVO submitRequest(QuotaRequestCreateDTO dto) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        Long userId = currentUser.getUserId();

        UserQuota currentQuota = resolveOrDefaultQuota(userId);
        int curEcs = safeInt(currentQuota.getMaxEcsCount(), 3);
        int curVcpu = safeInt(currentQuota.getMaxVcpu(), 8);
        int curMem = safeInt(currentQuota.getMaxMemoryGb(), 16);
        int curEvsGb = safeInt(currentQuota.getMaxEvsGb(), 200);
        int curEip = safeInt(currentQuota.getMaxEipCount(), 2);

        if (dto.getRequestedMaxEcsCount() < curEcs
                || dto.getRequestedMaxVcpu() < curVcpu
                || dto.getRequestedMaxMemoryGb() < curMem
                || dto.getRequestedMaxEvsGb() < curEvsGb
                || dto.getRequestedMaxEipCount() < curEip) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "申请配额不得低于当前已分配上限");
        }

        boolean hasIncrease = dto.getRequestedMaxEcsCount() > curEcs
                || dto.getRequestedMaxVcpu() > curVcpu
                || dto.getRequestedMaxMemoryGb() > curMem
                || dto.getRequestedMaxEvsGb() > curEvsGb
                || dto.getRequestedMaxEipCount() > curEip;
        if (!hasIncrease) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "至少需提高一项配额上限才能提交扩容申请");
        }

        Long existingPending = userQuotaRequestMapper.selectCount(
                new LambdaQueryWrapper<UserQuotaRequest>()
                        .eq(UserQuotaRequest::getUserId, userId)
                        .eq(UserQuotaRequest::getStatus, "PENDING")
        );
        if (existingPending != null && existingPending > 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "您已有一条待审批的配额扩容申请，请等待管理员处理");
        }

        LocalDateTime now = LocalDateTime.now();
        UserQuotaRequest entity = new UserQuotaRequest();
        entity.setUserId(userId);
        entity.setRequestedMaxEcsCount(dto.getRequestedMaxEcsCount());
        entity.setRequestedMaxVcpu(dto.getRequestedMaxVcpu());
        entity.setRequestedMaxMemoryGb(dto.getRequestedMaxMemoryGb());
        entity.setRequestedMaxEvsGb(dto.getRequestedMaxEvsGb());
        entity.setRequestedMaxEipCount(dto.getRequestedMaxEipCount());
        entity.setReason(dto.getReason().trim());
        entity.setStatus("PENDING");
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        userQuotaRequestMapper.insert(entity);

        SysUser applicant = sysUserMapper.selectById(userId);
        return toVO(entity, applicant, null, currentQuota);
    }

    public PageResult<QuotaRequestVO> listRequests(long page, long size, String status, String keyword) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<UserQuotaRequest> wrapper = new LambdaQueryWrapper<>();
        if (!isAdmin) {
            wrapper.eq(UserQuotaRequest::getUserId, currentUser.getUserId());
        }
        if (StringUtils.hasText(status)) {
            wrapper.eq(UserQuotaRequest::getStatus, status.trim().toUpperCase());
        }
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            List<SysUser> matchedUsers = sysUserMapper.selectList(
                    new LambdaQueryWrapper<SysUser>()
                            .like(SysUser::getUsername, trimmed)
                            .or().like(SysUser::getNickname, trimmed)
            );
            List<Long> matchedUserIds = matchedUsers == null
                    ? List.of()
                    : matchedUsers.stream().map(SysUser::getId).toList();
            wrapper.and(w -> {
                w.like(UserQuotaRequest::getReason, trimmed);
                if (!matchedUserIds.isEmpty()) {
                    w.or().in(UserQuotaRequest::getUserId, matchedUserIds);
                }
            });
        }
        wrapper.orderByDesc(UserQuotaRequest::getCreatedAt, UserQuotaRequest::getId);

        Page<UserQuotaRequest> dbPage = userQuotaRequestMapper.selectPage(new Page<>(page, size), wrapper);
        List<UserQuotaRequest> rows = dbPage.getRecords();
        if (rows == null || rows.isEmpty()) {
            return PageResult.empty(dbPage.getCurrent(), dbPage.getSize());
        }

        Set<Long> userIds = new HashSet<>();
        Set<Long> applicantIds = new HashSet<>();
        for (UserQuotaRequest r : rows) {
            applicantIds.add(r.getUserId());
            userIds.add(r.getUserId());
            if (r.getReviewerId() != null) {
                userIds.add(r.getReviewerId());
            }
        }

        Map<Long, SysUser> userMap = resolveUsers(userIds);
        Map<Long, UserQuota> quotaMap = resolveQuotas(applicantIds);

        List<QuotaRequestVO> vos = rows.stream()
                .map(r -> toVO(
                        r,
                        userMap.get(r.getUserId()),
                        r.getReviewerId() != null ? userMap.get(r.getReviewerId()) : null,
                        quotaMap.getOrDefault(r.getUserId(), defaultQuota(r.getUserId()))
                ))
                .toList();

        return new PageResult<>(vos, dbPage.getTotal(), dbPage.getCurrent(), dbPage.getSize());
    }

    public long getPendingCount() {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());
        LambdaQueryWrapper<UserQuotaRequest> wrapper = new LambdaQueryWrapper<UserQuotaRequest>()
                .eq(UserQuotaRequest::getStatus, "PENDING");
        if (!isAdmin) {
            wrapper.eq(UserQuotaRequest::getUserId, currentUser.getUserId());
        }
        Long count = userQuotaRequestMapper.selectCount(wrapper);
        return count == null ? 0L : count;
    }

    @Transactional(rollbackFor = Exception.class)
    public QuotaRequestVO approveRequest(Long id, QuotaRequestReviewDTO reviewDTO) {
        UserSession admin = UserContextHolder.requireCurrentUser();
        UserQuotaRequest request = requirePendingRequest(id);

        UserQuota quota = userQuotaMapper.selectOne(
                new LambdaQueryWrapper<UserQuota>().eq(UserQuota::getUserId, request.getUserId())
        );
        LocalDateTime now = LocalDateTime.now();
        boolean insertQuota = quota == null;
        if (insertQuota) {
            quota = defaultQuota(request.getUserId());
            quota.setCreatedAt(now);
        }

        quota.setMaxEcsCount(Math.max(safeInt(quota.getMaxEcsCount(), 3), request.getRequestedMaxEcsCount()));
        quota.setMaxVcpu(Math.max(safeInt(quota.getMaxVcpu(), 8), request.getRequestedMaxVcpu()));
        quota.setMaxMemoryGb(Math.max(safeInt(quota.getMaxMemoryGb(), 16), request.getRequestedMaxMemoryGb()));
        quota.setMaxEvsGb(Math.max(safeInt(quota.getMaxEvsGb(), 200), request.getRequestedMaxEvsGb()));
        quota.setMaxEipCount(Math.max(safeInt(quota.getMaxEipCount(), 2), request.getRequestedMaxEipCount()));
        quota.setUpdatedAt(now);

        if (insertQuota) {
            userQuotaMapper.insert(quota);
        } else {
            userQuotaMapper.updateById(quota);
        }

        String comment = reviewDTO != null && StringUtils.hasText(reviewDTO.getReviewComment())
                ? reviewDTO.getReviewComment().trim()
                : "同意扩容申请";

        request.setStatus("APPROVED");
        request.setReviewerId(admin.getUserId());
        request.setReviewComment(comment);
        request.setReviewedAt(now);
        request.setUpdatedAt(now);
        userQuotaRequestMapper.updateById(request);

        SysUser applicant = sysUserMapper.selectById(request.getUserId());
        SysUser reviewer = sysUserMapper.selectById(admin.getUserId());
        return toVO(request, applicant, reviewer, quota);
    }

    public QuotaRequestVO rejectRequest(Long id, QuotaRequestReviewDTO reviewDTO) {
        UserSession admin = UserContextHolder.requireCurrentUser();
        if (reviewDTO == null || !StringUtils.hasText(reviewDTO.getReviewComment())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "驳回配额申请时必须填写审批意见");
        }
        UserQuotaRequest request = requirePendingRequest(id);

        LocalDateTime now = LocalDateTime.now();
        request.setStatus("REJECTED");
        request.setReviewerId(admin.getUserId());
        request.setReviewComment(reviewDTO.getReviewComment().trim());
        request.setReviewedAt(now);
        request.setUpdatedAt(now);
        userQuotaRequestMapper.updateById(request);

        SysUser applicant = sysUserMapper.selectById(request.getUserId());
        SysUser reviewer = sysUserMapper.selectById(admin.getUserId());
        UserQuota currentQuota = resolveOrDefaultQuota(request.getUserId());
        return toVO(request, applicant, reviewer, currentQuota);
    }

    private UserQuotaRequest requirePendingRequest(Long id) {
        UserQuotaRequest request = userQuotaRequestMapper.selectById(id);
        if (request == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "配额扩容申请不存在");
        }
        if (!"PENDING".equalsIgnoreCase(request.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "该申请已审批处理，当前状态为: " + request.getStatus());
        }
        return request;
    }

    private UserQuota resolveOrDefaultQuota(Long userId) {
        UserQuota quota = userQuotaMapper.selectOne(
                new LambdaQueryWrapper<UserQuota>().eq(UserQuota::getUserId, userId)
        );
        return quota != null ? quota : defaultQuota(userId);
    }

    private UserQuota defaultQuota(Long userId) {
        UserQuota q = new UserQuota();
        q.setUserId(userId);
        q.setMaxEcsCount(3);
        q.setMaxVcpu(8);
        q.setMaxMemoryGb(16);
        q.setMaxEvsCount(5);
        q.setMaxEvsGb(200);
        q.setMaxObsBuckets(3);
        q.setMaxEipCount(2);
        q.setDefaultAutoShutdownHour(2);
        return q;
    }

    private Map<Long, SysUser> resolveUsers(Set<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        List<SysUser> users = sysUserMapper.selectByIds(userIds);
        return users == null
                ? Map.of()
                : users.stream().collect(Collectors.toMap(SysUser::getId, u -> u, (a, b) -> a));
    }

    private Map<Long, UserQuota> resolveQuotas(Set<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        List<UserQuota> quotas = userQuotaMapper.selectList(
                new LambdaQueryWrapper<UserQuota>().in(UserQuota::getUserId, userIds)
        );
        return quotas == null
                ? Map.of()
                : quotas.stream().collect(Collectors.toMap(UserQuota::getUserId, q -> q, (a, b) -> a));
    }

    private QuotaRequestVO toVO(UserQuotaRequest entity, SysUser applicant, SysUser reviewer, UserQuota currentQuota) {
        return QuotaRequestVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .username(applicant != null ? applicant.getUsername() : null)
                .nickname(applicant != null ? applicant.getNickname() : null)
                .currentMaxEcsCount(currentQuota.getMaxEcsCount())
                .currentMaxVcpu(currentQuota.getMaxVcpu())
                .currentMaxMemoryGb(currentQuota.getMaxMemoryGb())
                .currentMaxEvsGb(currentQuota.getMaxEvsGb())
                .currentMaxEipCount(currentQuota.getMaxEipCount())
                .requestedMaxEcsCount(entity.getRequestedMaxEcsCount())
                .requestedMaxVcpu(entity.getRequestedMaxVcpu())
                .requestedMaxMemoryGb(entity.getRequestedMaxMemoryGb())
                .requestedMaxEvsGb(entity.getRequestedMaxEvsGb())
                .requestedMaxEipCount(entity.getRequestedMaxEipCount())
                .reason(entity.getReason())
                .status(entity.getStatus())
                .reviewerId(entity.getReviewerId())
                .reviewerUsername(reviewer != null ? reviewer.getUsername() : null)
                .reviewComment(entity.getReviewComment())
                .reviewedAt(entity.getReviewedAt())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private int safeInt(Integer value, int defaultVal) {
        return value != null ? value : defaultVal;
    }
}
