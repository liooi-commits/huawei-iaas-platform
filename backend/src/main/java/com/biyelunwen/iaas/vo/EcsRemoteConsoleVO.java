package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EcsRemoteConsoleVO {
    private Long ecsId;
    private String instanceName;
    private String cloudInstanceId;
    private String url;
    private String protocol;
    private String type;
    private String cloudMode;
    private String interactiveNotice;
    private String expiresHint;
}
