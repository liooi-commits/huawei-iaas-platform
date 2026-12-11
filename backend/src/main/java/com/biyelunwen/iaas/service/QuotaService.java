package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.dto.QuotaUpdateRequest;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.vo.QuotaUsageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class QuotaService {

    private final UserQuotaMapper userQuotaMapper;
    private final SysUserMapper sysUserMapper;

    public UserQuota initDefaultQuota(Long userId) {
        UserQuota existing = userQuotaMapper.selectOne(
                new LambdaQueryWrapper<UserQuota>().eq(UserQuota::getUserId, userId)
        );
        if (existing != null) {
            return existing;
        }
        UserQuota quota = buildDefaultQuota(userId);
        userQuotaMapper.insert(quota);
        return quota;
    }

    public QuotaUsageVO getQuotaUsage(Long userId) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return getQuotaUsage(userId, user.getUsername(), user.getNickname());
    }

    public QuotaUsageVO getQuotaUsage(Long userId, String username, String nickname) {
        UserQuota quota = userQuotaMapper.selectOne(
                new LambdaQueryWrapper<UserQuota>().eq(UserQuota::getUserId, userId)
        );
        if (quota == null) {
            quota = buildDefaultQuota(userId);
        }
        Map<String, Object> usage = safeUsageMap(userQuotaMapper.selectResourceUsageByUserId(userId));
        return toQuotaUsageVO(quota, username, nickname, usage);
    }

    public PageResult<QuotaUsageVO> listQuotas(long pageNum, long pageSize, String keyword) {
        LambdaQueryWrapper<SysUser> userWrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            userWrapper.and(w -> w.like(SysUser::getUsername, trimmed)
                    .or().like(SysUser::getNickname, trimmed));
        }
        userWrapper.orderByAsc(SysUser::getId);

        Page<SysUser> userPage = sysUserMapper.selectPage(new Page<>(pageNum, pageSize), userWrapper);
        List<SysUser> users = userPage.getRecords();
        if (users.isEmpty()) {
            return PageResult.empty(userPage.getCurrent(), userPage.getSize());
        }

        List<Long> userIds = users.stream().map(SysUser::getId).toList();
        Map<Long, UserQuota> quotaMap = userQuotaMapper.selectList(
                        new LambdaQueryWrapper<UserQuota>().in(UserQuota::getUserId, userIds)
                ).stream()
                .collect(Collectors.toMap(UserQuota::getUserId, q -> q, (a, b) -> a));

        List<QuotaUsageVO> records = users.stream()
                .map(user -> {
                    UserQuota quota = quotaMap.getOrDefault(user.getId(), buildDefaultQuota(user.getId()));
                    Map<String, Object> usage = safeUsageMap(userQuotaMapper.selectResourceUsageByUserId(user.getId()));
                    return toQuotaUsageVO(quota, user.getUsername(), user.getNickname(), usage);
                })
                .toList();

        return new PageResult<>(records, userPage.getTotal(), userPage.getCurrent(), userPage.getSize());
    }

    @Transactional(rollbackFor = Exception.class)
    public QuotaUsageVO updateQuota(Long userId, QuotaUpdateRequest request) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }

        Map<String, Object> usage = safeUsageMap(userQuotaMapper.selectResourceUsageByUserId(userId));
        int usedEcs = intVal(usage, "usedEcsCount");
        int usedVcpu = intVal(usage, "usedVcpu");
        int usedMem = intVal(usage, "usedMemoryGb");
        int usedEvsCount = intVal(usage, "usedEvsCount");
        int usedEvsGb = intVal(usage, "usedEvsGb");
        int usedObs = intVal(usage, "usedObsBuckets");
        int usedEip = intVal(usage, "usedEipCount");

        validateLimit(request.getMaxEcsCount(), usedEcs, "最大ECS数量");
        validateLimit(request.getMaxVcpu(), usedVcpu, "最大vCPU核数");
        validateLimit(request.getMaxMemoryGb(), usedMem, "最大内存(GB)");
        validateLimit(request.getMaxEvsGb(), usedEvsGb, "最大云硬盘容量(GB)");
        validateLimit(request.getMaxEipCount(), usedEip, "最大EIP数量");
        if (request.getMaxEvsCount() != null) {
            validateLimit(request.getMaxEvsCount(), usedEvsCount, "最大云硬盘数量");
        }
        if (request.getMaxObsBuckets() != null) {
            validateLimit(request.getMaxObsBuckets(), usedObs, "最大OBS桶数量");
        }

        UserQuota quota = userQuotaMapper.selectOne(
                new LambdaQueryWrapper<UserQuota>().eq(UserQuota::getUserId, userId)
        );
        boolean isNew = quota == null;
        if (isNew) {
            quota = buildDefaultQuota(userId);
        }

        quota.setMaxEcsCount(request.getMaxEcsCount());
        quota.setMaxVcpu(request.getMaxVcpu());
        quota.setMaxMemoryGb(request.getMaxMemoryGb());
        if (request.getMaxEvsCount() != null) {
            quota.setMaxEvsCount(request.getMaxEvsCount());
        }
        quota.setMaxEvsGb(request.getMaxEvsGb());
        if (request.getMaxObsBuckets() != null) {
            quota.setMaxObsBuckets(request.getMaxObsBuckets());
        }
        quota.setMaxEipCount(request.getMaxEipCount());
        quota.setDefaultAutoShutdownHour(request.getDefaultAutoShutdownHour());
        quota.setUpdatedAt(LocalDateTime.now());

        if (isNew) {
            userQuotaMapper.insert(quota);
        } else {
            userQuotaMapper.updateById(quota);
        }

        return toQuotaUsageVO(quota, user.getUsername(), user.getNickname(), usage);
    }

    private void validateLimit(Integer newLimit, int used, String fieldName) {
        if (newLimit < used) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    fieldName + "不能小于当前已使用量(" + used + ")");
        }
    }

    private UserQuota buildDefaultQuota(Long userId) {
        LocalDateTime now = LocalDateTime.now();
        UserQuota quota = new UserQuota();
        quota.setUserId(userId);
        quota.setMaxEcsCount(3);
        quota.setMaxVcpu(8);
        quota.setMaxMemoryGb(16);
        quota.setMaxEvsCount(5);
        quota.setMaxEvsGb(200);
        quota.setMaxObsBuckets(3);
        quota.setMaxEipCount(2);
        quota.setDefaultAutoShutdownHour(2);
        quota.setCreatedAt(now);
        quota.setUpdatedAt(now);
        return quota;
    }

    private Map<String, Object> safeUsageMap(Map<String, Object> raw) {
        return raw == null ? Collections.emptyMap() : raw;
    }

    private int intVal(Map<String, Object> map, String key) {
        Object val = map.get(key);
        if (val instanceof Number number) {
            return number.intValue();
        }
        if (val == null) {
            // Case-insensitive fallback for JDBC drivers returning lowercase column aliases
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                if (key.equalsIgnoreCase(entry.getKey()) && entry.getValue() instanceof Number num) {
                    return num.intValue();
                }
            }
        }
        return 0;
    }

    private QuotaUsageVO toQuotaUsageVO(UserQuota quota, String username, String nickname, Map<String, Object> usage) {
        return QuotaUsageVO.builder()
                .userId(quota.getUserId())
                .username(username)
                .nickname(nickname)
                .maxEcsCount(quota.getMaxEcsCount())
                .usedEcsCount(intVal(usage, "usedEcsCount"))
                .maxVcpu(quota.getMaxVcpu())
                .usedVcpu(intVal(usage, "usedVcpu"))
                .maxMemoryGb(quota.getMaxMemoryGb())
                .usedMemoryGb(intVal(usage, "usedMemoryGb"))
                .maxEvsCount(quota.getMaxEvsCount())
                .usedEvsCount(intVal(usage, "usedEvsCount"))
                .maxEvsGb(quota.getMaxEvsGb())
                .usedEvsGb(intVal(usage, "usedEvsGb"))
                .maxObsBuckets(quota.getMaxObsBuckets())
                .usedObsBuckets(intVal(usage, "usedObsBuckets"))
                .maxEipCount(quota.getMaxEipCount())
                .usedEipCount(intVal(usage, "usedEipCount"))
                .defaultAutoShutdownHour(quota.getDefaultAutoShutdownHour() != null ? quota.getDefaultAutoShutdownHour() : 2)
                .build();
    }
}
