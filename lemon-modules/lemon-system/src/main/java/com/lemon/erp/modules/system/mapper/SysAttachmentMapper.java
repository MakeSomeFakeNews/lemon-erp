package com.lemon.erp.modules.system.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.system.dto.LocalAttachment;
import com.lemon.erp.modules.system.dto.StorageFileCount;
import com.lemon.erp.modules.system.entity.SysAttachment;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

public interface SysAttachmentMapper extends BaseMapper<SysAttachment> {

    /** 单据的附件（含上传人），按上传时间排序 */
    List<SysAttachment> selectByBiz(@Param("bizType") String bizType, @Param("bizId") Long bizId);

    /** 多张单据的附件（列表中显示缩略图） */
    List<SysAttachment> selectByBizIds(@Param("bizType") String bizType, @Param("bizIds") Collection<Long> bizIds);

    /** 各存储配置中的附件数（所有租户） */
    @InterceptorIgnore(tenantLine = "true")
    List<StorageFileCount> selectStorageCounts();

    /** 本地磁盘中的附件（所有租户），按 ID 排序且大于 afterId，迁移到对象存储时使用 */
    @InterceptorIgnore(tenantLine = "true")
    List<LocalAttachment> selectLocal(@Param("afterId") long afterId, @Param("limit") int limit);

    @InterceptorIgnore(tenantLine = "true")
    long countLocal();

    /** 迁移后改为对象存储中的位置（只改仍在本地磁盘的记录） */
    @InterceptorIgnore(tenantLine = "true")
    int updateStorage(@Param("id") Long id, @Param("storageId") Long storageId, @Param("storagePath") String storagePath);
}
