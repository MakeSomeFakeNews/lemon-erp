-- MRP 分时段计算：运算记录的时段、结果中需要催交的在途。可重复执行

ALTER TABLE mes_mrp_run ADD COLUMN IF NOT EXISTS bucket VARCHAR(8) NOT NULL DEFAULT 'NONE';
COMMENT ON COLUMN mes_mrp_run.bucket IS '时段 NONE合并计算 DAY按天 WEEK按周';

ALTER TABLE mes_mrp_result ADD COLUMN IF NOT EXISTS late_qty DECIMAL(18, 4) NOT NULL DEFAULT 0;
COMMENT ON COLUMN mes_mrp_result.late_qty IS '晚于需求到货、需要催交的在途（分时段运算），已抵扣净需求';

ALTER TABLE mes_mrp_result ADD COLUMN IF NOT EXISTS late_date DATE DEFAULT NULL;
COMMENT ON COLUMN mes_mrp_result.late_date IS '需催交的在途中最晚的预计到货日期';

ALTER TABLE mes_mrp_result ADD COLUMN IF NOT EXISTS late_docs VARCHAR(255) DEFAULT NULL;
COMMENT ON COLUMN mes_mrp_result.late_docs IS '需催交的采购订单号 / 工单号，逗号分隔';
