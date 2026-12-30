package com.lemon.erp.modules.wms.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.wms.entity.WmsTransferDiff;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

public interface WmsTransferDiffMapper extends BaseMapper<WmsTransferDiff> {

    /** 按库存序列号列的比较规则查找本次登记的重复号，包括尚未写入库存的多发号。 */
    String duplicateOverSerial(@Param("registered") Collection<String> registered, @Param("proposed") List<String> proposed);

    /** 调拨单的差异，带物料、批次、验收单号、处理生成的单据号，按登记先后 */
    List<WmsTransferDiff> selectByDocId(@Param("docId") Long docId);
}
