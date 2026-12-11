package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.cloud.CloudEvsClient;
import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.common.PageResult;
import com.biyelunwen.iaas.dto.AlertHandleRequest;
import com.biyelunwen.iaas.dto.EvsSnapshotPolicyUpsertRequest;
import com.biyelunwen.iaas.entity.CloudApiLog;
import com.biyelunwen.iaas.entity.CloudEcsInstance;
import com.biyelunwen.iaas.entity.CloudEvsSnapshot;
import com.biyelunwen.iaas.entity.CloudEvsVolume;
import com.biyelunwen.iaas.entity.CloudSnapshotPolicy;
import com.biyelunwen.iaas.entity.MonitorAlertRecord;
import com.biyelunwen.iaas.entity.SysAuditLog;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.mapper.CloudApiLogMapper;
import com.biyelunwen.iaas.mapper.CloudEcsInstanceMapper;
import com.biyelunwen.iaas.mapper.CloudEvsSnapshotMapper;
import com.biyelunwen.iaas.mapper.CloudEvsVolumeMapper;
import com.biyelunwen.iaas.mapper.CloudSnapshotPolicyMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRecordMapper;
import com.biyelunwen.iaas.mapper.MonitorAlertRuleMapper;
import com.biyelunwen.iaas.mapper.SysAuditLogMapper;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.util.CsvExportUtils;
import com.biyelunwen.iaas.vo.AlertRecordVO;
import com.biyelunwen.iaas.vo.EcsInstanceVO;
import com.biyelunwen.iaas.vo.EvsSnapshotPolicyVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class Phase13ASnapshotPolicyAndAlertHandleTest {

    @Mock
    private CloudSnapshotPolicyMapper cloudSnapshotPolicyMapper;
    @Mock
    private CloudEvsVolumeMapper cloudEvsVolumeMapper;
    @Mock
    private CloudEvsSnapshotMapper cloudEvsSnapshotMapper;
    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private CloudEvsClient cloudEvsClient;

    @Mock
    private MonitorAlertRecordMapper monitorAlertRecordMapper;
    @Mock
    private MonitorAlertRuleMapper monitorAlertRuleMapper;
    @Mock
    private CloudEcsInstanceMapper cloudEcsInstanceMapper;

    @Mock
    private EcsService ecsService;
    @Mock
    private EvsService evsService;
    @Mock
    private EipService eipService;
    @Mock
    private SysAuditLogMapper sysAuditLogMapper;
    @Mock
    private CloudApiLogMapper cloudApiLogMapper;

    private EvsSnapshotPolicyService policyService;
    private AlertRecordService alertRecordService;
    private ExportService exportService;

    @BeforeEach
    void setUp() {
        policyService = new EvsSnapshotPolicyService(
                cloudSnapshotPolicyMapper,
                cloudEvsVolumeMapper,
                cloudEvsSnapshotMapper,
                sysUserMapper,
                cloudEvsClient
        );
        alertRecordService = new AlertRecordService(
                monitorAlertRecordMapper,
                monitorAlertRuleMapper,
                cloudEcsInstanceMapper,
                sysUserMapper
        );
        exportService = new ExportService(
                ecsService,
                evsService,
                eipService,
                sysAuditLogMapper,
                cloudApiLogMapper
        );
        UserContextHolder.set(UserSession.builder()
                .userId(2L)
                .username("student01")
                .roleCode("USER")
                .permissions(List.of("evs:manage", "monitor:manage", "ecs:view"))
                .build());
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void upsertAndRunPolicyNowCreatesSnapshotAndRotatesExcessOldest() {
        CloudEvsVolume vol = new CloudEvsVolume();
        vol.setId(10L);
        vol.setUserId(2L);
        vol.setCloudVolumeId("evs-cloud-10");
        vol.setVolumeName("app_data");
        vol.setSizeGb(50);
        vol.setStatus("IN_USE");

        when(cloudEvsVolumeMapper.selectById(10L)).thenReturn(vol);
        when(cloudEvsVolumeMapper.selectBatchIds(anyCollection())).thenReturn(List.of(vol));
        SysUser user = new SysUser();
        user.setId(2L);
        user.setUsername("student01");
        when(sysUserMapper.selectBatchIds(anyCollection())).thenReturn(List.of(user));

        EvsSnapshotPolicyUpsertRequest req = new EvsSnapshotPolicyUpsertRequest();
        req.setPolicyName("daily-backup");
        req.setFrequency("DAILY");
        req.setRunHour(2);
        req.setMaxRetainCount(2);
        req.setEnabled(true);

        when(cloudSnapshotPolicyMapper.selectOne(any())).thenReturn(null);
        EvsSnapshotPolicyVO created = policyService.upsertPolicy(10L, req);
        assertEquals("daily-backup", created.getPolicyName());
        assertEquals("DAILY", created.getFrequency());
        assertEquals(2, created.getMaxRetainCount());

        CloudSnapshotPolicy stored = new CloudSnapshotPolicy();
        stored.setId(100L);
        stored.setUserId(2L);
        stored.setVolumeId(10L);
        stored.setPolicyName("daily-backup");
        stored.setFrequency("DAILY");
        stored.setRunHour(2);
        stored.setMaxRetainCount(2);
        stored.setEnabled(true);

        CloudEvsSnapshot snapNewest = new CloudEvsSnapshot();
        snapNewest.setId(3L);
        snapNewest.setCloudSnapshotId("snap-3");
        CloudEvsSnapshot snapMid = new CloudEvsSnapshot();
        snapMid.setId(2L);
        snapMid.setCloudSnapshotId("snap-2");
        CloudEvsSnapshot snapOldest = new CloudEvsSnapshot();
        snapOldest.setId(1L);
        snapOldest.setCloudSnapshotId("snap-1");

        when(cloudSnapshotPolicyMapper.selectById(100L)).thenReturn(stored);
        when(cloudEvsClient.createSnapshot(eq("evs-cloud-10"), any(), any(), eq(true))).thenReturn("snap-3");
        when(cloudEvsSnapshotMapper.selectList(any())).thenReturn(List.of(snapNewest, snapMid, snapOldest));
        when(cloudEvsSnapshotMapper.selectCount(any())).thenReturn(2L);

        EvsSnapshotPolicyVO ran = policyService.runPolicyNow(100L);
        assertEquals("SUCCESS", ran.getLastRunStatus());
        assertTrue(ran.getLastRunMessage().contains("1 个旧快照"));
        verify(cloudEvsClient).deleteSnapshot("snap-1");
        verify(cloudEvsSnapshotMapper).deleteById(1L);
    }

    @Test
    void policyEnforcesCrossUser403AndWeeklyDayValidation() {
        CloudEvsVolume otherVol = new CloudEvsVolume();
        otherVol.setId(99L);
        otherVol.setUserId(1L);
        otherVol.setStatus("AVAILABLE");
        when(cloudEvsVolumeMapper.selectById(99L)).thenReturn(otherVol);

        EvsSnapshotPolicyUpsertRequest req = new EvsSnapshotPolicyUpsertRequest();
        req.setPolicyName("cross-user-policy");
        req.setFrequency("DAILY");
        req.setRunHour(3);
        req.setMaxRetainCount(3);

        BusinessException ex403 = assertThrows(BusinessException.class, () -> policyService.upsertPolicy(99L, req));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex403.getCode());

        CloudEvsVolume ownVol = new CloudEvsVolume();
        ownVol.setId(12L);
        ownVol.setUserId(2L);
        ownVol.setStatus("AVAILABLE");
        when(cloudEvsVolumeMapper.selectById(12L)).thenReturn(ownVol);

        req.setFrequency("WEEKLY");
        req.setDayOfWeek(null);
        BusinessException ex400 = assertThrows(BusinessException.class, () -> policyService.upsertPolicy(12L, req));
        assertEquals(ErrorCode.BAD_REQUEST.getCode(), ex400.getCode());
    }

    @Test
    void schedulerExecutesMatchingPoliciesOncePerHour() {
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 2, 15);

        CloudSnapshotPolicy dueDaily = new CloudSnapshotPolicy();
        dueDaily.setId(1L);
        dueDaily.setUserId(2L);
        dueDaily.setVolumeId(10L);
        dueDaily.setPolicyName("p1");
        dueDaily.setFrequency("DAILY");
        dueDaily.setRunHour(2);
        dueDaily.setMaxRetainCount(5);
        dueDaily.setEnabled(true);
        dueDaily.setLastRunAt(now.minusDays(1));

        CloudSnapshotPolicy alreadyRanThisHour = new CloudSnapshotPolicy();
        alreadyRanThisHour.setId(2L);
        alreadyRanThisHour.setUserId(2L);
        alreadyRanThisHour.setVolumeId(11L);
        alreadyRanThisHour.setPolicyName("p2");
        alreadyRanThisHour.setFrequency("DAILY");
        alreadyRanThisHour.setRunHour(2);
        alreadyRanThisHour.setMaxRetainCount(5);
        alreadyRanThisHour.setEnabled(true);
        alreadyRanThisHour.setLastRunAt(LocalDateTime.of(2026, 11, 30, 2, 0));

        CloudEvsVolume vol = new CloudEvsVolume();
        vol.setId(10L);
        vol.setUserId(2L);
        vol.setCloudVolumeId("evs-10");
        vol.setVolumeName("data");
        vol.setStatus("AVAILABLE");

        when(cloudSnapshotPolicyMapper.selectList(any())).thenReturn(List.of(dueDaily, alreadyRanThisHour));
        when(cloudEvsVolumeMapper.selectById(10L)).thenReturn(vol);
        when(cloudEvsVolumeMapper.selectBatchIds(anyCollection())).thenReturn(List.of(vol));
        when(cloudEvsClient.createSnapshot(any(), any(), any(), anyBoolean())).thenReturn("snap-auto-1");
        when(cloudEvsSnapshotMapper.selectList(any())).thenReturn(List.of());

        int count = policyService.executeDuePolicies(now);
        assertEquals(1, count);
    }

    @Test
    void handleAlertTransitionsAndEnforcesOwnership() {
        MonitorAlertRecord rec = new MonitorAlertRecord();
        rec.setId(5L);
        rec.setUserId(2L);
        rec.setRuleId(1L);
        rec.setEcsId(20L);
        rec.setMetricName("cpu_util");
        rec.setCurrentValue(new BigDecimal("92.50"));
        rec.setThresholdValue(new BigDecimal("80.00"));
        rec.setAlertLevel("CRITICAL");
        rec.setIsRead(0);
        rec.setHandleStatus("OPEN");

        CloudEcsInstance ecs = new CloudEcsInstance();
        ecs.setId(20L);
        ecs.setUserId(2L);
        ecs.setInstanceName("web-01");

        when(monitorAlertRecordMapper.selectById(5L)).thenReturn(rec);
        when(cloudEcsInstanceMapper.selectById(20L)).thenReturn(ecs);
        when(cloudEcsInstanceMapper.selectBatchIds(anyCollection())).thenReturn(List.of(ecs));

        AlertHandleRequest ackReq = new AlertHandleRequest();
        ackReq.setHandleStatus("ACKNOWLEDGED");
        ackReq.setHandleNote("正在排查 CPU 飙升进程");
        AlertRecordVO ackVo = alertRecordService.handleAlert(5L, ackReq);
        assertEquals("ACKNOWLEDGED", ackVo.getHandleStatus());
        assertEquals("student01", ackVo.getHandledBy());
        assertEquals("正在排查 CPU 飙升进程", ackVo.getHandleNote());
        assertNotNull(ackVo.getHandledAt());

        AlertHandleRequest resolveReq = new AlertHandleRequest();
        resolveReq.setHandleStatus("RESOLVED");
        resolveReq.setHandleNote("已限流并恢复正常");
        AlertRecordVO resVo = alertRecordService.handleAlert(5L, resolveReq);
        assertEquals("RESOLVED", resVo.getHandleStatus());

        MonitorAlertRecord foreign = new MonitorAlertRecord();
        foreign.setId(6L);
        foreign.setUserId(1L);
        foreign.setEcsId(99L);
        when(monitorAlertRecordMapper.selectById(6L)).thenReturn(foreign);
        BusinessException ex403 = assertThrows(BusinessException.class, () -> alertRecordService.handleAlert(6L, ackReq));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex403.getCode());

        AlertHandleRequest badReq = new AlertHandleRequest();
        badReq.setHandleStatus("UNKNOWN_STATE");
        BusinessException ex400 = assertThrows(BusinessException.class, () -> alertRecordService.handleAlert(5L, badReq));
        assertEquals(ErrorCode.BAD_REQUEST.getCode(), ex400.getCode());
    }

    @Test
    void csvUtilsPrependsUtf8BomEscapesQuotesAndNeutralizesFormulas() {
        byte[] bytes = CsvExportUtils.toUtf8BomCsvBytes(
                List.of("名称", "公式", "备注"),
                List.of(List.of("测试\"主机\",01", "=CMD()", "-1+2"))
        );
        assertEquals((byte) 0xEF, bytes[0]);
        assertEquals((byte) 0xBB, bytes[1]);
        assertEquals((byte) 0xBF, bytes[2]);

        String text = new String(bytes, StandardCharsets.UTF_8);
        assertTrue(text.startsWith("\uFEFF名称,公式,备注\r\n"));
        assertTrue(text.contains("\"测试\"\"主机\"\",01\",'=CMD(),'-1+2"));
        assertEquals("'@SUM(A1)", CsvExportUtils.escapeCell("@SUM(A1)"));
        assertEquals("'+10", CsvExportUtils.escapeCell("+10"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void exportServiceBuildsBomCsvAndRejectsInvalidType() {
        PageResult<EcsInstanceVO> ecsPage = new PageResult<>(
                List.of(EcsInstanceVO.builder()
                        .id(1L)
                        .instanceName("=evil-name")
                        .cloudInstanceId("ecs-1")
                        .ownerUsername("student01")
                        .region("cn-north-4")
                        .flavorId("s6.small.1")
                        .vcpu(1)
                        .memoryGb(1)
                        .systemDiskGb(40)
                        .systemDiskType("GPSSD")
                        .status("RUNNING")
                        .build()),
                1, 1, 5000
        );
        when(ecsService.listInstances(1L, 5000L, null, null, null, false)).thenReturn(ecsPage);

        byte[] ecsCsv = exportService.exportResourcesCsv("ecs");
        String ecsText = new String(ecsCsv, StandardCharsets.UTF_8);
        assertTrue(ecsText.startsWith("\uFEFF实例ID,实例名称"));
        assertTrue(ecsText.contains("'=evil-name"));

        assertThrows(BusinessException.class, () -> exportService.exportResourcesCsv("invalid"));

        Page<SysAuditLog> auditPage = mock(Page.class);
        SysAuditLog auditRow = new SysAuditLog();
        auditRow.setId(8L);
        auditRow.setUsername("admin");
        auditRow.setModule("ECS");
        auditRow.setAction("CREATE");
        auditRow.setStatus("SUCCESS");
        when(auditPage.getRecords()).thenReturn(List.of(auditRow));
        when(sysAuditLogMapper.selectPage(any(), any())).thenReturn(auditPage);
        String auditText = new String(exportService.exportAuditLogsCsv("ECS", "CREATE"), StandardCharsets.UTF_8);
        assertTrue(auditText.startsWith("\uFEFF日志ID,操作用户"));
        assertTrue(auditText.contains("admin,ECS,CREATE"));

        Page<CloudApiLog> apiPage = mock(Page.class);
        CloudApiLog apiRow = new CloudApiLog();
        apiRow.setId(9L);
        apiRow.setServiceName("EVS");
        apiRow.setOperation("CreateSnapshot");
        apiRow.setSuccess(true);
        apiRow.setRequestId("req-123");
        when(apiPage.getRecords()).thenReturn(List.of(apiRow));
        when(cloudApiLogMapper.selectPage(any(), any())).thenReturn(apiPage);
        String apiText = new String(exportService.exportCloudApiLogsCsv("EVS", true), StandardCharsets.UTF_8);
        assertTrue(apiText.startsWith("\uFEFF日志ID,云服务"));
        assertTrue(apiText.contains("req-123"));
    }
}
