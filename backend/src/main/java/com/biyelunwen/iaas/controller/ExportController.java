package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.security.RequireRoles;
import com.biyelunwen.iaas.service.ExportService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Provides UTF-8 BOM CSV export endpoints for cloud resources and admin audit logs.
 */
@RestController
@RequestMapping("/api/v1/export")
@RequiredArgsConstructor
public class ExportController {

    private static final MediaType TEXT_CSV_UTF8 = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final ExportService exportService;

    @GetMapping("/resources")
    @AuditLog(module = "EXPORT", action = "EXPORT_RESOURCES_CSV")
    public ResponseEntity<byte[]> exportResources(@RequestParam String type) {
        byte[] csvBytes = exportService.exportResourcesCsv(type);
        String safeType = type == null ? "resources" : type.trim().toLowerCase(Locale.ROOT);
        return buildCsvResponse("resources-" + safeType + ".csv", csvBytes);
    }

    @GetMapping("/audit-logs")
    @RequireRoles({"ADMIN"})
    @AuditLog(module = "EXPORT", action = "EXPORT_AUDIT_LOGS_CSV")
    public ResponseEntity<byte[]> exportAuditLogs(
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String action) {
        byte[] csvBytes = exportService.exportAuditLogsCsv(module, action);
        return buildCsvResponse("audit-logs.csv", csvBytes);
    }

    @GetMapping("/cloud-api-logs")
    @RequireRoles({"ADMIN"})
    @AuditLog(module = "EXPORT", action = "EXPORT_CLOUD_API_LOGS_CSV")
    public ResponseEntity<byte[]> exportCloudApiLogs(
            @RequestParam(required = false) String serviceName,
            @RequestParam(required = false) Boolean success) {
        byte[] csvBytes = exportService.exportCloudApiLogsCsv(serviceName, success);
        return buildCsvResponse("cloud-api-logs.csv", csvBytes);
    }

    private ResponseEntity<byte[]> buildCsvResponse(String filename, byte[] body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(TEXT_CSV_UTF8);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        return ResponseEntity.ok().headers(headers).body(body);
    }
}
