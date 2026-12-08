-- =====================================================================
-- 家教平台 · 并发控制与索引优化迁移脚本
-- 日期：2026-12-08
-- 适用库：jiajiaoyuyueguanli
-- 执行前务必先备份：mysqldump -uroot -p jiajiaoyuyueguanli > backup_before_migration.sql
-- =====================================================================

-- ---------------------------------------------------------------------
-- 一、预约表：清理重复数据（唯一索引的前置条件）
-- 这一步会物理删除历史重复预约单，只保留 id 最小的一条。
-- 先查后删，确认无误再执行 DELETE。
-- ---------------------------------------------------------------------

-- 1.1 先看有哪些重复（预期命中 (jiaoshi_id=1,yonghu_id=1,types=104) 和 (2,3,101) 两组）
SELECT jiaoshi_id, yonghu_id, jiaoshi_yuyue_types, COUNT(*) AS cnt, MIN(id) AS keep_id
FROM jiaoshi_yuyue
GROUP BY jiaoshi_id, yonghu_id, jiaoshi_yuyue_types
HAVING COUNT(*) > 1;

-- 1.2 删除重复，保留 id 最小的一条
DELETE t1 FROM jiaoshi_yuyue t1
INNER JOIN jiaoshi_yuyue t2
    ON  t1.jiaoshi_id           = t2.jiaoshi_id
    AND t1.yonghu_id            = t2.yonghu_id
    AND t1.jiaoshi_yuyue_types  = t2.jiaoshi_yuyue_types
    AND t1.id > t2.id;

-- 1.3 复查，应返回空结果
SELECT jiaoshi_id, yonghu_id, jiaoshi_yuyue_types, COUNT(*) AS cnt
FROM jiaoshi_yuyue
GROUP BY jiaoshi_id, yonghu_id, jiaoshi_yuyue_types
HAVING COUNT(*) > 1;

-- ---------------------------------------------------------------------
-- 二、加唯一索引：并发重复预约的最终兜底
--
-- 应用层的"先查再插"在并发下存在竞态：两个请求同时查到"没有重复"，
-- 然后都执行 INSERT。唯一索引把这条规则下沉到数据库，
-- 保证同一教师 + 同一用户 + 同一预约状态只可能有一条记录。
--
-- 注意：MySQL 的唯一索引允许多个 NULL 值。本表 jiaoshi_yuyue_types
-- 在取消时会被置为 102（不是 NULL），因此不受影响；
-- 如果将来允许 types 为 NULL，需要额外处理。
-- ---------------------------------------------------------------------
ALTER TABLE jiaoshi_yuyue
    ADD UNIQUE KEY uk_jiaoshi_yonghu_types (jiaoshi_id, yonghu_id, jiaoshi_yuyue_types);

-- ---------------------------------------------------------------------
-- 三、查询索引
-- ---------------------------------------------------------------------

-- 3.1 预约表：用户查"我的预约"、教师查"我的接单"
--     两条业务 SQL 都是 WHERE yonghu_id = ? AND types IN (...)
--     以及 WHERE jiaoshi_id = ? AND types IN (...)，走联合索引可以避免回表前的全表扫描
ALTER TABLE jiaoshi_yuyue
    ADD INDEX idx_yonghu_types (yonghu_id, jiaoshi_yuyue_types);

ALTER TABLE jiaoshi_yuyue
    ADD INDEX idx_jiaoshi_types (jiaoshi_id, jiaoshi_yuyue_types);

-- 3.2 教师表：首页列表按类型筛选、按价格排序
--     遵守最左前缀：(jiaoshi_types, jiaoshi_mone) 可以同时支撑
--     "按类型筛选 + 按价格排序" 和 "只按类型筛选" 两种查询
ALTER TABLE jiaoshi
    ADD INDEX idx_types_mone (jiaoshi_types, jiaoshi_mone);

-- 3.3 教师表：逻辑删除过滤
--     MyBatis-Plus 的逻辑删除会给每条查询拼上 jiaoshi_delete = 0
ALTER TABLE jiaoshi
    ADD INDEX idx_delete (jiaoshi_delete);

-- ---------------------------------------------------------------------
-- 四、验证
-- ---------------------------------------------------------------------

-- 4.1 看索引是否生效
SHOW INDEX FROM jiaoshi_yuyue;
SHOW INDEX FROM jiaoshi;

-- 4.2 用 EXPLAIN 验证关键查询走了索引
--     type 应为 ref/range，key 应命中 idx_jiaoshi_types，不能是 ALL
EXPLAIN SELECT * FROM jiaoshi_yuyue
WHERE jiaoshi_id = 1 AND jiaoshi_yuyue_types IN (1, 2);

EXPLAIN SELECT * FROM jiaoshi
WHERE jiaoshi_types = 1 AND jiaoshi_delete = 0
ORDER BY jiaoshi_mone ASC;

-- ---------------------------------------------------------------------
-- 五、回滚（如需撤销）
-- ---------------------------------------------------------------------
-- ALTER TABLE jiaoshi_yuyue DROP INDEX uk_jiaoshi_yonghu_types;
-- ALTER TABLE jiaoshi_yuyue DROP INDEX idx_yonghu_types;
-- ALTER TABLE jiaoshi_yuyue DROP INDEX idx_jiaoshi_types;
-- ALTER TABLE jiaoshi        DROP INDEX idx_types_mone;
-- ALTER TABLE jiaoshi        DROP INDEX idx_delete;
