package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.dto.ResetPasswordRequest;
import com.biyelunwen.iaas.dto.UserCreateRequest;
import com.biyelunwen.iaas.dto.UserUpdateRequest;
import com.biyelunwen.iaas.entity.SysRole;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.SysRoleMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.UserVO;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserService {

    private final SysUserMapper sysUserMapper;
    private final SysRoleMapper sysRoleMapper;
    private final QuotaService quotaService;
    private final BCryptPasswordEncoder passwordEncoder;
    private final AuthService authService;

    public PageResult<UserVO> listUsers(long pageNum, long pageSize, String keyword, String roleCode, Integer status) {
        Map<Long, SysRole> roleMap = sysRoleMapper.selectList(null).stream()
                .collect(Collectors.toMap(SysRole::getId, r -> r, (a, b) -> a));

        Long filterRoleId = null;
        if (StringUtils.hasText(roleCode)) {
            filterRoleId = roleMap.values().stream()
                    .filter(r -> roleCode.equalsIgnoreCase(r.getRoleCode()))
                    .map(SysRole::getId)
                    .findFirst()
                    .orElse(-1L);
        }

        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            String trimmed = keyword.trim();
            wrapper.and(w -> w.like(SysUser::getUsername, trimmed)
                    .or().like(SysUser::getNickname, trimmed)
                    .or().like(SysUser::getEmail, trimmed));
        }
        if (filterRoleId != null) {
            wrapper.eq(SysUser::getRoleId, filterRoleId);
        }
        if (status != null) {
            wrapper.eq(SysUser::getStatus, status);
        }
        wrapper.orderByAsc(SysUser::getId);

        Page<SysUser> page = sysUserMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
        List<UserVO> records = page.getRecords().stream()
                .map(u -> toUserVO(u, roleMap.get(u.getRoleId())))
                .toList();

        return new PageResult<>(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    public List<SysRole> listRoles() {
        return sysRoleMapper.selectList(new LambdaQueryWrapper<SysRole>().orderByAsc(SysRole::getId));
    }

    @Transactional(rollbackFor = Exception.class)
    public UserVO createUser(UserCreateRequest request) {
        String username = request.getUsername().trim();
        Long count = sysUserMapper.selectCount(new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, username));
        if (count != null && count > 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "用户名已存在");
        }

        SysRole role = sysRoleMapper.selectById(request.getRoleId());
        if (role == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "指定的角色不存在");
        }

        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        user.setNickname(request.getNickname().trim());
        user.setEmail(StringUtils.hasText(request.getEmail()) ? request.getEmail().trim() : null);
        user.setRoleId(role.getId());
        user.setStatus(request.getStatus() != null ? request.getStatus() : 1);
        LocalDateTime now = LocalDateTime.now();
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        sysUserMapper.insert(user);

        quotaService.initDefaultQuota(user.getId());
        return toUserVO(user, role);
    }

    @Transactional(rollbackFor = Exception.class)
    public UserVO updateUser(Long id, UserUpdateRequest request) {
        SysUser user = sysUserMapper.selectById(id);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }

        UserSession currentUser = UserContextHolder.get();
        if (currentUser != null && currentUser.getUserId().equals(id) && Integer.valueOf(0).equals(request.getStatus())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "不能禁用当前正在登录的管理员账号");
        }

        SysRole role = sysRoleMapper.selectById(request.getRoleId());
        if (role == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "指定的角色不存在");
        }

        SysRole currentRole = sysRoleMapper.selectById(user.getRoleId());
        boolean isCurrentlyAdmin = currentRole != null && "ADMIN".equalsIgnoreCase(currentRole.getRoleCode());
        boolean targetIsAdmin = "ADMIN".equalsIgnoreCase(role.getRoleCode());
        if (isCurrentlyAdmin && !targetIsAdmin) {
            Long activeAdminCount = sysUserMapper.selectCount(
                    new LambdaQueryWrapper<SysUser>()
                            .eq(SysUser::getRoleId, currentRole.getId())
                            .eq(SysUser::getStatus, 1)
            );
            if (activeAdminCount == null || activeAdminCount <= 1) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "系统至少需要保留一名启用状态的管理员，不能将最后一个管理员降级");
            }
        }

        boolean disabled = Integer.valueOf(0).equals(request.getStatus());
        boolean roleChanged = !Objects.equals(user.getRoleId(), role.getId());

        user.setNickname(request.getNickname().trim());
        user.setEmail(StringUtils.hasText(request.getEmail()) ? request.getEmail().trim() : null);
        user.setRoleId(role.getId());
        user.setStatus(request.getStatus());
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);

        if (disabled || roleChanged) {
            authService.revokeUserTokens(id);
        }
        return toUserVO(user, role);
    }

    public void resetPassword(Long id, ResetPasswordRequest request) {
        SysUser user = sysUserMapper.selectById(id);
        if (user == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        user.setPasswordHash(passwordEncoder.encode(request.getNewPassword()));
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);
        authService.revokeUserTokens(id);
    }

    private UserVO toUserVO(SysUser user, SysRole role) {
        return UserVO.builder()
                .id(user.getId())
                .username(user.getUsername())
                .nickname(user.getNickname())
                .email(user.getEmail())
                .roleId(user.getRoleId())
                .roleCode(role != null ? role.getRoleCode() : null)
                .roleName(role != null ? role.getRoleName() : null)
                .status(user.getStatus())
                .createdAt(user.getCreatedAt())
                .updatedAt(user.getUpdatedAt())
                .build();
    }
}
