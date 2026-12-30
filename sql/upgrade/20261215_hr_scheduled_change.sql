-- ====================================================
-- 人事异动预约生效（issue #159）。可重复执行，与其他脚本没有依赖
-- 转正、调岗、离职的生效日期在今天之后时记为「待生效」（hr_employee_change.status = PENDING），员工档案不变，
-- 到生效日期由定时任务「人事异动到期生效」（hr.changeApply，后端启动时自动登记）生效。
-- 1. 人事异动状态增加 PENDING（列注释）和按状态、生效日期的索引（定时任务查询到期的待生效异动）
-- 2. 系统字典「审批状态」（sys_approve_status）增加「待生效」
-- 已有的异动都已生效，不需要换算。升级后清空「字典数据」缓存（dict:*）
-- ====================================================
SET NAMES utf8mb4;

-- ---------------------------------------------------- 1. 人事异动状态与索引

ALTER TABLE hr_employee_change MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'DONE'
    COMMENT '状态 DONE已生效 PENDING待生效（生效日期在今天之后，到期由定时任务生效） APPROVING审批中 REJECTED已拒绝 CANCELED已撤回';

SET @c = (SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'hr_employee_change' AND INDEX_NAME = 'idx_change_status');
SET @s = IF(@c = 0, 'ALTER TABLE hr_employee_change ADD KEY idx_change_status (status, change_date)', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------- 2. 字典「审批状态」增加「待生效」（系统字典，只有平台一份）

INSERT INTO sys_dict_data (tenant_id, dict_type, dict_label, dict_value, tag_color, sort, status, builtin, create_time, update_time)
SELECT 1, 'sys_approve_status', '待生效', 'PENDING', 'orange', 7, 1, 1, NOW(), NOW()
FROM (SELECT 1 AS x) g
WHERE NOT EXISTS (SELECT 1 FROM sys_dict_data d WHERE d.dict_type = 'sys_approve_status' AND d.dict_value = 'PENDING' AND d.tenant_id = 1);
