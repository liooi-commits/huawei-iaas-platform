package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.config.ObsPresignProperties;
import com.biyelunwen.iaas.config.StartupSecurityValidator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockCloudObsClient implements CloudObsClient {

    private final CloudProperties cloudProperties;
    private final String signingSecret;

    public MockCloudObsClient(CloudProperties cloudProperties) {
        this(cloudProperties, (ObsPresignProperties) null);
    }

    public MockCloudObsClient(CloudProperties cloudProperties, ObsPresignProperties obsPresignProperties) {
        this.cloudProperties = cloudProperties;
        String configured = obsPresignProperties != null ? obsPresignProperties.getSecret() : null;
        if (StartupSecurityValidator.isBlankOrPlaceholder(configured)) {
            byte[] randomBytes = new byte[32];
            new SecureRandom().nextBytes(randomBytes);
            this.signingSecret = HexFormat.of().formatHex(randomBytes);
            log.warn("【安全警告】mock 模式未配置有效的独立 OBS_PRESIGN_SECRET，已为本次启动随机生成临时预签名密钥（重启后失效），不会回退到 JWT 密钥。");
        } else {
            this.signingSecret = configured.trim();
        }
    }

    @Autowired
    public MockCloudObsClient(CloudProperties cloudProperties,
                              ObjectProvider<ObsPresignProperties> obsPresignPropertiesProvider) {
        this(cloudProperties, obsPresignPropertiesProvider != null ? obsPresignPropertiesProvider.getIfAvailable() : null);
    }

    @Override
    public String providerMode() {
        return "mock";
    }

    @Override
    public String probeConnectivity() {
        return "Mock OBS 对象存储适配器就绪（支持本地安全读写与限时预签名外链）";
    }

    @Override
    public java.util.List<CloudBucketSnapshot> listCloudBuckets() {
        String region = (cloudProperties.getHuaweicloud() != null
                && StringUtils.hasText(cloudProperties.getHuaweicloud().getRegion()))
                ? cloudProperties.getHuaweicloud().getRegion().trim()
                : "cn-north-4";
        return java.util.List.of(
                new CloudBucketSnapshot("cloud-existing-assets", region, "STANDARD", "PRIVATE")
        );
    }

    @Override
    public void createBucket(String bucketName, String region, String storageClass, String acl) {
        if (bucketName != null && bucketName.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud OBS bucket error");
        }
        try {
            Path bucketDir = resolveBucketDir(bucketName);
            Files.createDirectories(bucketDir);
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "创建模拟 OBS 存储桶目录失败: " + ex.getMessage());
        }
    }

    @Override
    public void deleteBucket(String bucketName) {
        if (bucketName != null && bucketName.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud OBS delete bucket error");
        }
        try {
            Path bucketDir = resolveBucketDir(bucketName);
            if (Files.exists(bucketDir)) {
                Files.deleteIfExists(bucketDir);
            }
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.CONFLICT, "存储桶目录非空或无法删除: " + ex.getMessage());
        }
    }

    @Override
    public ObsUploadResult uploadObject(String bucketName,
                                        String objectKey,
                                        InputStream data,
                                        long sizeBytes,
                                        String contentType) {
        if ((bucketName != null && bucketName.contains("fail-cloud"))
                || (objectKey != null && objectKey.contains("fail-cloud"))) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud OBS upload error");
        }
        Path targetPath = resolveObjectPath(bucketName, objectKey);
        try {
            if (targetPath.getParent() != null) {
                Files.createDirectories(targetPath.getParent());
            }
            byte[] bytes = readAllBytes(data);
            Files.write(targetPath, bytes);
            String etag = md5Hex(bytes);
            return new ObsUploadResult(etag, targetPath.toString());
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "写入模拟 OBS 对象失败: " + ex.getMessage());
        }
    }

    @Override
    public InputStream downloadObject(String bucketName, String objectKey) {
        Path targetPath = resolveObjectPath(bucketName, objectKey);
        if (!Files.exists(targetPath) || Files.isDirectory(targetPath)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "OBS 对象文件不存在: " + objectKey);
        }
        try {
            return Files.newInputStream(targetPath);
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "读取模拟 OBS 对象失败: " + ex.getMessage());
        }
    }

    @Override
    public void deleteObject(String bucketName, String objectKey) {
        Path targetPath = resolveObjectPath(bucketName, objectKey);
        try {
            Files.deleteIfExists(targetPath);
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "删除模拟 OBS 对象失败: " + ex.getMessage());
        }
    }

    @Override
    public String generatePresignedDownloadUrl(String bucketName,
                                               String objectKey,
                                               int expireSeconds,
                                               Long bucketId,
                                               Long objectId) {
        long expires = Instant.now().getEpochSecond() + expireSeconds;
        String signature = signPresigned(bucketId, objectId, expires);
        return "/api/v1/obs/public/presigned?bucketId=" + bucketId
                + "&objectId=" + objectId
                + "&expires=" + expires
                + "&signature=" + signature;
    }

    @Override
    public boolean verifyPresignedSignature(Long bucketId, Long objectId, long expires, String signature) {
        if (bucketId == null || objectId == null || !StringUtils.hasText(signature)) {
            return false;
        }
        String expected = signPresigned(bucketId, objectId, expires);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                signature.trim().getBytes(StandardCharsets.UTF_8)
        );
    }

    private String signPresigned(Long bucketId, Long objectId, long expires) {
        String payload = "obs-presign:" + bucketId + ":" + objectId + ":" + expires;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "生成 OBS 分享签名失败: " + ex.getMessage());
        }
    }

    public Path resolveBucketDir(String bucketName) {
        if (!StringUtils.hasText(bucketName) || bucketName.contains("..") || bucketName.contains("/") || bucketName.contains("\\")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "非法的存储桶名称");
        }
        Path baseRoot = Paths.get(cloudProperties.getMock().getObsStorageDir()).toAbsolutePath().normalize();
        Path bucketRoot = baseRoot.resolve(bucketName).normalize();
        if (!bucketRoot.startsWith(baseRoot)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "存储桶路径越界");
        }
        return bucketRoot;
    }

    public Path resolveObjectPath(String bucketName, String objectKey) {
        String sanitized = sanitizeObjectKey(objectKey);
        Path bucketRoot = resolveBucketDir(bucketName);
        Path resolved = bucketRoot.resolve(sanitized).normalize();
        if (!resolved.startsWith(bucketRoot) || resolved.equals(bucketRoot)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "非法的对象路径（禁止路径穿越）");
        }
        return resolved;
    }

    public static String sanitizeObjectKey(String objectKey) {
        if (!StringUtils.hasText(objectKey)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "对象键名不能为空");
        }
        String trimmed = objectKey.trim();
        if (trimmed.startsWith("/") || trimmed.startsWith("\\") || trimmed.contains("\\") || trimmed.contains("..")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "非法的对象键名（不允许路径穿越或反斜杠）");
        }
        for (String segment : trimmed.split("/")) {
            if ("..".equals(segment) || ".".equals(segment) || segment.isEmpty()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "非法的对象路径片段");
            }
        }
        return trimmed;
    }

    private byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = in.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private String md5Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(bytes);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            return "";
        }
    }
}
