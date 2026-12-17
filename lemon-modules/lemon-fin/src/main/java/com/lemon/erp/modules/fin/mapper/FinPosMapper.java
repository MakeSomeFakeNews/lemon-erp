package com.lemon.erp.modules.fin.mapper;

import com.lemon.erp.modules.fin.dto.PosCheckout;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface FinPosMapper {
    Long findCheckout(@Param("key") String key);

    void insertLinks(@Param("key") String key, @Param("docId") Long docId, @Param("rows") List<PosCheckout.Link> rows);

    List<PosCheckout.Receipt> receipts(@Param("docId") Long docId);
}
