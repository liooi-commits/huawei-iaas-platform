package com.biyelunwen.iaas.controller;

import com.biyelunwen.iaas.service.ObsService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/v1/obs/public")
@RequiredArgsConstructor
public class ObsPublicController {

    private final ObsService obsService;

    @GetMapping("/presigned")
    public ResponseEntity<Resource> downloadPresigned(
            @RequestParam Long bucketId,
            @RequestParam Long objectId,
            @RequestParam long expires,
            @RequestParam String signature) {
        ObsService.ObsDownloadPayload payload = obsService.downloadPublicPresigned(bucketId, objectId, expires, signature);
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
}
