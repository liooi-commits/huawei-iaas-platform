package com.biyelunwen.iaas.cloud;

import java.util.List;

public interface CloudIamClient {

    record CloudProjectInfo(
            String projectId,
            String name,
            String domainId,
            boolean enabled
    ) {
    }

    List<CloudProjectInfo> listProjects();

    String probeConnectivity();
}
