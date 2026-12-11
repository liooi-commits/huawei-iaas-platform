package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.LoginRequest;
import com.biyelunwen.iaas.service.AuthService;
import com.biyelunwen.iaas.vo.LoginVO;
import com.biyelunwen.iaas.vo.UserInfoVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    @AuditLog(module = "AUTH", action = "USER_LOGIN")
    public Result<LoginVO> login(@Valid @RequestBody LoginRequest request) {
        return Result.ok(authService.login(request));
    }

    @PostMapping("/logout")
    @AuditLog(module = "AUTH", action = "USER_LOGOUT")
    public Result<Void> logout() {
        authService.logout();
        return Result.ok();
    }

    @GetMapping("/me")
    public Result<UserInfoVO> me() {
        return Result.ok(authService.currentUserInfo());
    }
}
