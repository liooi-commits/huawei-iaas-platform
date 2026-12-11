package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.ResetPasswordRequest;
import com.biyelunwen.iaas.dto.UserCreateRequest;
import com.biyelunwen.iaas.dto.UserUpdateRequest;
import com.biyelunwen.iaas.entity.SysRole;
import com.biyelunwen.iaas.security.RequireRoles;
import com.biyelunwen.iaas.service.UserService;
import com.biyelunwen.iaas.vo.UserVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/users")
@RequireRoles({"ADMIN"})
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @GetMapping
    public Result<PageResult<UserVO>> listUsers(
            @RequestParam(defaultValue = "1") long pageNum,
            @RequestParam(defaultValue = "10") long pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String roleCode,
            @RequestParam(required = false) Integer status) {
        return Result.ok(userService.listUsers(pageNum, pageSize, keyword, roleCode, status));
    }

    @GetMapping("/roles")
    public Result<List<SysRole>> listRoles() {
        return Result.ok(userService.listRoles());
    }

    @PostMapping
    @AuditLog(module = "USER", action = "CREATE_USER")
    public Result<UserVO> createUser(@Valid @RequestBody UserCreateRequest request) {
        return Result.ok(userService.createUser(request));
    }

    @PutMapping("/{id}")
    @AuditLog(module = "USER", action = "UPDATE_USER")
    public Result<UserVO> updateUser(@PathVariable Long id, @Valid @RequestBody UserUpdateRequest request) {
        return Result.ok(userService.updateUser(id, request));
    }

    @PutMapping("/{id}/reset-password")
    @AuditLog(module = "USER", action = "RESET_PASSWORD")
    public Result<Void> resetPassword(@PathVariable Long id, @Valid @RequestBody ResetPasswordRequest request) {
        userService.resetPassword(id, request);
        return Result.ok();
    }
}
