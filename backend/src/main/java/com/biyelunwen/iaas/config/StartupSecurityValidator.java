package com.biyelunwen.iaas.config;

import com.biyelunwen.iaas.security.JwtProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 启动期安全凭据校验器：
 * <ul>
 *   <li>huaweicloud 模式：强制要求独立的 OBS_PRESIGN_SECRET、非默认 JWT_SECRET 与非默认数据库密码，否则拒绝启动。</li>
 *   <li>mock 模式：保留开箱即用演示能力，但若仍使用公开默认凭据则打印醒目中文警告。</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StartupSecurityValidator implements InitializingBean {

    public static final Set<String> KNOWN_PUBLIC_DEFAULTS = Set.of(
            "replace-with-at-least-32-chars-random-secret-key-2026",
            "iaas_password_change_me",
            "root_password_change_me",
            "mock-obs-presign-secret-key-2026-iaas"
    );

    private final CloudProperties cloudProperties;
    private final JwtProperties jwtProperties;
    private final ObsPresignProperties obsPresignProperties;
    private final Environment environment;

    @Override
    public void afterPropertiesSet() {
        String mode = (cloudProperties != null && StringUtils.hasText(cloudProperties.getMode()))
                ? cloudProperties.getMode().trim()
                : "mock";

        String jwtSecret = jwtProperties != null ? jwtProperties.getSecret() : "";
        String obsSecret = obsPresignProperties != null ? obsPresignProperties.getSecret() : "";
        String mysqlPassword = environment != null
                ? environment.getProperty("spring.datasource.password", "")
                : "";

        if ("huaweicloud".equalsIgnoreCase(mode)) {
            List<String> errors = new ArrayList<>();
            if (isBlankOrPlaceholder(obsSecret)) {
                errors.add("缺少有效的 OBS_PRESIGN_SECRET（obs.presign.secret 不能为空或占位值）");
            } else if (StringUtils.hasText(jwtSecret) && obsSecret.trim().equals(jwtSecret.trim())) {
                errors.add("OBS_PRESIGN_SECRET 禁止与 JWT_SECRET 相同，必须配置独立密钥");
            }

            if (isBlankOrPlaceholder(jwtSecret)) {
                errors.add("JWT_SECRET（jwt.secret）仍为空、公开默认值或占位值，请替换为随机高强度密钥");
            }

            if (isBlankOrPlaceholder(mysqlPassword)) {
                errors.add("MYSQL_PASSWORD（spring.datasource.password）仍为空、公开默认值或占位值，请修改为强密码");
            }

            if (!errors.isEmpty()) {
                String message = "huaweicloud 模式安全校验失败，拒绝启动：" + String.join("；", errors);
                log.error(message);
                throw new IllegalStateException(message);
            }
            return;
        }

        List<String> defaultKeys = new ArrayList<>();
        if (isBlankOrPlaceholder(jwtSecret)) {
            defaultKeys.add("JWT_SECRET");
        }
        if (isBlankOrPlaceholder(mysqlPassword)) {
            defaultKeys.add("MYSQL_PASSWORD");
        }
        if (!defaultKeys.isEmpty()) {
            log.warn("【安全警告】当前处于 mock 演示模式，检测到仍在使用公开默认/占位演示凭据：{}。仅限本地开发与演示使用，切勿直接用于生产或公网环境！",
                    String.join(", ", defaultKeys));
        }
    }

    public static boolean isBlankOrPlaceholder(String value) {
        if (!StringUtils.hasText(value)) {
            return true;
        }
        String trimmed = value.trim();
        if (KNOWN_PUBLIC_DEFAULTS.contains(trimmed)) {
            return true;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        return lower.startsWith("replace-with")
                || lower.startsWith("your-")
                || lower.contains("change_me")
                || lower.contains("change-me")
                || lower.contains("changeme")
                || lower.contains("placeholder")
                || (lower.startsWith("<") && lower.endsWith(">"));
    }
}
