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
public class KeyPairVO {

    private Long id;
    private Long userId;
    private String ownerUsername;
    private String name;
    private String cloudKeypairName;
    private String algorithm;
    private String publicKey;
    private String fingerprint;
    private Integer boundEcsCount;
    private LocalDateTime createdAt;
}
