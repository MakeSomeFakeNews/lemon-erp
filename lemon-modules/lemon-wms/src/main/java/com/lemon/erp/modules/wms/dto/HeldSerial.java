package com.lemon.erp.modules.wms.dto;

import lombok.Data;

/** 一条来料冻结记录包含的序列号。部分放行后不能确定是哪一件时，同一冻结记录的序列号都视为冻结 */
@Data
public class HeldSerial {
    private Long holdId;
    private Long warehouseId;
    private Long locationId;
    private Long materialId;
    private String batchNo;
    private String serialNo;
}
