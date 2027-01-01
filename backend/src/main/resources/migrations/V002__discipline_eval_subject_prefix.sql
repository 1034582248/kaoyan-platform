-- V002 学科评估历史纯档位补学科前缀：仅对白名单档位（第四轮评估计算机科学与技术 0812 的 A+~C-）加 0812: 前缀，
-- 不再对任意非计算机纯值误标（审查 P3-3）。已带学科前缀（0812:A+ / 多学科分号格式）的行不匹配，幂等。
UPDATE school_info SET discipline_eval = CONCAT('0812:', discipline_eval)
WHERE discipline_eval IN ('A+','A','A-','B+','B','B-','C+','C','C-');
