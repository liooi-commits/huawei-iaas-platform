package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.util.HuaweiCloudErrorTranslator;
import com.obs.services.ObsClient;
import com.obs.services.ObsConfiguration;
import com.obs.services.exception.ObsException;
import com.obs.services.model.AccessControlList;
import com.obs.services.model.CreateBucketRequest;
import com.obs.services.model.HttpMethodEnum;
import com.obs.services.model.ListBucketsRequest;
import com.obs.services.model.ListBucketsResult;
import com.obs.services.model.ListObjectsRequest;
import com.obs.services.model.ObjectListing;
import com.obs.services.model.ObjectMetadata;
import com.obs.services.model.ObsBucket;
import com.obs.services.model.ObsObject;
import com.obs.services.model.PutObjectResult;
import com.obs.services.model.S3Bucket;
import com.obs.services.model.StorageClassEnum;
import com.obs.services.model.TemporarySignatureRequest;
import com.obs.services.model.TemporarySignatureResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.util.List;
import java.util.function.Supplier;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "huaweicloud")
public class HuaweiCloudObsClient implements CloudObsClient {

    private final CloudProperties cloudProperties;
    private final HuaweiCloudHttpConfigFactory httpConfigFactory;
    private final CloudCallExecutor cloudCallExecutor;
    private volatile ObsClient obsClient;

    @Autowired
    public HuaweiCloudObsClient(CloudProperties cloudProperties,
                                @Autowired(required = false) HuaweiCloudHttpConfigFactory httpConfigFactory,
                                @Autowired(required = false) CloudCallExecutor cloudCallExecutor) {
        this.cloudProperties = cloudProperties;
        this.httpConfigFactory = httpConfigFactory != null ? httpConfigFactory : new HuaweiCloudHttpConfigFactory();
        this.cloudCallExecutor = cloudCallExecutor;
    }

    public HuaweiCloudObsClient(CloudProperties cloudProperties) {
        this(cloudProperties, (HuaweiCloudHttpConfigFactory) null, null);
    }

    HuaweiCloudObsClient(CloudProperties cloudProperties, ObsClient obsClient) {
        this(cloudProperties, (HuaweiCloudHttpConfigFactory) null, null);
        this.obsClient = obsClient;
    }

    private <T> T call(String operation, boolean readOnly, Supplier<T> action) {
        if (cloudCallExecutor != null) {
            return cloudCallExecutor.execute("OBS", operation, readOnly, action);
        }
        return action.get();
    }

    @Override
    public String providerMode() {
        return "huaweicloud:" + cloudProperties.getHuaweicloud().getObsEndpoint();
    }

    @Override
    public String probeConnectivity() {
        try {
            List<S3Bucket> buckets = call("probeConnectivity", true, () -> getClient().listBuckets());
            int count = buckets != null ? buckets.size() : 0;
            return "OBS 对象存储连通正常（存储桶数: " + count + "）";
        } catch (ObsException ex) {
            throw HuaweiCloudErrorTranslator.translateObs("OBS 连通性探测失败", ex);
        }
    }

    @Override
    public List<CloudBucketSnapshot> listCloudBuckets() {
        try {
            int maxKeys = Math.min(1000, httpConfigFactory.getSyncPageSize());
            PaginationGuard.PaginatedResult<ObsBucket> paged = PaginationGuard.paginateWithSlices(
                    httpConfigFactory.getMaxSyncPages(),
                    maxKeys,
                    marker -> {
                        ListBucketsRequest req = new ListBucketsRequest();
                        req.setQueryLocation(true);
                        req.setMaxKeys(maxKeys);
                        if (StringUtils.hasText(marker)) {
                            req.setMarker(marker);
                        }
                        ListBucketsResult resp = call("listBucketsV2", true, () -> getClient().listBucketsV2(req));
                        List<ObsBucket> buckets = resp != null && resp.getBuckets() != null
                                ? resp.getBuckets()
                                : List.of();
                        String nextMarker = resp != null ? resp.getNextMarker() : null;
                        Boolean hasMore = resp != null ? resp.isTruncated() : Boolean.FALSE;
                        return PaginationGuard.PageSlice.of(buckets, nextMarker, hasMore);
                    },
                    ObsBucket::getBucketName
            );
            return paged.items().stream()
                    .filter(b -> StringUtils.hasText(b.getBucketName()))
                    .map(b -> new CloudBucketSnapshot(
                            b.getBucketName(),
                            StringUtils.hasText(b.getLocation()) ? b.getLocation() : cloudProperties.getHuaweicloud().getRegion(),
                            StringUtils.hasText(b.getStorageClass()) ? b.getStorageClass().toUpperCase() : "STANDARD",
                            "PRIVATE"
                    ))
                    .toList();
        } catch (ObsException ex) {
            throw HuaweiCloudErrorTranslator.translateObs("查询 OBS 存储桶列表失败", ex);
        }
    }

