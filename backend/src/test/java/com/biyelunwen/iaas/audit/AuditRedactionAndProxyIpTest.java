package com.biyelunwen.iaas.audit;

import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AuditRedactionAndProxyIpTest {

    @Mock
    private SysAuditLogMapper sysAuditLogMapper;

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shortAndLongUserDataAreBothRedactedWithLengthAndHash() {
        AuditLogAspect aspect = new AuditLogAspect(sysAuditLogMapper, new ObjectMapper());

        String shortUserData = "#!/bin/bash\necho root:SecretPass! | chpasswd";
        String longUserData = "#!/bin/bash\n" + "echo sensitive-bootstrap-token-xyz\n".repeat(10);

        String sanitized = aspect.sanitizeArgs(new Object[]{
                new DummyEcsPayload("ecs-01", shortUserData, longUserData)
        });

        assertThat(sanitized)
                .doesNotContain("SecretPass!")
                .doesNotContain("chpasswd")
                .doesNotContain("sensitive-bootstrap-token-xyz")
                .contains("length=" + shortUserData.length())
                .contains("length=" + longUserData.length())
                .contains("sha256=");
    }

    @Test
    void untrustedProxyHeadersAreIgnoredByDefaultAndRemoteAddrIsRecorded() {
        AuditLogAspect aspect = new AuditLogAspect(sysAuditLogMapper, new ObjectMapper());
        AspectJProxyFactory factory = new AspectJProxyFactory(new DummyController());
        factory.addAspect(aspect);
        DummyController proxy = factory.getProxy();

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/ecs");
        request.setRemoteAddr("10.0.0.9");
        request.addHeader("X-Forwarded-For", "1.2.3.4, 5.6.7.8");
        request.addHeader("X-Real-IP", "9.9.9.9");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        proxy.create();

        ArgumentCaptor<SysAuditLog> captor = ArgumentCaptor.forClass(SysAuditLog.class);
        verify(sysAuditLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getClientIp()).isEqualTo("10.0.0.9");
    }

    @Test
    void trustedProxyHeadersAreRespectedOnlyWhenExplicitlyEnabled() {
        IaasProperties props = new IaasProperties();
        props.getSecurity().setTrustProxyHeaders(true);

        AuditLogAspect aspect = new AuditLogAspect(sysAuditLogMapper, new ObjectMapper(), props);
        AspectJProxyFactory factory = new AspectJProxyFactory(new DummyController());
        factory.addAspect(aspect);
        DummyController proxy = factory.getProxy();

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/ecs");
        request.setRemoteAddr("10.0.0.9");
        request.addHeader("X-Forwarded-For", "203.0.113.10, 10.0.0.9");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        proxy.create();

        ArgumentCaptor<SysAuditLog> captor = ArgumentCaptor.forClass(SysAuditLog.class);
        verify(sysAuditLogMapper).insert(captor.capture());
        assertThat(captor.getValue().getClientIp()).isEqualTo("203.0.113.10");
    }

    record DummyEcsPayload(String instanceName, String userData, String user_data) {
    }

    static class DummyController {
        @AuditLog(module = "ECS", action = "CREATE")
        public String create() {
            return "ok";
        }
    }
}
