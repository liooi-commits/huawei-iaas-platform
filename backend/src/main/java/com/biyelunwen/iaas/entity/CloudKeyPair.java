package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_keypair")
public class CloudKeyPair {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String name;
    private String cloudKeypairName;
    private String algorithm;
    private String publicKey;
    private String fingerprint;
    private LocalDateTime createdAt;
}
