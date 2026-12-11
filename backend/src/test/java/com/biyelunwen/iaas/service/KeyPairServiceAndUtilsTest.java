package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.audit.AuditLogAspect;
import com.biyelunwen.iaas.cloud.MockCloudKeyPairClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.dto.KeyPairCreateRequest;
import com.biyelunwen.iaas.dto.KeyPairImportRequest;
import com.biyelunwen.iaas.entity.CloudKeyPair;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudKeyPairMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.SshKeyPairUtils;
import com.biyelunwen.iaas.vo.KeyPairCreateVO;
import com.biyelunwen.iaas.vo.KeyPairVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KeyPairServiceAndUtilsTest {

    @Mock
    private CloudKeyPairMapper cloudKeyPairMapper;
    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private com.biyelunwen.iaas.mapper.SysAuditLogMapper sysAuditLogMapper;

    private MockCloudKeyPairClient mockCloudKeyPairClient;
    private KeyPairService keyPairService;

    @BeforeEach
    void setUp() {
        mockCloudKeyPairClient = new MockCloudKeyPairClient();
        keyPairService = new KeyPairService(
                cloudKeyPairMapper,
                cloudEcsInstanceMapper,
                sysUserMapper,
                mockCloudKeyPairClient
        );
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void generateRsa2048ProducesValidOpenSshPublicKeyPemAndSha256Fingerprint() {
        SshKeyPairUtils.GeneratedKeyPair generated = SshKeyPairUtils.generateRsa2048("student01@iaas-lab");

        assertThat(generated.algorithm()).isEqualTo("RSA");
        assertThat(generated.publicKey()).startsWith("ssh-rsa ");
        assertThat(generated.publicKey()).endsWith(" student01@iaas-lab");
        assertThat(generated.fingerprint()).startsWith("SHA256:");
        assertThat(generated.privateKeyPem())
                .startsWith("-----BEGIN PRIVATE KEY-----")
                .contains("-----END PRIVATE KEY-----");

        SshKeyPairUtils.ParsedPublicKey reparsed = SshKeyPairUtils.parseAndValidatePublicKey(generated.publicKey());
        assertThat(reparsed.fingerprint()).isEqualTo(generated.fingerprint());
        assertThat(reparsed.algorithm()).isEqualTo("RSA");
    }

    @Test
    void createKeyPairPersistsPublicKeyOnlyAndReturnsOneTimePrivateKey() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        when(cloudKeyPairMapper.selectCount(any())).thenReturn(0L);
        when(cloudKeyPairMapper.insert(any(CloudKeyPair.class))).thenAnswer(inv -> {
            CloudKeyPair entity = inv.getArgument(0);
            entity.setId(15L);
            return 1;
        });

        KeyPairCreateRequest req = new KeyPairCreateRequest();
        req.setName("lab-key-01");
        KeyPairCreateVO created = keyPairService.createKeyPair(req);

        assertThat(created.getId()).isEqualTo(15L);
        assertThat(created.getDownloadFilename()).isEqualTo("lab-key-01.pem");
        assertThat(created.getPrivateKeyPem()).contains("BEGIN PRIVATE KEY");
        assertThat(created.getPublicKey()).startsWith("ssh-rsa ");
        assertThat(created.getFingerprint()).startsWith("SHA256:");

        ArgumentCaptor<CloudKeyPair> captor = ArgumentCaptor.forClass(CloudKeyPair.class);
        verify(cloudKeyPairMapper).insert(captor.capture());
        CloudKeyPair persisted = captor.getValue();
        assertThat(persisted.getPublicKey()).isEqualTo(created.getPublicKey());
        assertThat(persisted.getFingerprint()).isEqualTo(created.getFingerprint());
        assertThat(CloudKeyPair.class.getDeclaredFields())
                .noneMatch(f -> f.getName().toLowerCase().contains("privatekey"));
    }

    @Test
    void importMalformedPublicKeyThrows400AndDuplicateNameThrows409() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
        when(cloudKeyPairMapper.selectCount(any())).thenReturn(0L);

        KeyPairImportRequest badReq = new KeyPairImportRequest();
        badReq.setName("bad-key");
        badReq.setPublicKey("ssh-rsa not-valid-base64!!!");

        assertThatThrownBy(() -> keyPairService.importKeyPair(badReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        when(cloudKeyPairMapper.selectCount(any())).thenReturn(1L);
        KeyPairCreateRequest dupReq = new KeyPairCreateRequest();
        dupReq.setName("existing-key");

        assertThatThrownBy(() -> keyPairService.createKeyPair(dupReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.CONFLICT.getCode());
    }

    @Test
    void crossUserDeleteKeyPairThrows403() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        CloudKeyPair adminKey = new CloudKeyPair();
        adminKey.setId(99L);
        adminKey.setUserId(1L);
        adminKey.setName("admin-key");
        adminKey.setCloudKeypairName("iaas-u1-admin-key");
        when(cloudKeyPairMapper.selectById(99L)).thenReturn(adminKey);

        assertThatThrownBy(() -> keyPairService.deleteKeyPair(99L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());
    }

    @Test
    void importValidPublicKeySucceedsAndAuditAspectMasksPrivateAndPublicKeys() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());
        SshKeyPairUtils.GeneratedKeyPair generated = SshKeyPairUtils.generateRsa2048("laptop");

        when(cloudKeyPairMapper.selectCount(any())).thenReturn(0L);
        when(cloudKeyPairMapper.insert(any(CloudKeyPair.class))).thenAnswer(inv -> {
            CloudKeyPair entity = inv.getArgument(0);
            entity.setId(20L);
            return 1;
        });

        KeyPairImportRequest req = new KeyPairImportRequest();
        req.setName("imported-rsa");
        req.setPublicKey(generated.publicKey());
        KeyPairVO imported = keyPairService.importKeyPair(req);

        assertThat(imported.getId()).isEqualTo(20L);
        assertThat(imported.getFingerprint()).isEqualTo(generated.fingerprint());

        AuditLogAspect aspect = new AuditLogAspect(sysAuditLogMapper, new ObjectMapper());
        String sanitized = aspect.sanitizeArgs(new Object[]{Map.of(
                "name", "demo",
                "publicKey", generated.publicKey(),
                "privateKeyPem", generated.privateKeyPem(),
                "privateKey", "secret-pem"
        )});
        assertThat(sanitized)
                .contains("\"publicKey\":\"***\"")
                .contains("\"privateKeyPem\":\"***\"")
                .contains("\"privateKey\":\"***\"")
                .doesNotContain("BEGIN PRIVATE KEY");
    }
}
