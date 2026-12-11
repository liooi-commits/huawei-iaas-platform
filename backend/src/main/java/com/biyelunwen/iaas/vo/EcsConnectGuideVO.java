package com.biyelunwen.iaas.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EcsConnectGuideVO {

    private Long ecsId;
    private String instanceName;
    private String status;
    private String authType;
    private String keypairName;
    private String username;
    private String publicIp;
    private String privateIp;
    private Integer sshPort;
    private boolean ready;
    private String sshCommand;
    private List<CheckItem> checks;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CheckItem {
        private String code;
        private String label;
        private boolean passed;
        private String message;
        private String fixRoute;
    }
}
