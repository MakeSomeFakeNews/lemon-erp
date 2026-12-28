-- 成品检验：重复送检、没有对应产品的数量（mes_report_inspection.report_id 可空）；
-- 完工入库单记录之后退料已冲减的材料成本（mes_wo_doc.returned_cost），已有的冲减原来都计入退料前最近的一张完工入库单。可重复执行

ALTER TABLE mes_report_inspection
    MODIFY COLUMN report_id BIGINT DEFAULT NULL COMMENT '末道工序的报工，为空表示重复送检、没有对应的产品',
    MODIFY COLUMN source_inspection_id BIGINT DEFAULT NULL COMMENT '重新检验的（返工、复检）：原来的检验单，不再由它放行';

SET @added = (SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'mes_wo_doc' AND column_name = 'returned_cost');
SET @ddl = IF(@added > 0, 'SELECT 1',
    'ALTER TABLE mes_wo_doc ADD COLUMN returned_cost DECIMAL(18, 2) DEFAULT NULL COMMENT ''完工入库单：之后退料已冲减的材料成本'' AFTER stock_cost_adjust');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 只在新增列时回填
UPDATE mes_wo_doc d JOIN (
    SELECT f.id, SUM(-r.material_cost) AS amount
    FROM mes_wo_doc r
    JOIN mes_wo_doc f ON f.id = (SELECT MAX(x.id) FROM mes_wo_doc x WHERE x.wo_id = r.wo_id AND x.kind = 'FINISH' AND x.id < r.id)
    WHERE r.kind = 'RETURN' AND r.material_cost < 0
    GROUP BY f.id
) t ON t.id = d.id
SET d.returned_cost = t.amount
WHERE @added = 0;
