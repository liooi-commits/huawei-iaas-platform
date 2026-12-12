package com.biyelunwen.iaas.config;

import com.biyelunwen.iaas.cloud.MockCloudObsClient;
import com.biyelunwen.iaas.security.JwtProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class StartupSecurityValidatorTest {

    @Test
    void huaweicloudModeRejectsMissingOrSameObsPresignSecretWithoutLeakingSecrets() {
        CloudProperties cloudProps = new CloudProperties();
        cloudProps.setMode("huaweicloud");

        String strongJwt = "StrongJwtSecretValueForTestOnly_987654321";
        JwtProperties jwtProps = new JwtProperties();
        jwtProps.setSecret(strongJwt);

        ObsPresignProperties obsProps = new ObsPresignProperties();
        obsProps.setSecret("");

        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.password", "StrongDbPass_2026!");

        StartupSecurityValidator missingObsValidator =
                new StartupSecurityValidator(cloudProps, jwtProps, obsProps, env);

        assertThatThrownBy(missingObsValidator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OBS_PRESIGN_SECRET")
                .hasMessageNotContaining(strongJwt)
                .hasMessageNotContaining("StrongDbPass_2026!");

        // 若 OBS_PRESIGN_SECRET 与 JWT_SECRET 相同，同样拒绝启动且不泄露密钥值
        obsProps.setSecret(strongJwt);
        assertThatThrownBy(missingObsValidator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OBS_PRESIGN_SECRET")
                .hasMessageContaining("JWT_SECRET")
                .hasMessageNotContaining(strongJwt);
    }

    @Test
    void huaweicloudModeRejectsDefaultJwtSecretAndDefaultMysqlPasswordWithoutLeakingValues() {
        CloudProperties cloudProps = new CloudProperties();
        cloudProps.setMode("huaweicloud");

        JwtProperties jwtProps = new JwtProperties();
        jwtProps.setSecret("replace-with-at-least-32-chars-random-secret-key-2026");

        ObsPresignProperties obsProps = new ObsPresignProperties();
        obsProps.setSecret("IndependentObsPresignSecret_2026_XYZ");

        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.password", "iaas_password_change_me");

        StartupSecurityValidator validator =
                new StartupSecurityValidator(cloudProps, jwtProps, obsProps, env);

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET")
                .hasMessageContaining("MYSQL_PASSWORD")
                .hasMessageNotContaining("replace-with-at-least-32-chars-random-secret-key-2026")
                .hasMessageNotContaining("iaas_password_change_me")
                .hasMessageNotContaining("IndependentObsPresignSecret_2026_XYZ");
    }

    @Test
    void huaweicloudModePassesWithIndependentStrongCredentials() {
        CloudProperties cloudProps = new CloudProperties();
        cloudProps.setMode("huaweicloud");

        JwtProperties jwtProps = new JwtProperties();
        jwtProps.setSecret("ProdJwtSecret_AtLeast32CharsLong_2026!");

        ObsPresignProperties obsProps = new ObsPresignProperties();
        obsProps.setSecret("ProdObsPresignSecret_Independent_2026!");

        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.password", "ProdMysqlStrongPass_2026!");

        StartupSecurityValidator validator =
                new StartupSecurityValidator(cloudProps, jwtProps, obsProps, env);

        assertThatCode(validator::afterPropertiesSet).doesNotThrowAnyException();
    }

    @Test
    void mockModeAllowsDefaultCredentialsWithProminentChineseWarning(CapturedOutput output) {
        CloudProperties cloudProps = new CloudProperties();
        cloudProps.setMode("mock");

        JwtProperties jwtProps = new JwtProperties();
        ObsPresignProperties obsProps = new ObsPresignProperties();
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.password", "iaas_password_change_me");

        new MockCloudObsClient(cloudProps, obsProps);
        StartupSecurityValidator validator =
                new StartupSecurityValidator(cloudProps, jwtProps, obsProps, env);

        assertThatCode(validator::afterPropertiesSet).doesNotThrowAnyException();
        assertThat(output.getOut())
                .contains("临时预签名密钥")
                .contains("演示凭据")
                .contains("JWT_SECRET")
                .contains("MYSQL_PASSWORD")
                .doesNotContain("iaas_password_change_me")
                .doesNotContain("replace-with-at-least-32-chars-random-secret-key-2026");
    }
}
