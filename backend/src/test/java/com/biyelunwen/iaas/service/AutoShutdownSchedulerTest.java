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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AutoShutdownSchedulerTest {

    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private CloudEcsClient cloudEcsClient;
    @Mock
    private EcsCacheService ecsCacheService;
    @Mock
    private SysAuditLogMapper sysAuditLogMapper;

    private IaasProperties iaasProperties;
    private AutoShutdownScheduler scheduler;

    @BeforeEach
    void setUp() {
        iaasProperties = new IaasProperties();
        scheduler = new AutoShutdownScheduler(
                cloudEcsInstanceMapper,
                cloudEcsClient,
                ecsCacheService,
                sysAuditLogMapper,
                iaasProperties
        );
    }

    @Test
    void stopsMatchingRunningInstancesAndWritesAuditLog() {
        CloudEcsInstance target = new CloudEcsInstance();
        target.setId(10L);
        target.setUserId(2L);
        target.setCloudInstanceId("mock-ecs-10");
        target.setStatus("RUNNING");
        target.setAutoShutdownEnabled(1);
        target.setAutoShutdownHour(23);

        CloudEcsInstance disabled = new CloudEcsInstance();
        disabled.setId(11L);
        disabled.setUserId(2L);
        disabled.setCloudInstanceId("mock-ecs-11");
        disabled.setStatus("RUNNING");
        disabled.setAutoShutdownEnabled(0);
        disabled.setAutoShutdownHour(23);

        CloudEcsInstance alreadyStopped = new CloudEcsInstance();
        alreadyStopped.setId(12L);
        alreadyStopped.setUserId(2L);
        alreadyStopped.setCloudInstanceId("mock-ecs-12");
        alreadyStopped.setStatus("STOPPED");
        alreadyStopped.setAutoShutdownEnabled(1);
        alreadyStopped.setAutoShutdownHour(23);

        when(cloudEcsInstanceMapper.selectList(any())).thenReturn(List.of(target, disabled, alreadyStopped));

        int count = scheduler.runAutoShutdownForHour(23);

        assertThat(count).isEqualTo(1);
        assertThat(target.getStatus()).isEqualTo("STOPPED");
        verify(cloudEcsClient).stopInstance("mock-ecs-10");
        verify(cloudEcsClient, never()).stopInstance("mock-ecs-11");
        verify(cloudEcsClient, never()).stopInstance("mock-ecs-12");
        verify(ecsCacheService).evictAllEcsLists();

        ArgumentCaptor<SysAuditLog> auditCaptor = ArgumentCaptor.forClass(SysAuditLog.class);
        verify(sysAuditLogMapper).insert(auditCaptor.capture());
        SysAuditLog log = auditCaptor.getValue();
        assertThat(log.getModule()).isEqualTo("ECS");
        assertThat(log.getAction()).isEqualTo("AUTO_SHUTDOWN");
        assertThat(log.getStatus()).isEqualTo("SUCCESS");
        assertThat(log.getUserId()).isEqualTo(2L);
    }

    @Test
    void skipsExecutionWhenSchedulerDisabled() {
        iaasProperties.getScheduler().setAutoShutdownEnabled(false);

        scheduler.runAutoShutdownCheck();

        verifyNoInteractions(cloudEcsInstanceMapper, cloudEcsClient, sysAuditLogMapper);
    }
}
