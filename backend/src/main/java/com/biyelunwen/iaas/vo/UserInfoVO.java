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
public class UserInfoVO {

    private Long id;
    private String username;
    private String nickname;
    private String email;
    private String roleCode;
    private String roleName;
    private List<String> permissions;
    private QuotaUsageVO quota;
}
