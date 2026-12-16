package com.lemon.erp.modules.wms.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.framework.file.ImageRef;
import com.lemon.erp.modules.wms.entity.WmsMaterialImage;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface WmsMaterialImageMapper extends BaseMapper<WmsMaterialImage> {

    /** 以 prefix 开头的商品图片 URL（图片表和物料主图，所有租户，去重，按 URL 排序），迁移到对象存储时使用 */
    @InterceptorIgnore(tenantLine = "true")
    List<ImageRef> selectUrlRefs(@Param("prefix") String prefix, @Param("after") String after, @Param("limit") int limit);

    @InterceptorIgnore(tenantLine = "true")
    long countUrlRefs(@Param("prefix") String prefix);

    /** 所有租户中把图片 oldUrl 改为 newUrl */
    @InterceptorIgnore(tenantLine = "true")
    int replaceUrl(@Param("oldUrl") String oldUrl, @Param("newUrl") String newUrl);

    /** 所有租户中把物料主图 oldUrl 改为 newUrl */
    @InterceptorIgnore(tenantLine = "true")
    int replaceMainUrl(@Param("oldUrl") String oldUrl, @Param("newUrl") String newUrl);
}
