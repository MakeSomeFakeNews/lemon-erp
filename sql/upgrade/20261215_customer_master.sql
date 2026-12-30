-- ====================================================
-- 统一客户基础档案（issue #158）：客户的基本信息只保存在客户主数据 scm_customer（「供应链 → 往来单位 → 客户」），
-- CRM 客户（crm_customer）只保存负责人、行业、来源、阶段、跟进时间等经营信息。可重复执行，与其他脚本没有依赖
-- 1. 客户资料增加网站（scm_customer.website），CRM 的地区、网站合并回客户资料：客户资料为空而 CRM 有值的取 CRM 的值，
--    两边都有且不同时以客户资料为准（CRM 中的值不再保留）；然后删除 crm_customer.region / website
-- 2. 客户资料的联系人即 CRM 的首要联系人（crm_contact.is_primary）：
--    a. 客户资料没有联系人、CRM 有首要联系人的，取首要联系人的姓名和电话；
--    b. 客户资料有联系人没有电话、CRM 有同名联系人且有电话的，取该联系人的电话；
--    c. 客户资料有联系人的，CRM 中同名的联系人设为首要（客户资料有电话时以客户资料的电话为准），
--       没有同名联系人的新建一个首要联系人；原来的首要联系人保留为普通联系人
-- ====================================================
SET NAMES utf8mb4;

