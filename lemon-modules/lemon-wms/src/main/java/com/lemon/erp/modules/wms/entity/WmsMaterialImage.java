package com.lemon.erp.modules.wms.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 物料（商品）图片：排序最小的为主图，主图 URL 同步到 {@link WmsMaterial#getImageUrl()}。
 * 文件为公开图片（与头像相同，FileStorageService.storeImage：本地磁盘通过 /api/files/** 访问，对象存储为公开域名或 /api/storage/** 转发，文件名随机）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_material_image")
public class WmsMaterialImage extends BaseEntity {

    private Long materialId;

    /** 访问 URL，如 /api/files/material/2026/11/xxx.jpg（对象存储时为公开域名或 /api/storage/{配置ID}/... 的地址） */
    private String url;

    private String fileName;

    private Long fileSize;

    private Integer sort;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;
}
