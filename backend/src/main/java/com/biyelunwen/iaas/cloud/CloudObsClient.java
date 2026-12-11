package com.biyelunwen.iaas.cloud;

import java.io.InputStream;
import java.util.List;

public interface CloudObsClient {

    String providerMode();

    default String probeConnectivity() {
        return "OBS adapter ready (" + providerMode() + ")";
    }

    void createBucket(String bucketName, String region, String storageClass, String acl);

    void deleteBucket(String bucketName);

    ObsUploadResult uploadObject(String bucketName, String objectKey, InputStream data, long sizeBytes, String contentType);

    InputStream downloadObject(String bucketName, String objectKey);

    void deleteObject(String bucketName, String objectKey);

    default String generatePresignedDownloadUrl(String bucketName,
                                                String objectKey,
                                                int expireSeconds,
                                                Long bucketId,
                                                Long objectId) {
        throw new UnsupportedOperationException("Presigned URL not supported by this OBS adapter");
    }

    default boolean verifyPresignedSignature(Long bucketId, Long objectId, long expires, String signature) {
        return false;
    }

    default List<CloudBucketSnapshot> listCloudBuckets() {
        return List.of();
    }

    record ObsUploadResult(String etag, String storagePath) {
    }

    record CloudBucketSnapshot(
            String bucketName,
            String region,
            String storageClass,
            String acl
    ) {
    }
}
