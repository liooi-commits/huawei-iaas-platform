package com.biyelunwen.iaas.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("cloud_async_task")
public class CloudAsyncTask {

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("task_no")
    private String taskId;

    private Long userId;
    private String resourceType;
    private Long resourceId;
    private String action;
    private String cloudJobId;
    private String status;
    private Integer progress;

    @TableField("result_message")
    private String errorMsg;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
