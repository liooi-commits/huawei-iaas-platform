package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockCloudKeyPairClient implements CloudKeyPairClient {

    private final Map<String, String> registeredKeys = new ConcurrentHashMap<>();

    @Override
    public void registerPublicKey(String cloudKeypairName, String publicKey) {
        if (cloudKeypairName != null && cloudKeypairName.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud KeyPair API error");
        }
        registeredKeys.put(cloudKeypairName, publicKey);
    }

    @Override
    public void deleteKeyPair(String cloudKeypairName) {
        if (cloudKeypairName != null && cloudKeypairName.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud KeyPair delete error");
        }
        if (cloudKeypairName != null) {
            registeredKeys.remove(cloudKeypairName);
        }
    }

    @Override
    public java.util.List<CloudKeyPairSnapshot> listCloudKeyPairs() {
        return java.util.List.of(
                new CloudKeyPairSnapshot(
                        "cloud-existing-key",
                        "RSA",
                        "ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQDMockExistingKey2026 admin@huaweicloud",
                        "SHA256:mock-existing-key-2026"
                )
        );
    }
}
