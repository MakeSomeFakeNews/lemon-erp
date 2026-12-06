package com.lemon.erp.modules.wms.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.framework.data.Queries;
import com.lemon.erp.framework.file.FileStorageService;
import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.wms.entity.WmsMaterialImage;
import com.lemon.erp.modules.wms.mapper.WmsMaterialImageMapper;
import com.lemon.erp.modules.wms.mapper.WmsTenantDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 账套初始化：仓库模块。物料分类、规格属性、价格列、编码规则保留；
 * 单据号流水只在清除基础资料时清空（物料、客户、供应商的自动编码与单据共用流水表，只清业务时继续编号，避免与保留的编码重复）
 */
@Component
@Order(90)
@RequiredArgsConstructor
public class WmsTenantDataCleaner implements TenantDataCleaner {

    private static final String IMAGE_TABLE = "wms_material_image";
    /** 每批处理的图片数（分页查询上限 500） */
    private static final int IMAGE_BATCH = 500;

    private final WmsTenantDataMapper mapper;
    private final WmsMaterialImageMapper imageMapper;
    private final FileStorageService fileStorageService;

    @Override
    public List<TenantTable> tables() {
        return TenantTable.concat(
                TenantTable.business("wms_batch", "wms_stock", "wms_stock_hold", "wms_reservation", "wms_serial",
                        "wms_stock_flow", "wms_material_cost", "wms_serial_log", "wms_stock_doc", "wms_stock_doc_item",
                        "wms_transfer_receipt", "wms_transfer_receipt_item", "wms_transfer_diff", "wms_assembly",
                        "wms_assembly_item", "wms_check", "wms_check_item"),
                TenantTable.master("wms_warehouse", "wms_location", "wms_material", "wms_variant_value", "wms_material_unit",
                        "wms_material_warehouse_limit", "wms_doc_sequence"),
                TenantTable.keep("wms_material_category", "wms_price_level", "wms_attribute", "wms_attribute_value",
                        "sys_code_rule"),
                // 物料图片：删除记录的同时删除图片文件
                TenantTable.custom(IMAGE_TABLE));
    }

    @Override
    public Set<String> masterRecordTypes() {
        return Set.of("wms_material");
    }

    @Override
    public void clean(TenantResetContext context) {
        if (context.isAll()) {
            deleteImages(context);
        }
        context.deleteTables(this, mapper);
    }

    /** 每批取一页图片，先删记录（自动提交）再删文件；文件删除失败只留下孤立文件，不影响初始化 */
    private void deleteImages(TenantResetContext context) {
        List<WmsMaterialImage> images;
        do {
            images = Queries.limit(imageMapper, Wrappers.<WmsMaterialImage>lambdaQuery()
                    .select(WmsMaterialImage::getId, WmsMaterialImage::getUrl), IMAGE_BATCH);
            if (images.isEmpty()) {
                return;
            }
            context.count(IMAGE_TABLE, imageMapper.deleteByIds(images.stream().map(WmsMaterialImage::getId).toList()));
            images.stream().map(WmsMaterialImage::getUrl).filter(Objects::nonNull).forEach(fileStorageService::deleteImage);
        } while (images.size() >= IMAGE_BATCH);
    }
}
