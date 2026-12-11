package com.biyelunwen.iaas.util;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

public final class UserDataTemplateCatalog {

    public static final int MAX_USER_DATA_CHARS = 16384;

    public record UserDataTemplate(
            String id,
            String name,
            String description,
            String script
    ) {
    }

    public static final List<UserDataTemplate> TEMPLATES = List.of(
            new UserDataTemplate(
                    "docker",
                    "Docker 容器环境初始化",
                    "自动安装 Docker Engine 并配置开机自启",
                    """
                    #!/bin/bash
                    set -e
                    if command -v apt-get >/dev/null 2>&1; then
                      apt-get update -y && apt-get install -y docker.io
                    elif command -v yum >/dev/null 2>&1; then
                      yum install -y docker
                    fi
                    systemctl enable docker && systemctl start docker
                    """
            ),
            new UserDataTemplate(
                    "nginx-demo",
                    "Nginx Web 实训示例页",
                    "自动安装 Nginx 并部署实训欢迎首页（80 端口）",
                    """
                    #!/bin/bash
                    set -e
                    if command -v apt-get >/dev/null 2>&1; then
                      apt-get update -y && apt-get install -y nginx
                    elif command -v yum >/dev/null 2>&1; then
                      yum install -y nginx
                    fi
                    cat <<'EOF' >/var/www/html/index.html
                    <h1>Huawei Cloud IaaS Lab Node Ready</h1>
                    EOF
                    systemctl enable nginx && systemctl start nginx
                    """
            ),
            new UserDataTemplate(
                    "python-lab",
                    "Python3 实验工作区",
                    "安装 Python3 / pip / venv 并创建 /opt/python-lab",
                    """
                    #!/bin/bash
                    set -e
                    if command -v apt-get >/dev/null 2>&1; then
                      apt-get update -y && apt-get install -y python3 python3-pip python3-venv
                    elif command -v yum >/dev/null 2>&1; then
                      yum install -y python3 python3-pip
                    fi
                    mkdir -p /opt/python-lab
                    """
            ),
            new UserDataTemplate(
                    "java17-lab",
                    "JDK 17 & Maven 实验环境",
                    "安装 OpenJDK 17 与 Maven 构建工具并创建 /opt/java-lab",
                    """
                    #!/bin/bash
                    set -e
                    if command -v apt-get >/dev/null 2>&1; then
                      apt-get update -y && apt-get install -y openjdk-17-jdk maven
                    elif command -v yum >/dev/null 2>&1; then
                      yum install -y java-17-openjdk-devel maven
                    fi
                    mkdir -p /opt/java-lab
                    """
            )
    );

    private UserDataTemplateCatalog() {
    }

    public static Optional<UserDataTemplate> findById(String templateId) {
        if (!StringUtils.hasText(templateId)) {
            return Optional.empty();
        }
        String target = templateId.trim();
        return TEMPLATES.stream()
                .filter(t -> t.id().equalsIgnoreCase(target))
                .findFirst();
    }

    public static String resolveUserData(String userData, String templateId) {
        if (StringUtils.hasText(userData)) {
            if (userData.length() > MAX_USER_DATA_CHARS) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "Cloud-Init userData 长度不能超过 " + MAX_USER_DATA_CHARS + " 个字符");
            }
            return userData;
        }
        if (StringUtils.hasText(templateId)) {
            UserDataTemplate tpl = findById(templateId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST,
                            "不支持的 Cloud-Init 模板: " + templateId));
            return tpl.script();
        }
        return null;
    }

    public static String toBase64(String script) {
        if (!StringUtils.hasText(script)) {
            return null;
        }
        return Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_8));
    }
}
