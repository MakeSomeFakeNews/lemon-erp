package com.lemon.erp.modules.system.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 业务附件：按 业务类型 + 业务 ID 挂在单据上，文件存放在不公开的附件目录或对象存储（按上传时使用的存储，见 FileStorageService）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_attachment")
public class SysAttachment extends BaseEntity {

    /** 业务类型 RecordType.code */
    private String bizType;

    private Long bizId;

    private String fileName;

    private Long fileSize;

    private String contentType;

    /** 所在存储配置（sys_storage_config），为空表示本地磁盘；不返回前端 */
    @JsonIgnore
    private Long storageId;

    /** 存储路径：本地为相对附件目录的路径，对象存储为完整的对象键；不返回前端 */
    @JsonIgnore
    private String storagePath;

    /** 备注（如证件有效期、合同签订日期） */
    private String remark;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;

    /** 上传人 */
    @TableField(exist = false)
    private String createByName;

    /** 单据已锁定附件且不是本人上传的：不能删除、修改备注（只在单据的附件列表中返回） */
    @TableField(exist = false)
    private Boolean locked;
}
