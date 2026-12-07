package com.xiaozhaios.task.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 普通人工待办（task_manual_todo）。
 *
 * <p>产品红线：勾选 DONE 只改本表 status，**绝不触发任何 AI 调用 / 后台任务**。</p>
 */
@Data
@TableName(value = "task_manual_todo", autoResultMap = true)
public class TaskManualTodo {

    @TableId(value = "todo_id", type = IdType.INPUT)
    private String todoId;

    @TableField("owner_id")
    private String ownerId;

    @TableField("title")
    private String title;

    @TableField("due_at")
    private LocalDateTime dueAt;

    /** OPEN | DONE | ARCHIVED */
    @TableField("status")
    private String status;

    @TableField("reminder_at")
    private LocalDateTime reminderAt;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;
}
