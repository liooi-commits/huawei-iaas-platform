package com.biyelunwen.iaas.util;

import com.biyelunwen.iaas.entity.CloudSecurityGroupRule;
import com.biyelunwen.iaas.vo.SecurityGroupRuleTemplateVO;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Set;

public final class SecurityGroupRiskUtils {

    private static final Set<Integer> HIGH_RISK_PORTS = Set.of(22, 3306, 6379, 3389, 5432, 27017);
    private static final Set<Integer> STANDARD_WEB_PORTS = Set.of(80, 443);

    public static final List<SecurityGroupRuleTemplateVO> RULE_TEMPLATES = List.of(
            new SecurityGroupRuleTemplateVO("ssh", "SSH 远程登录 (22)", "INGRESS", "TCP", "22", "0.0.0.0/0", "Linux SSH 远程管理端口", true),
            new SecurityGroupRuleTemplateVO("http", "HTTP Web (80)", "INGRESS", "TCP", "80", "0.0.0.0/0", "标准 HTTP 明文 Web 服务端口", false),
            new SecurityGroupRuleTemplateVO("https", "HTTPS 安全 Web (443)", "INGRESS", "TCP", "443", "0.0.0.0/0", "标准 HTTPS TLS 加密 Web 服务端口", false),
            new SecurityGroupRuleTemplateVO("mysql", "MySQL 数据库 (3306)", "INGRESS", "TCP", "3306", "10.0.0.0/8", "MySQL 数据库连接端口（建议仅内网网段放行）", true),
            new SecurityGroupRuleTemplateVO("redis", "Redis 缓存 (6379)", "INGRESS", "TCP", "6379", "10.0.0.0/8", "Redis 内存数据库端口（禁止对公网开放）", true),
            new SecurityGroupRuleTemplateVO("rdp", "Windows RDP (3389)", "INGRESS", "TCP", "3389", "0.0.0.0/0", "Windows 远程桌面管理端口", true),
            new SecurityGroupRuleTemplateVO("icmp", "ICMP Ping 探测", "INGRESS", "ICMP", "ALL", "0.0.0.0/0", "允许网络连通性 Ping 测试", false)
    );

    private SecurityGroupRiskUtils() {
    }

    public record RiskAssessment(String riskLevel, String riskMessage) {
    }

    public static RiskAssessment evaluateRule(CloudSecurityGroupRule rule) {
        if (rule == null) {
            return new RiskAssessment("LOW", "规则风险可控");
        }
        String direction = rule.getDirection() != null ? rule.getDirection().trim().toUpperCase() : "INGRESS";
        String action = rule.getAction() != null ? rule.getAction().trim().toLowerCase() : "allow";
        String cidr = rule.getRemoteIpPrefix() != null ? rule.getRemoteIpPrefix().trim() : "";
        String protocol = rule.getProtocol() != null ? rule.getProtocol().trim().toUpperCase() : "TCP";
        String portRange = rule.getPortRange() != null ? rule.getPortRange().trim().toUpperCase() : "ALL";

        boolean openWorld = "0.0.0.0/0".equals(cidr) || "::/0".equals(cidr);
        if (!"INGRESS".equals(direction) || !"allow".equals(action) || !openWorld) {
            return new RiskAssessment("LOW", "来源 CIDR 已收敛或非入方向放行规则，风险可控");
        }

        if ("ANY".equals(protocol) || "ALL".equals(portRange) || "*".equals(portRange)) {
            if ("ICMP".equals(protocol)) {
                return new RiskAssessment("LOW", "公网放行 ICMP 探测流量，风险较低");
            }
            return new RiskAssessment("HIGH",
                    "高危：对全公网 0.0.0.0/0 放行全部端口/协议（" + protocol + "/" + portRange + "），建议限制源网段 CIDR");
        }

        if ("ICMP".equals(protocol)) {
            return new RiskAssessment("LOW", "公网放行 ICMP 探测流量，风险较低");
        }

        if (coversAnyPort(portRange, HIGH_RISK_PORTS)) {
            return new RiskAssessment("HIGH",
                    "高危：高敏感管理/数据库端口（" + portRange + "）对公网 0.0.0.0/0 开放，建议仅允许特定管理 IP");
        }

        if (isOnlyStandardWebPorts(portRange)) {
            return new RiskAssessment("LOW",
                    "低危：标准 Web 服务端口（" + portRange + "）对公网开放");
        }

        return new RiskAssessment("MEDIUM",
                "中危：端口（" + portRange + "）对全公网 0.0.0.0/0 开放，建议按实际需要收敛源网段 CIDR");
    }

    private static boolean coversAnyPort(String portRange, Set<Integer> targets) {
        if (!StringUtils.hasText(portRange)) {
            return true;
        }
        String trimmed = portRange.trim().toUpperCase();
        if ("ALL".equals(trimmed) || "*".equals(trimmed)) {
            return true;
        }
        for (String token : trimmed.split(",")) {
            String part = token.trim();
            if (part.isEmpty()) {
                continue;
            }
            if (part.contains("-")) {
                String[] bounds = part.split("-", 2);
                try {
                    int start = Integer.parseInt(bounds[0].trim());
                    int end = Integer.parseInt(bounds[1].trim());
                    for (int target : targets) {
                        if (start <= target && target <= end) {
                            return true;
                        }
                    }
                } catch (NumberFormatException ignored) {
                    // Ignore invalid token
                }
            } else {
                try {
                    int p = Integer.parseInt(part);
                    if (targets.contains(p)) {
                        return true;
                    }
                } catch (NumberFormatException ignored) {
                    // Ignore invalid token
                }
            }
        }
        return false;
    }

    private static boolean isOnlyStandardWebPorts(String portRange) {
        if (!StringUtils.hasText(portRange)) {
            return false;
        }
        String[] tokens = portRange.trim().split(",");
        boolean hasAny = false;
        for (String token : tokens) {
            String part = token.trim();
            if (part.isEmpty() || part.contains("-")) {
                return false;
            }
            try {
                int p = Integer.parseInt(part);
                if (!STANDARD_WEB_PORTS.contains(p)) {
                    return false;
                }
                hasAny = true;
            } catch (NumberFormatException ex) {
                return false;
            }
        }
        return hasAny;
    }
}
