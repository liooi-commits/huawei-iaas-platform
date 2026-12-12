package com.biyelunwen.iaas.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "obs.presign")
public class ObsPresignProperties {

    /**
     * 独立的 OBS 预签名密钥（严禁回退到 JWT 密钥，严禁设置公开默认值）
     */
    private String secret = "";
}
