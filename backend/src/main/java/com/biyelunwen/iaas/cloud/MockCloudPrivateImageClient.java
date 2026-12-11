package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "mock", matchIfMissing = true)
public class MockCloudPrivateImageClient implements CloudPrivateImageClient {

    @Override
    public String providerMode() {
        return "mock";
    }

    @Override
    public String createImageFromEcs(String cloudServerId, String name, String description) {
        if ((cloudServerId != null && cloudServerId.contains("fail-cloud"))
                || (name != null && name.contains("fail-cloud"))) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud IMS create image error");
        }
        return "mock-img-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    @Override
    public void deletePrivateImage(String cloudImageId) {
        if (cloudImageId != null && cloudImageId.contains("fail-cloud")) {
            throw new BusinessException(ErrorCode.CLOUD_API_ERROR, "Simulated Huawei Cloud IMS delete image error");
        }
    }
}
