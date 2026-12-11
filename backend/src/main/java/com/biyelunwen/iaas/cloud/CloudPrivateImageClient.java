package com.biyelunwen.iaas.cloud;

public interface CloudPrivateImageClient {

    String providerMode();

    String createImageFromEcs(String cloudServerId, String name, String description);

    void deletePrivateImage(String cloudImageId);
}
