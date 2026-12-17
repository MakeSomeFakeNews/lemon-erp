-- 本位币迁移预检与复核（MySQL 8，只读）。先在同一会话设置 @book_id 为待核对的租户 ID。
-- 未指定时不返回业务记录。先在备份副本执行，迁移后再在目标账套执行；金额按原币、业务方向分别核对。
SELECT tenant_id, code, symbol, status FROM fin_currency WHERE tenant_id = @book_id AND is_base = 1;
SELECT period, status FROM fin_period WHERE tenant_id = @book_id ORDER BY period;
SELECT period, status, COUNT(*) AS vouchers, SUM(total_debit) AS debit, SUM(total_credit) AS credit
FROM fin_voucher WHERE tenant_id = @book_id GROUP BY period, status ORDER BY period, status;
SELECT v.id, v.voucher_no, v.total_debit, v.total_credit, SUM(e.debit) AS debit, SUM(e.credit) AS credit
FROM fin_voucher v LEFT JOIN fin_voucher_entry e ON e.tenant_id = v.tenant_id AND e.voucher_id = v.id
WHERE v.tenant_id = @book_id GROUP BY v.id, v.voucher_no, v.total_debit, v.total_credit
HAVING COUNT(e.id) = 0 OR SUM(e.debit) <> SUM(e.credit)
    OR SUM(e.debit) <> v.total_debit OR SUM(e.credit) <> v.total_credit;
SELECT kind, currency, COUNT(*) AS bills, SUM(amount - settled_amount) AS open_base,
       SUM(amount_fc - settled_fc) AS open_fc, SUM(bad_debt_amount) AS write_off
FROM fin_bill WHERE tenant_id = @book_id GROUP BY kind, currency ORDER BY kind, currency;
SELECT kind, currency, COUNT(*) AS advances, SUM(amount - used_amount) AS open_base, SUM(amount_fc - used_fc) AS open_fc
FROM fin_advance WHERE tenant_id = @book_id GROUP BY kind, currency ORDER BY kind, currency;
SELECT kind, currency, status, COUNT(*) AS docs, SUM(amount) AS amount
FROM fin_settlement WHERE tenant_id = @book_id GROUP BY kind, currency, status ORDER BY kind, currency, status;
SELECT warehouse_id, location_id, material_id, batch_no, qty, frozen_qty
FROM wms_stock WHERE tenant_id = @book_id AND (qty <> 0 OR frozen_qty <> 0)
ORDER BY warehouse_id, location_id, material_id, batch_no;
