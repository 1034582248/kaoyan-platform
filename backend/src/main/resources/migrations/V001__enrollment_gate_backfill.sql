-- V001 门类回填：按专业代码前 2 位回填 mldm/mlmc（与 MajorEnrollment.GATE_NAMES 同源的 14 个门类，幂等，仅补 NULL）。
-- 原散落在 schema.sql / data.sql 尾部的 10 条回填缺 02/06/09/11 四个门类（审查 P1-7），统一收编到本迁移并补齐。
UPDATE major_enrollment SET mldm='01', mlmc='哲学'     WHERE mldm IS NULL AND major_code LIKE '01%';
UPDATE major_enrollment SET mldm='02', mlmc='经济学'   WHERE mldm IS NULL AND major_code LIKE '02%';
UPDATE major_enrollment SET mldm='03', mlmc='法学'     WHERE mldm IS NULL AND major_code LIKE '03%';
UPDATE major_enrollment SET mldm='04', mlmc='教育学'   WHERE mldm IS NULL AND major_code LIKE '04%';
UPDATE major_enrollment SET mldm='05', mlmc='文学'     WHERE mldm IS NULL AND major_code LIKE '05%';
UPDATE major_enrollment SET mldm='06', mlmc='历史学'   WHERE mldm IS NULL AND major_code LIKE '06%';
UPDATE major_enrollment SET mldm='07', mlmc='理学'     WHERE mldm IS NULL AND major_code LIKE '07%';
UPDATE major_enrollment SET mldm='08', mlmc='工学'     WHERE mldm IS NULL AND major_code LIKE '08%';
UPDATE major_enrollment SET mldm='09', mlmc='农学'     WHERE mldm IS NULL AND major_code LIKE '09%';
UPDATE major_enrollment SET mldm='10', mlmc='医学'     WHERE mldm IS NULL AND major_code LIKE '10%';
UPDATE major_enrollment SET mldm='11', mlmc='军事学'   WHERE mldm IS NULL AND major_code LIKE '11%';
UPDATE major_enrollment SET mldm='12', mlmc='管理学'   WHERE mldm IS NULL AND major_code LIKE '12%';
UPDATE major_enrollment SET mldm='13', mlmc='艺术学'   WHERE mldm IS NULL AND major_code LIKE '13%';
UPDATE major_enrollment SET mldm='14', mlmc='交叉学科' WHERE mldm IS NULL AND major_code LIKE '14%';