    public List<ObsObject> listBucketObjectsPaged(String bucketName, String prefix) {
        try {
            int maxKeys = Math.min(1000, httpConfigFactory.getSyncPageSize());
            PaginationGuard.PaginatedResult<ObsObject> paged = PaginationGuard.paginateWithSlices(
                    httpConfigFactory.getMaxSyncPages(),
                    maxKeys,
                    marker -> {
                        ListObjectsRequest req = new ListObjectsRequest(bucketName);
                        req.setMaxKeys(maxKeys);
                        if (StringUtils.hasText(prefix)) {
                            req.setPrefix(prefix);
                        }
                        if (StringUtils.hasText(marker)) {
                            req.setMarker(marker);
                        }
                        ObjectListing listing = call("listObjects", true, () -> getClient().listObjects(req));
                        List<ObsObject> objs = listing != null && listing.getObjects() != null
                                ? listing.getObjects()
                                : List.of();
                        String nextMarker = listing != null ? listing.getNextMarker() : null;
                        Boolean hasMore = listing != null ? listing.isTruncated() : Boolean.FALSE;
                        return PaginationGuard.PageSlice.of(objs, nextMarker, hasMore);
                    },
                    ObsObject::getObjectKey
            );
            return paged.items();
        } catch (ObsException ex) {
            throw HuaweiCloudErrorTranslator.translateObs("列举 OBS 存储桶对象失败", ex);
        }
    }

    private ObsClient getClient() {
        if (obsClient == null) {
            synchronized (this) {
                if (obsClient == null) {
                    CloudProperties.HuaweiCloud hc = cloudProperties.getHuaweicloud();
                    if (!StringUtils.hasText(hc.getAk()) || !StringUtils.hasText(hc.getSk())
                            || !StringUtils.hasText(hc.getObsEndpoint())) {
                        throw new BusinessException(ErrorCode.CLOUD_API_ERROR,
                                "华为云 AK/SK 或 OBS Endpoint 未配置，无法调用真实 OBS 接口");
                    }
                    ObsConfiguration config = httpConfigFactory.buildObsConfiguration(hc.getObsEndpoint());
                    obsClient = new ObsClient(hc.getAk(), hc.getSk(), config);
                }
            }
        }
        return obsClient;
    }

    @Override
    public void createBucket(String bucketName, String region, String storageClass, String acl) {
        try {
            CreateBucketRequest req = new CreateBucketRequest(bucketName);
            if (StringUtils.hasText(region)) {
                req.setLocation(region);
            }
            req.setBucketStorageClass(mapStorageClass(storageClass));
            req.setAcl(mapAcl(acl));
            call("createBucket", false, () -> getClient().createBucket(req));
        } catch (ObsException ex) {
            throw HuaweiCloudErrorTranslator.translateObs("创建 OBS 存储桶失败", ex);
        }
    }

    private StorageClassEnum mapStorageClass(String storageClass) {
        if (!StringUtils.hasText(storageClass)) {
            return StorageClassEnum.STANDARD;
        }
        return switch (storageClass.trim().toUpperCase()) {
            case "WARM" -> StorageClassEnum.WARM;
            case "COLD" -> StorageClassEnum.COLD;
            default -> StorageClassEnum.STANDARD;
        };
    }

    private AccessControlList mapAcl(String acl) {
        if (!StringUtils.hasText(acl)) {
            return AccessControlList.REST_CANNED_PRIVATE;
        }
        return switch (acl.trim().toUpperCase()) {
            case "PUBLIC_READ" -> AccessControlList.REST_CANNED_PUBLIC_READ;
            case "PUBLIC_READ_WRITE" -> AccessControlList.REST_CANNED_PUBLIC_READ_WRITE;
            default -> AccessControlList.REST_CANNED_PRIVATE;
        };
    }

    @Override
    public void deleteBucket(String bucketName) {
        try {
            call("deleteBucket", false, () -> getClient().deleteBucket(bucketName));
        } catch (ObsException ex) {
            throw HuaweiCloudErrorTranslator.translateObs("删除 OBS 存储桶失败", ex);
        }
    }

    @Override
    public ObsUploadResult uploadObject(String bucketName,
                                        String objectKey,
                                        InputStream data,
                                        long sizeBytes,
                                        String contentType) {
        try {
            ObjectMetadata metadata = new ObjectMetadata();
            metadata.setContentLength(sizeBytes);
            if (StringUtils.hasText(contentType)) {
                metadata.setContentType(contentType);
            }
            PutObjectResult result = call("putObject", false,
                    () -> getClient().putObject(bucketName, objectKey, data, metadata));
            return new ObsUploadResult(result.getEtag(), result.getObjectUrl());
        } catch (ObsException ex) {
            throw HuaweiCloudErrorTranslator.translateObs("上传 OBS 对象失败", ex);
        }
    }

    @Override
    public InputStream downloadObject(String bucketName, String objectKey) {
        try {
            ObsObject obj = call("getObject", true, () -> getClient().getObject(bucketName, objectKey));
            if (obj == null || obj.getObjectContent() == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "OBS 对象不存在");
            }
            return obj.getObjectContent();
        } catch (ObsException ex) {
            throw HuaweiCloudErrorTranslator.translateObs("下载 OBS 对象失败", ex);
        }
    }

    @Override
    public void deleteObject(String bucketName, String objectKey) {
        try {
            call("deleteObject", false, () -> getClient().deleteObject(bucketName, objectKey));
        } catch (ObsException ex) {
            throw HuaweiCloudErrorTranslator.translateObs("删除 OBS 对象失败", ex);
        }
    }

    @Override
    public String generatePresignedDownloadUrl(String bucketName,
                                               String objectKey,
                                               int expireSeconds,
                                               Long bucketId,
                                               Long objectId) {
        try {
            TemporarySignatureRequest req = new TemporarySignatureRequest(
                    HttpMethodEnum.GET, bucketName, objectKey, null, expireSeconds);
            TemporarySignatureResponse resp = call("createTemporarySignature", true,
                    () -> getClient().createTemporarySignature(req));
            return resp.getSignedUrl();
        } catch (ObsException ex) {
            throw HuaweiCloudErrorTranslator.translateObs("生成 OBS 临时签名链接失败", ex);
        }
    }
}
