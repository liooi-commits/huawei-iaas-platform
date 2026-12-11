package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.config.CloudProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/health")
@RequiredArgsConstructor
public class HealthController {

    private final CloudProperties cloudProperties;

    @Value("${spring.application.name:huawei-iaas-platform}")
    private String appName;

    @GetMapping
    public Result<Map<String, Object>> health() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", "UP");
        payload.put("cloudMode", cloudProperties.getMode());
        payload.put("appName", appName);
        payload.put("timestamp", System.currentTimeMillis());
        return Result.ok(payload);
    }
}
