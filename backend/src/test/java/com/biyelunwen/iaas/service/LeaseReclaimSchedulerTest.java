package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEcsClient;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LeaseReclaimSchedulerTest {

    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private CloudEcsClient cloudEcsClient;
    @Mock
    private EcsCacheService ecsCacheService;
    @Mock
    private SysAuditLogMapper sysAuditLogMapper;

    private IaasProperties iaasProperties;
    private LeaseReclaimScheduler scheduler;

    @BeforeEach
    void setUp() {
        iaasProperties = new IaasProperties();
        scheduler = new LeaseReclaimScheduler(
                cloudEcsInstanceMapper,
                cloudEcsClient,
                ecsCacheService,
                sysAuditLogMapper,
                iaasProperties
        );
    }

    @Test
    void reclaimsExpiredStopAndDeleteLeasesWhilePreservingFutureAndPermanent() {
        LocalDateTime now = LocalDateTime.now();

        CloudEcsInstance expiredStop = new CloudEcsInstance();
        expiredStop.setId(1L);
        expiredStop.setUserId(2L);
        expiredStop.setCloudInstanceId("mock-ecs-stop");
        expiredStop.setStatus("RUNNING");
        expiredStop.setLeaseExpireAt(now.minusMinutes(10));
        expiredStop.setLeaseAction("STOP");

        CloudEcsInstance expiredDelete = new CloudEcsInstance();
        expiredDelete.setId(2L);
        expiredDelete.setUserId(2L);
        expiredDelete.setCloudInstanceId("mock-ecs-del");
        expiredDelete.setStatus("STOPPED");
        expiredDelete.setLeaseExpireAt(now.minusMinutes(5));
        expiredDelete.setLeaseAction("DELETE");

        CloudEcsInstance futureLease = new CloudEcsInstance();
        futureLease.setId(3L);
        futureLease.setUserId(2L);
        futureLease.setCloudInstanceId("mock-ecs-future");
        futureLease.setStatus("RUNNING");
        futureLease.setLeaseExpireAt(now.plusHours(2));
        futureLease.setLeaseAction("STOP");

        CloudEcsInstance permanent = new CloudEcsInstance();
        permanent.setId(4L);
        permanent.setUserId(2L);
        permanent.setCloudInstanceId("mock-ecs-perm");
        permanent.setStatus("RUNNING");
        permanent.setLeaseExpireAt(null);

        when(cloudEcsInstanceMapper.selectList(any()))
                .thenReturn(List.of(expiredStop, expiredDelete, futureLease, permanent));

        int processed = scheduler.reclaimExpiredLeases(now);

        assertThat(processed).isEqualTo(2);
        assertThat(expiredStop.getStatus()).isEqualTo("STOPPED");
        assertThat(expiredStop.getLeaseExpireAt()).isNull();
        assertThat(expiredDelete.getStatus()).isEqualTo("DELETED");
        assertThat(expiredDelete.getLeaseExpireAt()).isNull();
        assertThat(futureLease.getStatus()).isEqualTo("RUNNING");
        assertThat(permanent.getStatus()).isEqualTo("RUNNING");

        verify(cloudEcsClient).stopInstance("mock-ecs-stop");
        verify(cloudEcsClient).deleteInstance("mock-ecs-del");
        verify(cloudEcsClient, never()).stopInstance("mock-ecs-future");
        verify(cloudEcsClient, never()).stopInstance("mock-ecs-perm");
        verify(ecsCacheService).evictAllEcsLists();

        ArgumentCaptor<SysAuditLog> auditCaptor = ArgumentCaptor.forClass(SysAuditLog.class);
        verify(sysAuditLogMapper, times(2)).insert(auditCaptor.capture());
        assertThat(auditCaptor.getAllValues())
                .extracting(SysAuditLog::getAction)
                .containsExactlyInAnyOrder("LEASE_EXPIRE_STOP", "LEASE_EXPIRE_DELETE");
    }

    @Test
    void skipsWhenLeaseReclaimDisabled() {
        iaasProperties.getScheduler().setLeaseReclaimEnabled(false);
        scheduler.runLeaseReclaimCheck();
        verifyNoInteractions(cloudEcsInstanceMapper);
    }
}
