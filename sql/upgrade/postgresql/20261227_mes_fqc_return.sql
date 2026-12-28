-- 成品检验：重复送检、没有对应产品的数量（mes_report_inspection.report_id 可空）；
-- 完工入库单记录之后退料已冲减的材料成本（mes_wo_doc.returned_cost），已有的冲减原来都计入退料前最近的一张完工入库单。可重复执行

ALTER TABLE mes_report_inspection ALTER COLUMN report_id DROP NOT NULL;
COMMENT ON COLUMN mes_report_inspection.report_id IS '末道工序的报工，为空表示重复送检、没有对应的产品';
COMMENT ON COLUMN mes_report_inspection.source_inspection_id IS '重新检验的（返工、复检）：原来的检验单，不再由它放行';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = current_schema() AND table_name = 'mes_wo_doc' AND column_name = 'returned_cost') THEN
        ALTER TABLE mes_wo_doc ADD COLUMN returned_cost DECIMAL(18, 2) DEFAULT NULL;
        UPDATE mes_wo_doc d SET returned_cost = t.amount
        FROM (
            SELECT f.id, SUM(-r.material_cost) AS amount
            FROM mes_wo_doc r
            JOIN mes_wo_doc f ON f.id = (SELECT MAX(x.id) FROM mes_wo_doc x WHERE x.wo_id = r.wo_id AND x.kind = 'FINISH' AND x.id < r.id)
            WHERE r.kind = 'RETURN' AND r.material_cost < 0
            GROUP BY f.id
        ) t
        WHERE t.id = d.id;
    END IF;
END $$;
COMMENT ON COLUMN mes_wo_doc.returned_cost IS '完工入库单：之后退料已冲减的材料成本';
