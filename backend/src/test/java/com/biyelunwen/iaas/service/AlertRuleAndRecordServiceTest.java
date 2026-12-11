package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudCesClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.config.IaasProperties;
import com.biyelunwen.iaas.dto.AlertRuleCreateRequest;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.MonitorAlertRecord;
import com.biyelunwen.iaas.entity.MonitorAlertRule;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRecordMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRuleMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.AlertEvaluateResultVO;
import com.biyelunwen.iaas.vo.AlertRuleVO;
import com.biyelunwen.iaas.vo.UnreadAlertCountVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AlertRuleAndRecordServiceTest {

    @Mock
    private MonitorAlertRuleMapper monitorAlertRuleMapper;
    @Mock
    private MonitorAlertRecordMapper monitorAlertRecordMapper;
    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private CloudCesClient cloudCesClient;

    private IaasProperties iaasProperties;
    private AlertRuleService alertRuleService;
    private AlertEvaluationService alertEvaluationService;
    private AlertEvaluationScheduler alertEvaluationScheduler;
    private AlertRecordService alertRecordService;

    @BeforeEach
    void setUp() {
        iaasProperties = new IaasProperties();
        alertRuleService = new AlertRuleService(monitorAlertRuleMapper, cloudEcsInstanceMapper, sysUserMapper);
        alertEvaluationService = new AlertEvaluationService(
                monitorAlertRuleMapper,
                monitorAlertRecordMapper,
                cloudEcsInstanceMapper,
                cloudCesClient,
                iaasProperties
        );
        alertEvaluationScheduler = new AlertEvaluationScheduler(alertEvaluationService, iaasProperties);
        alertRecordService = new AlertRecordService(
                monitorAlertRecordMapper,
                monitorAlertRuleMapper,
                cloudEcsInstanceMapper,
                sysUserMapper
        );
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void createRuleValidatesMetricAndOwnership() {
        setUser(2L, "student01", "USER");

        CloudEcsInstance otherEcs = runningEcs(9L, 99L, "mock-99", "other");
        when(cloudEcsInstanceMapper.selectById(9L)).thenReturn(otherEcs);

        AlertRuleCreateRequest foreignReq = new AlertRuleCreateRequest();
        foreignReq.setName("high-cpu");
        foreignReq.setEcsId(9L);
        foreignReq.setMetricName("cpu_util");
        foreignReq.setComparisonOp("GT");
        foreignReq.setThreshold(new BigDecimal("85"));

        assertThatThrownBy(() -> alertRuleService.createRule(foreignReq))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());

        CloudEcsInstance ownEcs = runningEcs(10L, 2L, "mock-10", "my-ecs");
        when(cloudEcsInstanceMapper.selectById(10L)).thenReturn(ownEcs);

        AlertRuleCreateRequest badMetricReq = new AlertRuleCreateRequest();
        badMetricReq.setName("bad-metric");
        badMetricReq.setEcsId(10L);
        badMetricReq.setMetricName("gpu_temp");
        badMetricReq.setComparisonOp("GT");
        badMetricReq.setThreshold(new BigDecimal("80"));

        assertThatThrownBy(() -> alertRuleService.createRule(badMetricReq))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        AlertRuleCreateRequest validReq = new AlertRuleCreateRequest();
        validReq.setName("cpu-alert");
        validReq.setEcsId(10L);
        validReq.setMetricName("cpu_util");
        validReq.setComparisonOp("GTE");
        validReq.setThreshold(new BigDecimal("80"));
        validReq.setSeverity("CRITICAL");

        AlertRuleVO vo = alertRuleService.createRule(validReq);
        assertThat(vo.getMetricName()).isEqualTo("cpu_util");
        assertThat(vo.getComparisonOp()).isEqualTo("GTE");
        assertThat(vo.getSeverity()).isEqualTo("CRITICAL");
        assertThat(vo.getEnabled()).isTrue();
        verify(monitorAlertRuleMapper).insert(any(MonitorAlertRule.class));
    }

    @Test
    void evaluatesAllOperatorsAndRespectsCooldownDeduplication() {
        CloudEcsInstance ecs = runningEcs(10L, 2L, "mock-high-load-10", "high-load-ecs");
        when(cloudEcsInstanceMapper.selectBatchIds(any())).thenReturn(List.of(ecs));

        MonitorAlertRule gtBreach = rule(1L, 2L, 10L, "cpu_util", ">", "80.00", "CRITICAL");
        MonitorAlertRule gteBreach = rule(2L, 2L, 10L, "disk_read_bytes_rate", ">=", "500.00", "WARNING");
        MonitorAlertRule ltBreach = rule(3L, 2L, 10L, "network_incoming_bytes_rate", "<", "200.00", "INFO");
        MonitorAlertRule lteNonBreach = rule(4L, 2L, 10L, "network_outgoing_bytes_rate", "<=", "100.00", "WARNING");

        when(monitorAlertRuleMapper.selectList(any()))
                .thenReturn(List.of(gtBreach, gteBreach, ltBreach, lteNonBreach));
        when(cloudCesClient.queryLatestMetric("mock-high-load-10", "high-load-ecs", "cpu_util")).thenReturn(91.50);
        when(cloudCesClient.queryLatestMetric("mock-high-load-10", "high-load-ecs", "disk_read_bytes_rate")).thenReturn(500.00);
        when(cloudCesClient.queryLatestMetric("mock-high-load-10", "high-load-ecs", "network_incoming_bytes_rate")).thenReturn(150.00);
        when(cloudCesClient.queryLatestMetric("mock-high-load-10", "high-load-ecs", "network_outgoing_bytes_rate")).thenReturn(220.00);

        // First evaluation: 0 existing unread alerts within cooldown -> 3 alerts inserted
        when(monitorAlertRecordMapper.selectCount(any())).thenReturn(0L);
        AlertEvaluateResultVO firstResult = alertEvaluationService.evaluateAllEnabledRules();

        assertThat(firstResult.getEvaluatedRules()).isEqualTo(4);
        assertThat(firstResult.getTriggeredAlerts()).isEqualTo(3);

        ArgumentCaptor<MonitorAlertRecord> recordCaptor = ArgumentCaptor.forClass(MonitorAlertRecord.class);
        verify(monitorAlertRecordMapper, times(3)).insert(recordCaptor.capture());
        assertThat(recordCaptor.getAllValues()).extracting(MonitorAlertRecord::getRuleId)
                .containsExactlyInAnyOrder(1L, 2L, 3L);
        assertThat(recordCaptor.getAllValues()).allSatisfy(rec -> assertThat(rec.getIsRead()).isZero());

        // Second evaluation within cooldown: unread record exists -> 0 new alerts inserted
        when(monitorAlertRecordMapper.selectCount(any())).thenReturn(1L);
        AlertEvaluateResultVO secondResult = alertEvaluationService.evaluateAllEnabledRules();

        assertThat(secondResult.getEvaluatedRules()).isEqualTo(4);
        assertThat(secondResult.getTriggeredAlerts()).isZero();
        verify(monitorAlertRecordMapper, times(3)).insert(any(MonitorAlertRecord.class));
    }

    @Test
    void schedulerSkipsWhenDisabled() {
        iaasProperties.getScheduler().setAlertEvalEnabled(false);
        alertEvaluationScheduler.runAlertEvaluation();
        verifyNoInteractions(monitorAlertRuleMapper);
    }

    @Test
    void managesAlertRecordUnreadCountAndReadLifecycleWithOwnershipCheck() {
        setUser(2L, "student01", "USER");

        when(monitorAlertRecordMapper.selectCount(any())).thenReturn(4L);
        UnreadAlertCountVO countVO = alertRecordService.getUnreadCount();
        assertThat(countVO.getUnreadCount()).isEqualTo(4L);

        MonitorAlertRecord foreign = new MonitorAlertRecord();
        foreign.setId(50L);
        foreign.setUserId(99L);
        foreign.setIsRead(0);
        when(monitorAlertRecordMapper.selectById(50L)).thenReturn(foreign);

        assertThatThrownBy(() -> alertRecordService.markAsRead(50L))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.FORBIDDEN.getCode());

        MonitorAlertRecord own = new MonitorAlertRecord();
        own.setId(51L);
        own.setUserId(2L);
        own.setIsRead(0);
        when(monitorAlertRecordMapper.selectById(51L)).thenReturn(own);

        alertRecordService.markAsRead(51L);
        assertThat(own.getIsRead()).isEqualTo(1);
        verify(monitorAlertRecordMapper).updateById(own);

        when(monitorAlertRecordMapper.update(any(), any())).thenReturn(3);
        int updated = alertRecordService.markAllAsRead();
        assertThat(updated).isEqualTo(3);
    }

    private CloudEcsInstance runningEcs(Long id, Long userId, String cloudId, String name) {
        CloudEcsInstance ecs = new CloudEcsInstance();
        ecs.setId(id);
        ecs.setUserId(userId);
        ecs.setCloudInstanceId(cloudId);
        ecs.setInstanceName(name);
        ecs.setStatus("RUNNING");
        return ecs;
    }

    private MonitorAlertRule rule(Long id, Long userId, Long ecsId, String metric,
                                  String op, String threshold, String level) {
        MonitorAlertRule r = new MonitorAlertRule();
        r.setId(id);
        r.setUserId(userId);
        r.setEcsId(ecsId);
        r.setRuleName("rule-" + id);
        r.setMetricName(metric);
        r.setComparisonOperator(op);
        r.setThresholdValue(new BigDecimal(threshold));
        r.setAlertLevel(level);
        r.setEnabled(1);
        return r;
    }

    private void setUser(Long userId, String username, String roleCode) {
        UserContextHolder.set(UserSession.builder()
                .userId(userId)
                .username(username)
                .roleCode(roleCode)
                .permissions(List.of("monitor:manage"))
                .build());
    }
}
