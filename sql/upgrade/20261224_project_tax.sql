-- #200 项目税率由应用按销售订单发票类型和租户设置确定，保留历史项目税率。
ALTER TABLE pm_project ALTER COLUMN tax_rate DROP DEFAULT;
