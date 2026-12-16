package com.lemon.erp.modules.wms.service;

import com.lemon.erp.framework.file.ImageRef;
import com.lemon.erp.framework.file.ImageReferences;
import com.lemon.erp.modules.wms.mapper.WmsMaterialImageMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 商品图片（wms_material_image.url、物料主图 wms_material.image_url）中的公开图片 URL，迁移到对象存储时改写
 */
@Component
@RequiredArgsConstructor
public class WmsImageReferences implements ImageReferences {

    private final WmsMaterialImageMapper imageMapper;

    @Override
    public List<ImageRef> listByPrefix(String prefix, String after, int limit) {
        return imageMapper.selectUrlRefs(prefix, after, limit);
    }

    @Override
    public long countByPrefix(String prefix) {
        return imageMapper.countUrlRefs(prefix);
    }

    /** 由调用方在事务中执行（图片表和物料主图一起改写） */
    @Override
    public void replaceUrl(String oldUrl, String newUrl) {
        imageMapper.replaceUrl(oldUrl, newUrl);
        imageMapper.replaceMainUrl(oldUrl, newUrl);
    }
}
