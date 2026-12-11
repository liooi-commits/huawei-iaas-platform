package com.biyelunwen.iaas.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.biyelunwen.iaas.entity.SysPermission;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface SysPermissionMapper extends BaseMapper<SysPermission> {

    @Select("""
            SELECT p.perm_code
            FROM sys_permission p
            INNER JOIN sys_role_permission rp ON rp.permission_id = p.id
            WHERE rp.role_id = #{roleId}
            ORDER BY p.id
            """)
    List<String> selectPermCodesByRoleId(@Param("roleId") Long roleId);
}
