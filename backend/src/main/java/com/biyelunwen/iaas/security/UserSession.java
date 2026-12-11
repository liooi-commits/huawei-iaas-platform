package com.biyelunwen.iaas.security;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserSession {

    private String jti;
    private Long userId;
    private String username;
    private String nickname;
    private String roleCode;
    @Builder.Default
    private List<String> permissions = Collections.emptyList();
}
