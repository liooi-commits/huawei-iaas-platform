package com.biyelunwen.iaas.service;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import com.biyelunwen.iaas.dto.QuotaRequestCreateDTO;
import com.biyelunwen.iaas.dto.QuotaRequestReviewDTO;
import com.biyelunwen.iaas.entity.SysUser;
import com.biyelunwen.iaas.entity.UserQuota;
import com.biyelunwen.iaas.entity.UserQuotaRequest;
import com.biyelunwen.iaas.mapper.SysUserMapper;
import com.biyelunwen.iaas.mapper.UserQuotaMapper;
import com.biyelunwen.iaas.mapper.UserQuotaRequestMapper;
import com.biyelunwen.iaas.security.UserContextHolder;
import com.biyelunwen.iaas.security.UserSession;
import com.biyelunwen.iaas.vo.QuotaRequestVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuotaRequestServiceTest {

    @Mock
    private UserQuotaRequestMapper userQuotaRequestMapper;
    @Mock
    private UserQuotaMapper userQuotaMapper;
    @Mock
    private SysUserMapper sysUserMapper;

    private QuotaRequestService quotaRequestService;

    @BeforeEach
    void setUp() {
        quotaRequestService = new QuotaRequestService(userQuotaRequestMapper, userQuotaMapper, sysUserMapper);
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void submitValidatesNoDowngradeNoOpAndSinglePendingConflict() {
        UserContextHolder.set(UserSession.builder().userId(2L).username("student01").roleCode("USER").build());

        UserQuota currentQuota = baseQuota(2L, 3, 8, 16, 200, 2);
        when(userQuotaMapper.selectOne(any())).thenReturn(currentQuota);

        // Downgrade attempt -> 400
        QuotaRequestCreateDTO downgrade = validCreateDto(2, 8, 16, 200, 2, "downgrade");
        assertThatThrownBy(() -> quotaRequestService.submitRequest(downgrade))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // No-op attempt -> 400
        QuotaRequestCreateDTO noOp = validCreateDto(3, 8, 16, 200, 2, "same");
        assertThatThrownBy(() -> quotaRequestService.submitRequest(noOp))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        // Duplicate PENDING -> 409
        when(userQuotaRequestMapper.selectCount(any())).thenReturn(1L);
        QuotaRequestCreateDTO valid = validCreateDto(5, 16, 32, 200, 3, "课程集群实验需要扩容");
        assertThatThrownBy(() -> quotaRequestService.submitRequest(valid))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.CONFLICT.getCode());

        // Valid submission -> PENDING
        when(userQuotaRequestMapper.selectCount(any())).thenReturn(0L);
        SysUser student = new SysUser();
        student.setId(2L);
        student.setUsername("student01");
        when(sysUserMapper.selectById(2L)).thenReturn(student);

        QuotaRequestVO vo = quotaRequestService.submitRequest(valid);
        assertThat(vo.getStatus()).isEqualTo("PENDING");
        assertThat(vo.getRequestedMaxEcsCount()).isEqualTo(5);
        verify(userQuotaRequestMapper).insert(any(UserQuotaRequest.class));
    }

    @Test
    void adminApproveAtomicallyUpdatesQuotaWithMaxAndRejectRequiresComment() {
        UserContextHolder.set(UserSession.builder().userId(1L).username("admin").roleCode("ADMIN").build());

        UserQuotaRequest pending = new UserQuotaRequest();
        pending.setId(10L);
        pending.setUserId(2L);
        pending.setRequestedMaxEcsCount(5);
        pending.setRequestedMaxVcpu(16);
        pending.setRequestedMaxMemoryGb(32);
        pending.setRequestedMaxEvsGb(200);
        pending.setRequestedMaxEipCount(4);
        pending.setReason("毕业设计压测环境扩容");
        pending.setStatus("PENDING");

        // Current quota already has maxEvsGb=400 manually raised -> approve preserves Math.max(400, 200)=400
        UserQuota currentQuota = baseQuota(2L, 3, 8, 16, 400, 2);
        when(userQuotaRequestMapper.selectById(10L)).thenReturn(pending);
        when(userQuotaMapper.selectOne(any())).thenReturn(currentQuota);

        QuotaRequestReviewDTO approveDto = new QuotaRequestReviewDTO();
        approveDto.setReviewComment("同意用于压测实验");

        QuotaRequestVO approved = quotaRequestService.approveRequest(10L, approveDto);
        assertThat(approved.getStatus()).isEqualTo("APPROVED");
        assertThat(currentQuota.getMaxEcsCount()).isEqualTo(5);
        assertThat(currentQuota.getMaxVcpu()).isEqualTo(16);
        assertThat(currentQuota.getMaxEvsGb()).isEqualTo(400);
        verify(userQuotaMapper).updateById(currentQuota);

        // Double-approval -> 409
        assertThatThrownBy(() -> quotaRequestService.approveRequest(10L, approveDto))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.CONFLICT.getCode());

        // Reject requires non-blank comment -> 400 and does NOT touch user_quota
        UserQuotaRequest pending2 = new UserQuotaRequest();
        pending2.setId(11L);
        pending2.setUserId(2L);
        pending2.setStatus("PENDING");
        when(userQuotaRequestMapper.selectById(11L)).thenReturn(pending2);

        QuotaRequestReviewDTO emptyComment = new QuotaRequestReviewDTO();
        emptyComment.setReviewComment("   ");
        assertThatThrownBy(() -> quotaRequestService.rejectRequest(11L, emptyComment))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ErrorCode.BAD_REQUEST.getCode());

        QuotaRequestReviewDTO rejectDto = new QuotaRequestReviewDTO();
        rejectDto.setReviewComment("当前实训配额已满足要求");
        QuotaRequestVO rejected = quotaRequestService.rejectRequest(11L, rejectDto);
        assertThat(rejected.getStatus()).isEqualTo("REJECTED");
        assertThat(rejected.getReviewComment()).isEqualTo("当前实训配额已满足要求");
        verify(userQuotaMapper, never()).insert(any(UserQuota.class));
    }

    private UserQuota baseQuota(Long userId, int ecs, int vcpu, int mem, int evsGb, int eip) {
        UserQuota q = new UserQuota();
        q.setUserId(userId);
        q.setMaxEcsCount(ecs);
        q.setMaxVcpu(vcpu);
        q.setMaxMemoryGb(mem);
        q.setMaxEvsGb(evsGb);
        q.setMaxEipCount(eip);
        return q;
    }

    private QuotaRequestCreateDTO validCreateDto(int ecs, int vcpu, int mem, int evsGb, int eip, String reason) {
        QuotaRequestCreateDTO dto = new QuotaRequestCreateDTO();
        dto.setRequestedMaxEcsCount(ecs);
        dto.setRequestedMaxVcpu(vcpu);
        dto.setRequestedMaxMemoryGb(mem);
        dto.setRequestedMaxEvsGb(evsGb);
        dto.setRequestedMaxEipCount(eip);
        dto.setReason(reason);
        return dto;
    }
}
