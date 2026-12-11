package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.cloud.CloudObsClient;
import com.biyelunwen.iaas.cloud.MockCloudObsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.ObsBucketCreateRequest;
import com.biyelunwen.iaas.entity.CloudObsBucket;
import com.biyelunwen.iaas.entity.CloudObsObject;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudObsBucketMapper;
import com.biyelunwen.iaas.mapper.CloudObsObjectMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.ObsBucketVO;
import com.biyelunwen.iaas.vo.ObsObjectVO;
import com.biyelunwen.iaas.vo.ObsPresignVO;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ObsService {

    private final CloudObsBucketMapper cloudObsBucketMapper;
    private final CloudObsObjectMapper cloudObsObjectMapper;
    private final SysUserMapper sysUserMapper;
    private final CloudObsClient cloudObsClient;
    private final CloudProperties cloudProperties;

    public PageResult<ObsBucketVO> listBuckets(long page, long size, String keyword) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        boolean isAdmin = "ADMIN".equalsIgnoreCase(currentUser.getRoleCode());

        LambdaQueryWrapper<CloudObsBucket> wrapper = new LambdaQueryWrapper<>();
        if (!isAdmin) {
            wrapper.eq(CloudObsBucket::getUserId, currentUser.getUserId());
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.like(CloudObsBucket::getBucketName, keyword.trim());
        }
        wrapper.orderByDesc(CloudObsBucket::getCreatedAt, CloudObsBucket::getId);

        Page<CloudObsBucket> dbPage = cloudObsBucketMapper.selectPage(new Page<>(page, size), wrapper);
        List<CloudObsBucket> buckets = dbPage.getRecords();
        Map<Long, String> usernameMap = resolveUsernames(buckets);

        List<ObsBucketVO> records = buckets.stream()
                .map(bucket -> toBucketVO(bucket, usernameMap.get(bucket.getUserId())))
                .toList();

        return new PageResult<>(records, dbPage.getTotal(), dbPage.getCurrent(), dbPage.getSize());
    }

    public ObsBucketVO createBucket(ObsBucketCreateRequest request) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        String bucketName = request.getBucketName().trim().toLowerCase();

        Long existing = cloudObsBucketMapper.selectCount(
                new LambdaQueryWrapper<CloudObsBucket>().eq(CloudObsBucket::getBucketName, bucketName)
        );
        if (existing != null && existing > 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "存储桶名称已存在: " + bucketName);
        }

        String region = StringUtils.hasText(request.getRegion())
                ? request.getRegion().trim()
                : cloudProperties.getHuaweicloud().getRegion();
        String storageClass = StringUtils.hasText(request.getStorageClass())
                ? request.getStorageClass().trim().toUpperCase()
                : "STANDARD";
        String acl = StringUtils.hasText(request.getAcl())
                ? request.getAcl().trim().toUpperCase()
                : "PRIVATE";

        cloudObsClient.createBucket(bucketName, region, storageClass, acl);

        LocalDateTime now = LocalDateTime.now();
        CloudObsBucket bucket = new CloudObsBucket();
        bucket.setUserId(currentUser.getUserId());
        bucket.setBucketName(bucketName);
        bucket.setRegion(region);
        bucket.setStorageClass(storageClass);
        bucket.setAcl(acl);
        bucket.setObjectCount(0);
        bucket.setTotalSizeBytes(0L);
        bucket.setCreatedAt(now);
        bucket.setUpdatedAt(now);
        cloudObsBucketMapper.insert(bucket);

        return toBucketVO(bucket, currentUser.getUsername());
    }

    public void deleteBucket(Long bucketId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudObsBucket bucket = requireAccessibleBucket(currentUser, bucketId);

        Long objCount = cloudObsObjectMapper.selectCount(
                new LambdaQueryWrapper<CloudObsObject>().eq(CloudObsObject::getBucketId, bucketId)
        );
        if (objCount != null && objCount > 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "Bucket is not empty: 请先清空桶内对象");
        }

        cloudObsClient.deleteBucket(bucket.getBucketName());
        cloudObsBucketMapper.deleteById(bucketId);
    }

    public PageResult<ObsObjectVO> listObjects(Long bucketId, long page, long size, String keyword) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        requireAccessibleBucket(currentUser, bucketId);

        LambdaQueryWrapper<CloudObsObject> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(CloudObsObject::getBucketId, bucketId);
        if (StringUtils.hasText(keyword)) {
            wrapper.like(CloudObsObject::getObjectKey, keyword.trim());
        }
        wrapper.orderByDesc(CloudObsObject::getCreatedAt, CloudObsObject::getId);

        Page<CloudObsObject> dbPage = cloudObsObjectMapper.selectPage(new Page<>(page, size), wrapper);
        List<ObsObjectVO> records = dbPage.getRecords().stream().map(this::toObjectVO).toList();
        return new PageResult<>(records, dbPage.getTotal(), dbPage.getCurrent(), dbPage.getSize());
    }

    @Transactional(rollbackFor = Exception.class)
    public ObsObjectVO uploadObject(Long bucketId, MultipartFile file, String objectKey) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudObsBucket bucket = requireAccessibleBucket(currentUser, bucketId);

        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "上传文件不能为空");
        }

        String rawKey = StringUtils.hasText(objectKey) ? objectKey : file.getOriginalFilename();
        String sanitizedKey = MockCloudObsClient.sanitizeObjectKey(rawKey);
        String contentType = StringUtils.hasText(file.getContentType())
                ? file.getContentType()
                : "application/octet-stream";

        CloudObsClient.ObsUploadResult uploadResult;
        try (InputStream in = file.getInputStream()) {
            uploadResult = cloudObsClient.uploadObject(
                    bucket.getBucketName(),
                    sanitizedKey,
                    in,
                    file.getSize(),
                    contentType
            );
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "读取上传文件流失败: " + ex.getMessage());
        }

        LocalDateTime now = LocalDateTime.now();
        CloudObsObject existing = cloudObsObjectMapper.selectOne(
                new LambdaQueryWrapper<CloudObsObject>()
                        .eq(CloudObsObject::getBucketId, bucketId)
                        .eq(CloudObsObject::getObjectKey, sanitizedKey)
        );
        if (existing != null) {
            existing.setUserId(currentUser.getUserId());
            existing.setSizeBytes(file.getSize());
            existing.setContentType(contentType);
            existing.setEtag(uploadResult.etag());
            existing.setStoragePath(uploadResult.storagePath());
            existing.setUpdatedAt(now);
            cloudObsObjectMapper.updateById(existing);
            refreshBucketStats(bucket);
            return toObjectVO(existing);
        }

        CloudObsObject entity = new CloudObsObject();
        entity.setBucketId(bucketId);
        entity.setUserId(currentUser.getUserId());
        entity.setObjectKey(sanitizedKey);
        entity.setSizeBytes(file.getSize());
        entity.setContentType(contentType);
        entity.setEtag(uploadResult.etag());
        entity.setStoragePath(uploadResult.storagePath());
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        cloudObsObjectMapper.insert(entity);

        refreshBucketStats(bucket);
        return toObjectVO(entity);
    }

    public ObsDownloadPayload downloadObject(Long bucketId, Long objectId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudObsBucket bucket = requireAccessibleBucket(currentUser, bucketId);
        CloudObsObject obj = requireBucketObject(bucketId, objectId);

        InputStream stream = cloudObsClient.downloadObject(bucket.getBucketName(), obj.getObjectKey());
        String filename = extractFilename(obj.getObjectKey());
        String contentType = StringUtils.hasText(obj.getContentType())
                ? obj.getContentType()
                : "application/octet-stream";

        return new ObsDownloadPayload(
                filename,
                contentType,
                obj.getSizeBytes() != null ? obj.getSizeBytes() : -1L,
                new InputStreamResource(stream)
        );
    }

    public ObsPresignVO presignDownload(Long bucketId, Long objectId, Integer expireSeconds) {
        int ttl = expireSeconds != null ? expireSeconds : 900;
        if (ttl < 60 || ttl > 86400) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "临时分享链接有效期需在 60~86400 秒之间");
        }
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudObsBucket bucket = requireAccessibleBucket(currentUser, bucketId);
        CloudObsObject obj = requireBucketObject(bucketId, objectId);

        String url = cloudObsClient.generatePresignedDownloadUrl(
                bucket.getBucketName(), obj.getObjectKey(), ttl, bucketId, objectId);
        return ObsPresignVO.builder()
                .bucketId(bucketId)
                .objectId(objectId)
                .objectKey(obj.getObjectKey())
                .url(url)
                .expireSeconds(ttl)
                .expiresAt(LocalDateTime.now().plusSeconds(ttl))
                .mode(cloudObsClient.providerMode())
                .build();
    }

    public ObsDownloadPayload downloadPublicPresigned(Long bucketId, Long objectId, long expires, String signature) {
        if (bucketId == null || objectId == null || !StringUtils.hasText(signature)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "临时分享链接参数缺失或非法");
        }
        if (Instant.now().getEpochSecond() > expires) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "临时分享链接已过期，请重新生成");
        }
        if (!cloudObsClient.verifyPresignedSignature(bucketId, objectId, expires, signature)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "临时分享链接签名无效或已被篡改");
        }
        CloudObsBucket bucket = cloudObsBucketMapper.selectById(bucketId);
        if (bucket == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "OBS 存储桶不存在");
        }
        CloudObsObject obj = requireBucketObject(bucketId, objectId);
        InputStream stream = cloudObsClient.downloadObject(bucket.getBucketName(), obj.getObjectKey());
        String filename = extractFilename(obj.getObjectKey());
        String contentType = StringUtils.hasText(obj.getContentType())
                ? obj.getContentType()
                : "application/octet-stream";

        return new ObsDownloadPayload(
                filename,
                contentType,
                obj.getSizeBytes() != null ? obj.getSizeBytes() : -1L,
                new InputStreamResource(stream)
        );
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteObject(Long bucketId, Long objectId) {
        UserSession currentUser = UserContextHolder.requireCurrentUser();
        CloudObsBucket bucket = requireAccessibleBucket(currentUser, bucketId);
        CloudObsObject obj = requireBucketObject(bucketId, objectId);

        cloudObsClient.deleteObject(bucket.getBucketName(), obj.getObjectKey());
        cloudObsObjectMapper.deleteById(objectId);
        refreshBucketStats(bucket);
    }

    private CloudObsBucket requireAccessibleBucket(UserSession currentUser, Long bucketId) {
        CloudObsBucket bucket = cloudObsBucketMapper.selectById(bucketId);
        if (bucket == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "OBS 存储桶不存在");
        }
        if (!"ADMIN".equalsIgnoreCase(currentUser.getRoleCode())
                && !currentUser.getUserId().equals(bucket.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作其他用户的存储桶");
        }
        return bucket;
    }

    private CloudObsObject requireBucketObject(Long bucketId, Long objectId) {
        CloudObsObject obj = cloudObsObjectMapper.selectById(objectId);
        if (obj == null || !bucketId.equals(obj.getBucketId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "OBS 对象文件不存在");
        }
        return obj;
    }

    private void refreshBucketStats(CloudObsBucket bucket) {
        List<CloudObsObject> objects = cloudObsObjectMapper.selectList(
                new LambdaQueryWrapper<CloudObsObject>().eq(CloudObsObject::getBucketId, bucket.getId())
        );
        int count = objects != null ? objects.size() : 0;
        long totalBytes = objects != null
                ? objects.stream().mapToLong(o -> o.getSizeBytes() != null ? o.getSizeBytes() : 0L).sum()
                : 0L;
        bucket.setObjectCount(count);
        bucket.setTotalSizeBytes(totalBytes);
        bucket.setUpdatedAt(LocalDateTime.now());
        cloudObsBucketMapper.updateById(bucket);
    }

    private String extractFilename(String objectKey) {
        int idx = objectKey.lastIndexOf('/');
        return idx >= 0 && idx < objectKey.length() - 1 ? objectKey.substring(idx + 1) : objectKey;
    }

    private Map<Long, String> resolveUsernames(List<CloudObsBucket> buckets) {
        if (buckets == null || buckets.isEmpty()) {
            return Map.of();
        }
        List<Long> userIds = buckets.stream().map(CloudObsBucket::getUserId).distinct().toList();
        List<SysUser> users = sysUserMapper.selectByIds(userIds);
        if (users == null) {
            return Map.of();
        }
        return users.stream().collect(Collectors.toMap(SysUser::getId, SysUser::getUsername, (a, b) -> a));
    }

    private ObsBucketVO toBucketVO(CloudObsBucket entity, String ownerUsername) {
        return ObsBucketVO.builder()
                .id(entity.getId())
                .userId(entity.getUserId())
                .ownerUsername(ownerUsername)
                .bucketName(entity.getBucketName())
                .region(entity.getRegion())
                .storageClass(entity.getStorageClass())
                .acl(entity.getAcl())
                .objectCount(entity.getObjectCount() != null ? entity.getObjectCount() : 0)
                .totalSizeBytes(entity.getTotalSizeBytes() != null ? entity.getTotalSizeBytes() : 0L)
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private ObsObjectVO toObjectVO(CloudObsObject entity) {
        return ObsObjectVO.builder()
                .id(entity.getId())
                .bucketId(entity.getBucketId())
                .userId(entity.getUserId())
                .objectKey(entity.getObjectKey())
                .sizeBytes(entity.getSizeBytes())
                .contentType(entity.getContentType())
                .etag(entity.getEtag())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    public record ObsDownloadPayload(String filename, String contentType, long sizeBytes, Resource resource) {
    }
}
