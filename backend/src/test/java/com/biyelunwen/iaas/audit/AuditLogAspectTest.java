package com.biyelunwen.iaas.audit;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AuditLogAspectTest {

    @Mock
    private SysAuditLogMapper sysAuditLogMapper;

    private DummyService proxy;

    @BeforeEach
    void setUp() {
        AuditLogAspect aspect = new AuditLogAspect(sysAuditLogMapper, new ObjectMapper());
        AspectJProxyFactory factory = new AspectJProxyFactory(new DummyService());
        factory.addAspect(aspect);
        proxy = factory.getProxy();

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/users");
        request.setRemoteAddr("127.0.0.1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        UserContextHolder.set(UserSession.builder()
                .userId(1L)
                .username("admin")
                .roleCode("ADMIN")
                .build());
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void recordsAuditLogAndMasksSensitiveFields() {
        DummyPayload payload = new DummyPayload("student02", "SuperSecret123", "my-sk-value", "my-ak-value", "task-001");

        String res = proxy.performAction(payload);
        assertThat(res).isEqualTo("ok");

        ArgumentCaptor<SysAuditLog> captor = ArgumentCaptor.forClass(SysAuditLog.class);
        verify(sysAuditLogMapper).insert(captor.capture());

        SysAuditLog log = captor.getValue();
        assertThat(log.getUserId()).isEqualTo(1L);
        assertThat(log.getUsername()).isEqualTo("admin");
        assertThat(log.getModule()).isEqualTo("USER");
        assertThat(log.getAction()).isEqualTo("CREATE_USER");
        assertThat(log.getStatus()).isEqualTo("SUCCESS");
        assertThat(log.getRequestMethod()).isEqualTo("POST");
        assertThat(log.getRequestUri()).isEqualTo("/api/v1/users");
        assertThat(log.getRequestParams())
                .contains("\"username\":\"student02\"")
                .contains("\"taskNo\":\"task-001\"")
                .contains("\"password\":\"***\"")
                .contains("\"sk\":\"***\"")
                .contains("\"ak\":\"***\"")
                .doesNotContain("SuperSecret123")
                .doesNotContain("my-sk-value")
                .doesNotContain("my-ak-value");
    }

    @Test
    void recordsFailureAndDoesNotCrashWhenAuditInsertFails() {
        doThrow(new RuntimeException("DB down")).when(sysAuditLogMapper).insert(any(SysAuditLog.class));

        assertThatThrownBy(() -> proxy.failingAction())
                .isInstanceOf(BusinessException.class);

        ArgumentCaptor<SysAuditLog> captor = ArgumentCaptor.forClass(SysAuditLog.class);
        verify(sysAuditLogMapper).insert(captor.capture());
        SysAuditLog log = captor.getValue();
        assertThat(log.getStatus()).isEqualTo("FAIL");
        assertThat(log.getResponseCode()).isEqualTo(403);
        assertThat(log.getErrorMsg()).contains("无权限");
    }

    static class DummyService {

        @AuditLog(module = "USER", action = "CREATE_USER")
        public String performAction(DummyPayload payload) {
            return "ok";
        }

        @AuditLog(module = "QUOTA", action = "UPDATE_QUOTA")
        public void failingAction() {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权限执行此操作");
        }
    }

    record DummyPayload(String username, String password, String sk, String ak, String taskNo) {
    }
}
