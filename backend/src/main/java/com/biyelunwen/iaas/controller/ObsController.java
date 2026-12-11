package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.audit.AuditLog;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.common.Result;
import com.biyelunwen.iaas.dto.ObsBucketCreateRequest;
import com.biyelunwen.iaas.dto.ObsPresignRequest;
import com.biyelunwen.iaas.security.RequirePermissions;
import com.biyelunwen.iaas.service.ObsService;
import com.biyelunwen.iaas.vo.ObsBucketVO;
import com.biyelunwen.iaas.vo.ObsObjectVO;
import com.biyelunwen.iaas.vo.ObsPresignVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/v1/obs")
@RequirePermissions({"obs:manage"})
@RequiredArgsConstructor
public class ObsController {

    private final ObsService obsService;

    @GetMapping("/buckets")
    public Result<PageResult<ObsBucketVO>> listBuckets(
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String keyword) {
        return Result.ok(obsService.listBuckets(page, size, keyword));
    }

    @PostMapping("/buckets")
    @AuditLog(module = "OBS", action = "CREATE_BUCKET")
    public Result<ObsBucketVO> createBucket(@Valid @RequestBody ObsBucketCreateRequest request) {
        return Result.ok(obsService.createBucket(request));
    }

    @DeleteMapping("/buckets/{bucketId}")
    @AuditLog(module = "OBS", action = "DELETE_BUCKET")
    public Result<Void> deleteBucket(@PathVariable Long bucketId) {
        obsService.deleteBucket(bucketId);
        return Result.ok();
    }

    @GetMapping("/buckets/{bucketId}/objects")
    public Result<PageResult<ObsObjectVO>> listObjects(
            @PathVariable Long bucketId,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "10") long size,
            @RequestParam(required = false) String keyword) {
        return Result.ok(obsService.listObjects(bucketId, page, size, keyword));
    }

    @PostMapping(value = "/buckets/{bucketId}/objects/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @AuditLog(module = "OBS", action = "UPLOAD_OBJECT")
    public Result<ObsObjectVO> uploadObject(
            @PathVariable Long bucketId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "objectKey", required = false) String objectKey) {
        return Result.ok(obsService.uploadObject(bucketId, file, objectKey));
    }

    @GetMapping("/buckets/{bucketId}/objects/{objectId}/download")
    public ResponseEntity<Resource> downloadObject(
            @PathVariable Long bucketId,
            @PathVariable Long objectId) {
        ObsService.ObsDownloadPayload payload = obsService.downloadObject(bucketId, objectId);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(payload.filename(), StandardCharsets.UTF_8)
                .build();
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType(payload.contentType()));
        if (payload.sizeBytes() >= 0) {
            builder.contentLength(payload.sizeBytes());
        }
        return builder.body(payload.resource());
    }

    @PostMapping("/buckets/{bucketId}/objects/{objectId}/presign")
    @AuditLog(module = "OBS", action = "PRESIGN_URL")
    public Result<ObsPresignVO> presignObject(
            @PathVariable Long bucketId,
            @PathVariable Long objectId,
            @Valid @RequestBody(required = false) ObsPresignRequest request) {
        Integer expireSeconds = request != null ? request.getExpireSeconds() : 900;
        return Result.ok(obsService.presignDownload(bucketId, objectId, expireSeconds));
    }

    @DeleteMapping("/buckets/{bucketId}/objects/{objectId}")
    @AuditLog(module = "OBS", action = "DELETE_OBJECT")
    public Result<Void> deleteObject(
            @PathVariable Long bucketId,
            @PathVariable Long objectId) {
        obsService.deleteObject(bucketId, objectId);
        return Result.ok();
    }
}
