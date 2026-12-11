package com.biyelunwen.iaas.security;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "jwt")
public class JwtProperties {

    private String secret = "replace-with-at-least-32-chars-random-secret-key-2026";
    private long expirationSeconds = 7200L;
}
