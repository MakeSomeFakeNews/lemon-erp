package com.lemon.erp.modules.mes.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.framework.excel.ImportRequest;
import com.lemon.erp.framework.excel.ImportResult;
import com.lemon.erp.framework.excel.ImportRow;
import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.modules.mes.dto.BomImportRow;
import com.lemon.erp.modules.mes.dto.BomItemRequest;
import com.lemon.erp.modules.mes.dto.BomRequest;
import com.lemon.erp.modules.mes.entity.MesBom;
import com.lemon.erp.modules.mes.entity.MesBomItem;
import com.lemon.erp.modules.mes.mapper.MesBomMapper;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class MesBomExcelService {
    private final MesBomService boms;
    private final MesBomMapper mapper;
    private final WmsMaterialService materials;
    private final PermissionService permissions;
    private final Validator validator;
    private final TransactionTemplate transaction;

    private record Key(Long product, String version) {}
    private record Change(Integer row, Long component, BomImportRow data) {}

    public Map<Long, List<MesBomItem>> components(List<Long> ids) {
        if (ids.size() > 100) throw new BizException("mes.error.bomBatch");
        return boms.items(ids);
    }

    /** 先解析编码、校验行，再按产品和版本合并。任一组失败，前面已保存的 BOM 也一起回滚。 */
    public ImportResult importItems(ImportRequest<BomImportRow> request, boolean merge, boolean allowDelete) {
        List<ImportRow<BomImportRow>> rows = request.rows();
        Set<String> codes = new HashSet<>();
        for (var row : rows) {
            if (row == null || row.data() == null) throw new BizException("framework.valid.noDataImport");
            codes.add(row.data().productCode());
            codes.add(row.data().componentCode());
        }
        codes.remove(null);
        Map<String, WmsMaterial> byCode = materials.mapByCodes(codes);
        Map<Key, List<Change>> groups = new LinkedHashMap<>();
        List<ImportResult.RowError> errors = new ArrayList<>();
        for (var row : rows) {
            BomImportRow r = row.data();
            var violation = validator.validate(r).stream().findFirst();
            if (violation.isPresent()) {
                errors.add(new ImportResult.RowError(row.rowNum(), violation.get().getPropertyPath() + " " + violation.get().getMessage()));
                continue;
            }
            WmsMaterial product = byCode.get(r.productCode());
            WmsMaterial part = byCode.get(r.componentCode());
            if (product == null || part == null) {
                errors.add(new ImportResult.RowError(row.rowNum(), Messages.get("mes.error.bomCode",
                        product == null ? r.productCode() : r.componentCode())));
                continue;
            }
            Key key = new Key(product.getId(), r.version().trim());
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(new Change(row.rowNum(), part.getId(), r));
        }
        if (errors.isEmpty()) {
            transaction.executeWithoutResult(tx -> {
                for (var entry : groups.entrySet()) {
                    try {
                        apply(entry.getKey(), entry.getValue(), merge, allowDelete);
                    } catch (BizException e) {
                        errors.add(new ImportResult.RowError(entry.getValue().get(0).row(), e.getLocalizedMessage()));
                        tx.setRollbackOnly();
                        break;
                    }
                }
            });
        }
        return new ImportResult(rows.size(), errors.isEmpty() ? rows.size() : 0, errors);
    }

    private void apply(Key key, List<Change> changes, boolean merge, boolean allowDelete) {
        MesBom old = mapper.lockVersion(key.product(), key.version());
        if (old != null && !merge) throw new BizException("mes.error.bomMergeRequired", key.version());
        if (!permissions.hasPerm(old == null ? "mes:bom:add" : "mes:bom:edit")) {
            throw new BizException("mes.error.bomImportDenied");
        }
        Map<Long, BomItemRequest> items = new LinkedHashMap<>();
        if (old != null) {
            for (MesBomItem i : boms.items(old.getId())) {
                items.put(i.getMaterialId(), new BomItemRequest(i.getMaterialId(), i.getQty(), i.getLossRate(), i.getRefDes(), i.getRemark()));
            }
        }
        Set<Long> seen = new HashSet<>();
        for (Change c : changes) {
            BomImportRow r = c.data();
            if (!seen.add(c.component())) throw new BizException("mes.error.bomRepeated", c.row(), r.componentCode());
            if (Boolean.TRUE.equals(r.remove())) {
                if (!allowDelete || items.remove(c.component()) == null) throw new BizException("mes.error.bomRemove", c.row());
            } else {
                if (r.qty() == null) throw new BizException("mes.error.bomQuantity", c.row());
                items.put(c.component(), new BomItemRequest(c.component(), r.qty(), r.lossRate(), r.refDes(), r.remark()));
            }
        }
        if (items.isEmpty()) throw new BizException("mes.valid.addComponents");
        if (items.size() > 500) throw new BizException("mes.valid.componentsCannotExceedLines");
        if (old == null) {
            boms.create(new BomRequest(key.product(), key.version(), 0, 0, null, List.copyOf(items.values()), null));
        } else {
            boms.replaceComponents(old, List.copyOf(items.values()));
        }
    }
}
