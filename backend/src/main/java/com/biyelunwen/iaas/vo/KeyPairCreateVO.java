package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KeyPairCreateVO {

    private Long id;
    private Long userId;
    private String name;
    private String cloudKeypairName;
    private String algorithm;
    private String publicKey;
    private String fingerprint;
    private String privateKeyPem;
    private String downloadFilename;
    private LocalDateTime createdAt;
}
