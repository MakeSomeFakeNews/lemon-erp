-- 自提 / 自送允许无运单号发货，保留各租户现有的显示名称及启停设置。
SET NAMES utf8mb4;
UPDATE sys_dict_data SET builtin = 1
WHERE dict_type = 'scm_carrier' AND dict_value = 'SELF' AND builtin = 0;
