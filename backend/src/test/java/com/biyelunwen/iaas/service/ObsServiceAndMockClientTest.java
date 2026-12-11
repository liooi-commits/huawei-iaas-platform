package com.biyelunwen.iaas.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.biyelunwen.iaas.cloud.MockCloudObsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.config.CloudProperties;
import com.biyelunwen.iaas.dto.ObsBucketCreateRequest;
import com.biyelunwen.iaas.entity.CloudObsBucket;
import com.biyelunwen.iaas.entity.CloudObsObject;
import com.biyelunwen.iaas.mapper.CloudObsBucketMapper;
import com.biyelunwen.iaas.mapper.CloudObsObjectMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.ObsBucketVO;
import com.biyelunwen.iaas.vo.ObsObjectVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ObsServiceAndMockClientTest {

    @TempDir
    Path tempDir;

    @Mock
    private CloudObsBucketMapper cloudObsBucketMapper;
    @Mock
    private CloudObsObjectMapper cloudObsObjectMapper;
    @Mock
    private SysUserMapper sysUserMapper;

    private MockCloudObsClient mockCloudObsClient;
    private ObsService obsService;

    @BeforeEach
    void setUp() {
        CloudProperties props = new CloudProperties();
        props.getMock().setObsStorageDir(tempDir.toString());
        mockCloudObsClient = new MockCloudObsClient(props);
        obsService = new ObsService(cloudObsBucketMapper, cloudObsObjectMapper, sysUserMapper, mockCloudObsClient, props);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void bucketDuplicateNonEmptyAndOwnershipChecks() {
        setSession(2L, "student01", "USER");

        ObsBucketCreateRequest dupReq = new ObsBucketCreateRequest();
        dupReq.setBucketName("lab-bucket-01");
        when(cloudObsBucketMapper.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> obsService.createBucket(dupReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);

        // Non-empty bucket delete rejected
        CloudObsBucket ownBucket = new CloudObsBucket();
        ownBucket.setId(5L);
        ownBucket.setUserId(2L);
        ownBucket.setBucketName("lab-bucket-01");
        when(cloudObsBucketMapper.selectById(5L)).thenReturn(ownBucket);
        when(cloudObsObjectMapper.selectCount(any())).thenReturn(2L);

        assertThatThrownBy(() -> obsService.deleteBucket(5L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(409);

        // Cross-user delete rejected with 403
        CloudObsBucket otherBucket = new CloudObsBucket();
        otherBucket.setId(6L);
        otherBucket.setUserId(1L);
        otherBucket.setBucketName("admin-bucket");
        when(cloudObsBucketMapper.selectById(6L)).thenReturn(otherBucket);

        assertThatThrownBy(() -> obsService.deleteBucket(6L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);
    }

    @Test
    void objectUploadListDownloadDeleteRoundTripAndPathTraversalBlock() throws Exception {
        setSession(2L, "student01", "USER");

        ObsBucketCreateRequest createReq = new ObsBucketCreateRequest();
        createReq.setBucketName("student-demo-bucket");
        when(cloudObsBucketMapper.selectCount(any())).thenReturn(0L);
        ObsBucketVO bucketVO = obsService.createBucket(createReq);
        assertThat(bucketVO.getBucketName()).isEqualTo("student-demo-bucket");

        CloudObsBucket bucket = new CloudObsBucket();
        bucket.setId(10L);
        bucket.setUserId(2L);
        bucket.setBucketName("student-demo-bucket");
        when(cloudObsBucketMapper.selectById(10L)).thenReturn(bucket);

        // Path traversal rejected
        MockMultipartFile evilFile = new MockMultipartFile("file", "note.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> obsService.uploadObject(10L, evilFile, "../secret.txt"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);
        assertThatThrownBy(() -> obsService.uploadObject(10L, evilFile, "/abs/path.txt"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);

        // Upload valid object
        byte[] content = "Huawei Cloud OBS round-trip payload 2026!".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile validFile = new MockMultipartFile("file", "report.txt", "text/plain", content);
        when(cloudObsObjectMapper.selectOne(any())).thenReturn(null);
        when(cloudObsObjectMapper.insert(any(CloudObsObject.class))).thenAnswer(inv -> {
            CloudObsObject obj = inv.getArgument(0);
            obj.setId(200L);
            return 1;
        });

        CloudObsObject storedObj = new CloudObsObject();
        storedObj.setId(200L);
        storedObj.setBucketId(10L);
        storedObj.setUserId(2L);
        storedObj.setObjectKey("docs/report.txt");
        storedObj.setSizeBytes((long) content.length);
        storedObj.setContentType("text/plain");
        when(cloudObsObjectMapper.selectList(any())).thenReturn(List.of(storedObj));

        ObsObjectVO uploaded = obsService.uploadObject(10L, validFile, "docs/report.txt");
        assertThat(uploaded.getId()).isEqualTo(200L);
        assertThat(uploaded.getObjectKey()).isEqualTo("docs/report.txt");
        assertThat(uploaded.getEtag()).isNotBlank();

        // List objects
        Page<CloudObsObject> objPage = new Page<>(1, 10);
        objPage.setRecords(List.of(storedObj));
        objPage.setTotal(1);
        when(cloudObsObjectMapper.selectPage(any(), any())).thenReturn(objPage);
        PageResult<ObsObjectVO> listRes = obsService.listObjects(10L, 1, 10, "docs");
        assertThat(listRes.getRecords()).hasSize(1);

        // Download object -> byte-for-byte match
        when(cloudObsObjectMapper.selectById(200L)).thenReturn(storedObj);
        ObsService.ObsDownloadPayload downloadPayload = obsService.downloadObject(10L, 200L);
        byte[] downloadedBytes = downloadPayload.resource().getInputStream().readAllBytes();
        assertThat(downloadedBytes).isEqualTo(content);
        assertThat(downloadPayload.filename()).isEqualTo("report.txt");

        // Delete object
        when(cloudObsObjectMapper.selectList(any())).thenReturn(List.of());
        obsService.deleteObject(10L, 200L);
        verify(cloudObsObjectMapper).deleteById(200L);
        assertThat(tempDir.resolve("student-demo-bucket/docs/report.txt")).doesNotExist();
    }

    private void setSession(Long userId, String username, String roleCode) {
        UserContextHolder.set(UserSession.builder()
                .userId(userId)
                .username(username)
                .roleCode(roleCode)
                .build());
    }
}
