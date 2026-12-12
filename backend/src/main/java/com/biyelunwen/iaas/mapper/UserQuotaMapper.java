package com.biyelunwen.iaas.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.biyelunwen.iaas.entity.UserQuota;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Map;

@Mapper
public interface UserQuotaMapper extends BaseMapper<UserQuota> {

    @Select("SELECT * FROM user_quota WHERE user_id = #{userId} FOR UPDATE")
    UserQuota selectByUserIdForUpdate(@Param("userId") Long userId);

    @Select("""
            SELECT
              (SELECT COALESCE(COUNT(*), 0) FROM cloud_ecs_instance WHERE user_id = #{userId} AND status NOT IN ('DELETING', 'DELETED')) AS usedEcsCount,
              (SELECT COALESCE(SUM(vcpu), 0) FROM cloud_ecs_instance WHERE user_id = #{userId} AND status NOT IN ('DELETING', 'DELETED')) AS usedVcpu,
              (SELECT COALESCE(SUM(memory_gb), 0) FROM cloud_ecs_instance WHERE user_id = #{userId} AND status NOT IN ('DELETING', 'DELETED')) AS usedMemoryGb,
              (SELECT COALESCE(COUNT(*), 0) FROM cloud_evs_volume WHERE user_id = #{userId} AND status NOT IN ('DELETING', 'DELETED')) AS usedEvsCount,
              (SELECT COALESCE(SUM(size_gb), 0) FROM cloud_evs_volume WHERE user_id = #{userId} AND status NOT IN ('DELETING', 'DELETED')) AS usedEvsGb,
              (SELECT COALESCE(COUNT(*), 0) FROM cloud_obs_bucket WHERE user_id = #{userId}) AS usedObsBuckets,
              (SELECT COALESCE(COUNT(*), 0) FROM cloud_eip WHERE user_id = #{userId} AND status NOT IN ('RELEASED', 'DELETED')) AS usedEipCount
            """)
    Map<String, Object> selectResourceUsageByUserId(@Param("userId") Long userId);
}
