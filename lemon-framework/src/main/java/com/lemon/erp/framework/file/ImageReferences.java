package com.lemon.erp.framework.file;

import java.util.List;

/**
 * 保存了公开图片 URL（{@link FileStorageService#storeImage}）的业务表，由各模块实现（如用户头像、商品图片），
 * 「存储配置」把本地图片迁移到对象存储时据此找到并改写 URL。查询、改写都跨租户（平台操作）
 */
public interface ImageReferences {

    /**
     * 以 prefix 开头、按 URL 排序且大于 after 的 URL（去重），最多 limit 个
     *
     * @param after 上一批的最后一个 URL，第一批为空字符串
     */
    List<ImageRef> listByPrefix(String prefix, String after, int limit);

    /** 以 prefix 开头的不同 URL 的个数 */
    long countByPrefix(String prefix);

    /** 把所有租户中的 oldUrl 改为 newUrl */
    void replaceUrl(String oldUrl, String newUrl);
}
