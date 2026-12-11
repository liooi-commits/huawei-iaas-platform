package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.PrivateImageCreateRequest;
import com.biyelunwen.iaas.security.RequirePermissions;
import com.biyelunwen.iaas.service.PrivateImageService;
import com.biyelunwen.iaas.vo.PrivateImageVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/images/private")
@RequiredArgsConstructor
public class PrivateImageController {

    private final PrivateImageService privateImageService;

    @GetMapping
    @RequirePermissions({"ecs:view"})
    public Result<List<PrivateImageVO>> list() {
        return Result.ok(privateImageService.listPrivateImages());
    }

    @PostMapping
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "IMS", action = "CREATE_PRIVATE_IMAGE")
    public Result<PrivateImageVO> create(@Valid @RequestBody PrivateImageCreateRequest request) {
        return Result.ok(privateImageService.createPrivateImage(request));
    }

    @DeleteMapping("/{id}")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "IMS", action = "DELETE_PRIVATE_IMAGE")
    public Result<Void> delete(@PathVariable Long id) {
        privateImageService.deletePrivateImage(id);
        return Result.ok();
    }
}
