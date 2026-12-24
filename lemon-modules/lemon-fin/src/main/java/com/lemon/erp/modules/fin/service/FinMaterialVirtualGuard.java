package com.lemon.erp.modules.fin.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.modules.fin.entity.FinStdCost;
import com.lemon.erp.modules.fin.mapper.FinStdCostMapper;
import com.lemon.erp.modules.wms.service.MaterialVirtualGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 标准成本版本中的物料需要保留库存属性。 */
@Component
@RequiredArgsConstructor
public class FinMaterialVirtualGuard implements MaterialVirtualGuard {

    private final FinStdCostMapper costMapper;

    @Override
    public String findBlocker(Long materialId, boolean toVirtual) {
        if (toVirtual && costMapper.exists(Wrappers.<FinStdCost>lambdaQuery().eq(FinStdCost::getMaterialId, materialId))) {
            return Messages.get("fin.label.standardCostVersion");
        }
        return null;
    }
}