-- ---------------------------------------------------- 1. 地区、网站

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scm_customer' AND COLUMN_NAME = 'website');
SET @s = IF(@c = 0, 'ALTER TABLE scm_customer ADD COLUMN website VARCHAR(128) DEFAULT NULL COMMENT ''网站'' AFTER tax_no', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_customer' AND COLUMN_NAME = 'region');
SET @s = IF(@c > 0, 'UPDATE scm_customer c JOIN crm_customer x ON x.customer_id = c.id AND x.tenant_id = c.tenant_id
    SET c.region = TRIM(x.region), c.update_time = NOW()
    WHERE (c.region IS NULL OR c.region = '''') AND x.region IS NOT NULL AND TRIM(x.region) <> ''''', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @s = IF(@c > 0, 'ALTER TABLE crm_customer DROP COLUMN region', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'crm_customer' AND COLUMN_NAME = 'website');
SET @s = IF(@c > 0, 'UPDATE scm_customer c JOIN crm_customer x ON x.customer_id = c.id AND x.tenant_id = c.tenant_id
    SET c.website = TRIM(x.website), c.update_time = NOW()
    WHERE (c.website IS NULL OR c.website = '''') AND x.website IS NOT NULL AND TRIM(x.website) <> ''''', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @s = IF(@c > 0, 'ALTER TABLE crm_customer DROP COLUMN website', 'SELECT 1');
PREPARE stmt FROM @s;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 注释与新版 init.sql 一致
ALTER TABLE scm_customer
    MODIFY COLUMN contact VARCHAR(64) DEFAULT NULL COMMENT '联系人：即 CRM 的首要联系人（crm_contact.is_primary），两边修改时同步',
    MODIFY COLUMN phone VARCHAR(32) DEFAULT NULL COMMENT '联系电话：首要联系人的电话',
    MODIFY COLUMN region VARCHAR(128) DEFAULT NULL COMMENT '区域(业务字典 scm_region)，经销商为授权区域；CRM 客户的地区也是此列，进销存报表、多维分析按区域汇总',
    COMMENT = '客户（客户主数据：往来单位与 CRM 共用，CRM 的经营信息在 crm_customer）';
ALTER TABLE crm_customer COMMENT = '客户经营信息（编码、名称、联系人、地址、地区、税号、网站等基本信息只在客户主数据 scm_customer）';
ALTER TABLE crm_contact
    MODIFY COLUMN is_primary TINYINT NOT NULL DEFAULT 0 COMMENT '是否首要联系人：每个客户一个，姓名、电话与客户资料的联系人、联系电话（scm_customer.contact / phone）同步';

-- ---------------------------------------------------- 2. 联系人

-- 去掉首尾空格后按姓名对应（程序保存时同样去掉）
UPDATE scm_customer SET contact = TRIM(contact) WHERE contact IS NOT NULL AND contact <> TRIM(contact);

-- a. 客户资料没有联系人：取 CRM 的首要联系人（每个客户只有一个首要联系人，有多个时取最早的）
DROP TABLE IF EXISTS tmp_customer_primary;
CREATE TABLE tmp_customer_primary AS
SELECT ct.customer_id, MIN(ct.id) AS contact_id
FROM crm_contact ct
JOIN scm_customer c ON c.id = ct.customer_id AND c.tenant_id = ct.tenant_id
WHERE ct.is_primary = 1 AND (c.contact IS NULL OR TRIM(c.contact) = '')
GROUP BY ct.customer_id;

UPDATE scm_customer c
JOIN tmp_customer_primary t ON t.customer_id = c.id
JOIN crm_contact ct ON ct.id = t.contact_id
SET c.contact = ct.name,
    c.phone = CASE WHEN c.phone IS NULL OR TRIM(c.phone) = '' THEN ct.phone ELSE c.phone END,
    c.update_time = NOW();

DROP TABLE IF EXISTS tmp_customer_primary;

-- b. 客户资料有联系人、没有电话：取同名联系人的电话（有多个同名的取首要的，再取最早的）
DROP TABLE IF EXISTS tmp_customer_phone;
CREATE TABLE tmp_customer_phone AS
SELECT ct.customer_id, COALESCE(MAX(CASE WHEN ct.is_primary = 1 THEN ct.id END), MIN(ct.id)) AS contact_id
FROM crm_contact ct
JOIN scm_customer c ON c.id = ct.customer_id AND c.tenant_id = ct.tenant_id AND ct.name = c.contact
WHERE (c.phone IS NULL OR TRIM(c.phone) = '') AND ct.phone IS NOT NULL AND TRIM(ct.phone) <> ''
GROUP BY ct.customer_id;

UPDATE scm_customer c
JOIN tmp_customer_phone t ON t.customer_id = c.id
JOIN crm_contact ct ON ct.id = t.contact_id
SET c.phone = ct.phone, c.update_time = NOW();

DROP TABLE IF EXISTS tmp_customer_phone;

-- c. 同名联系人设为首要，其余取消首要；客户资料有电话的以它为准
DROP TABLE IF EXISTS tmp_customer_same;
CREATE TABLE tmp_customer_same AS
SELECT ct.customer_id, COALESCE(MAX(CASE WHEN ct.is_primary = 1 THEN ct.id END), MIN(ct.id)) AS contact_id
FROM crm_contact ct
JOIN scm_customer c ON c.id = ct.customer_id AND c.tenant_id = ct.tenant_id AND ct.name = c.contact
GROUP BY ct.customer_id;

UPDATE crm_contact ct
JOIN tmp_customer_same t ON t.customer_id = ct.customer_id
SET ct.is_primary = 0, ct.update_time = NOW()
WHERE ct.id <> t.contact_id AND ct.is_primary = 1;

UPDATE crm_contact ct
JOIN tmp_customer_same t ON t.contact_id = ct.id
JOIN scm_customer c ON c.id = ct.customer_id
SET ct.is_primary = 1,
    ct.phone = CASE WHEN c.phone IS NULL OR TRIM(c.phone) = '' THEN ct.phone ELSE c.phone END,
    ct.update_time = NOW()
WHERE ct.is_primary = 0 OR NOT (ct.phone <=> c.phone);

DROP TABLE IF EXISTS tmp_customer_same;

-- 没有同名联系人：原首要联系人取消首要，新建首要联系人
DROP TABLE IF EXISTS tmp_customer_new;
CREATE TABLE tmp_customer_new AS
SELECT c.tenant_id, c.id AS customer_id, TRIM(c.contact) AS name, NULLIF(TRIM(c.phone), '') AS phone
FROM scm_customer c
WHERE c.contact IS NOT NULL AND TRIM(c.contact) <> ''
  AND NOT EXISTS (SELECT 1 FROM crm_contact ct WHERE ct.customer_id = c.id AND ct.tenant_id = c.tenant_id AND ct.name = c.contact);

UPDATE crm_contact ct
JOIN tmp_customer_new t ON t.customer_id = ct.customer_id AND t.tenant_id = ct.tenant_id
SET ct.is_primary = 0, ct.update_time = NOW()
WHERE ct.is_primary = 1;

INSERT INTO crm_contact (tenant_id, customer_id, name, phone, is_primary, create_time, update_time)
SELECT t.tenant_id, t.customer_id, t.name, t.phone, 1, NOW(), NOW()
FROM tmp_customer_new t
WHERE NOT EXISTS (SELECT 1 FROM crm_contact ct WHERE ct.customer_id = t.customer_id AND ct.tenant_id = t.tenant_id AND ct.name = t.name);

DROP TABLE IF EXISTS tmp_customer_new;
