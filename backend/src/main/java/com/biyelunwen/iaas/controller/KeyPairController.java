package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.KeyPairCreateRequest;
import com.biyelunwen.iaas.dto.KeyPairImportRequest;
import com.biyelunwen.iaas.security.RequirePermissions;
import com.biyelunwen.iaas.service.KeyPairService;
import com.biyelunwen.iaas.vo.KeyPairCreateVO;
import com.biyelunwen.iaas.vo.KeyPairVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/keypairs")
@RequiredArgsConstructor
public class KeyPairController {

    private final KeyPairService keyPairService;

    @GetMapping
    @RequirePermissions({"ecs:view"})
    public Result<List<KeyPairVO>> list(@RequestParam(required = false) String keyword) {
        return Result.ok(keyPairService.listKeyPairs(keyword));
    }

    @PostMapping
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "KEYPAIR", action = "CREATE")
    public Result<KeyPairCreateVO> create(@Valid @RequestBody KeyPairCreateRequest request) {
        return Result.ok(keyPairService.createKeyPair(request));
    }

    @PostMapping("/import")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "KEYPAIR", action = "IMPORT")
    public Result<KeyPairVO> importPublicKey(@Valid @RequestBody KeyPairImportRequest request) {
        return Result.ok(keyPairService.importKeyPair(request));
    }

    @DeleteMapping("/{id}")
    @RequirePermissions({"ecs:manage"})
    @AuditLog(module = "KEYPAIR", action = "DELETE")
    public Result<Void> delete(@PathVariable Long id) {
        keyPairService.deleteKeyPair(id);
        return Result.ok();
    }
}
