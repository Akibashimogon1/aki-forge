package com.akibashimogon.akiforge.model.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 代码生成任务 实体类。
 * <p>
 * 生成是分钟级的长任务，把任务从 HTTP 请求里拆出来：提交只落一条任务并返回 taskId，
 * 真正的生成在后台线程执行，进度与产物事件按 taskId 订阅。
 *
 * @author <a href="https://github.com/Akibashimogon1">Akibashimogon1</a>（2026 衍生改造，版权与授权见根目录 LICENSE）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("code_gen_task")
public class CodeGenTask implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.Auto)
    private Long id;

    /**
     * 应用 id
     */
    @Column("appId")
    private Long appId;

    /**
     * 提交任务的用户 id
     */
    @Column("userId")
    private Long userId;

    /**
     * 任务状态：queued/running/succeeded/failed
     */
    private String status;

    /**
     * 当前阶段描述
     */
    private String stage;

    /**
     * 用户指令摘要（截断到 500 字），任务列表里用来区分每轮改了什么
     */
    private String prompt;

    /**
     * 进度百分比
     */
    private Integer progress;

    /**
     * 失败原因
     */
    @Column("errorMessage")
    private String errorMessage;

    /**
     * 已发布的最大事件序号，用于重启后提示可续传范围
     */
    @Column("lastSeq")
    private Long lastSeq;

    @Column("createTime")
    private LocalDateTime createTime;

    @Column("updateTime")
    private LocalDateTime updateTime;

    @Column(value = "isDelete", isLogicDelete = true)
    private Integer isDelete;
}
