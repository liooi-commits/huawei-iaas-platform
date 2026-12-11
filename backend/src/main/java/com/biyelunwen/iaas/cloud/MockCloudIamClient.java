package com.biyelunwen.iaas.cloud;

import com.biyelunwen.iaas.config.CloudProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(prefix = "cloud", name = "mode", havingValue = "mock", matchIfMissing = true)
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class MockCloudIamClient implements CloudIamClient {

    private final CloudProperties cloudProperties;

    public MockCloudIamClient() {
        this(new CloudProperties());
    }

    @Override
    public List<CloudProjectInfo> listProjects() {
        Map<String, CloudProjectInfo> byRegion = new LinkedHashMap<>();
        byRegion.put("cn-north-4", new CloudProjectInfo("mock-project-cn-north-4", "cn-north-4", "mock-domain-01", true));
        byRegion.put("cn-east-3", new CloudProjectInfo("mock-project-cn-east-3", "cn-east-3", "mock-domain-01", true));
        byRegion.put("cn-south-1", new CloudProjectInfo("mock-project-cn-south-1", "cn-south-1", "mock-domain-01", true));
        byRegion.put("ap-southeast-3", new CloudProjectInfo("mock-project-ap-southeast-3", "ap-southeast-3", "mock-domain-01", true));

        String configuredRegion = cloudProperties != null && cloudProperties.getHuaweicloud() != null
                ? cloudProperties.getHuaweicloud().getRegion()
                : null;
        if (StringUtils.hasText(configuredRegion)) {
            String trimmed = configuredRegion.trim();
            byRegion.putIfAbsent(trimmed, new CloudProjectInfo(
                    "mock-project-" + trimmed, trimmed, "mock-domain-01", true));
        }
        return new ArrayList<>(byRegion.values());
    }

    @Override
    public String probeConnectivity() {
        List<CloudProjectInfo> projects = listProjects();
        return "Mock IAM 身份与项目 API 连通正常（已发现 " + projects.size() + " 个启用项目）";
    }
}
