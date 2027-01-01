-- 基础种子数据（字典 / 系统配置类）：由 SeedDataInitializer 在每次启动时按版本幂等执行。
-- seed-version: 2027-01-01.1
-- 说明：本文件只放可在重启时安全重放的基础字典（sys_dict）；院校/招生/录取/资讯等业务数据见 seed-biz.sql。
-- 修改本文件内容时必须同时递增 seed-version 注释值，应用启动时检测到版本变化会重新执行（MERGE 幂等）。

-- 字典（门类 / 省份 / 层次 / 科目 / 专业）
-- [2026 考研大纲资讯补录 END]
-- 字典
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (1,'province','北京','北京',1);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (2,'province','上海','上海',2);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (3,'province','江苏','江苏',3);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (4,'province','浙江','浙江',4);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (5,'province','广东','广东',5);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (6,'province','湖北','湖北',6);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (7,'province','四川','四川',7);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (8,'province','陕西','陕西',8);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (9,'province','山东','山东',9);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (10,'province','湖南','湖南',10);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (11,'level','985','985',1);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (12,'level','211','211',2);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (13,'level','双一流','双一流',3);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (14,'level','普通','普通',4);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (15,'examType','408 统考','408 计算机学科专业基础',1);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (16,'examType','自命题','自命题',2);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (17,'major','081200 计算机科学与技术','081200',1);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (18,'major','085404 计算机技术（专硕）','085404',2);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (19,'major','083500 软件工程','083500',3);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (20,'major','085405 软件工程（专硕）','085405',4);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (21,'major','120502 情报学','120502',5);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (22,'mldm','01 哲学','01',1);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (23,'mldm','02 经济学','02',2);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (24,'mldm','03 法学','03',3);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (25,'mldm','04 教育学','04',4);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (26,'mldm','05 文学','05',5);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (27,'mldm','06 历史学','06',6);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (28,'mldm','07 理学','07',7);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (29,'mldm','08 工学','08',8);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (30,'mldm','09 农学','09',9);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (31,'mldm','10 医学','10',10);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (32,'mldm','11 军事学','11',11);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (33,'mldm','12 管理学','12',12);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (34,'mldm','13 艺术学','13',13);
MERGE INTO sys_dict (id,dict_type,dict_label,dict_value,sort) KEY(id) VALUES (35,'mldm','14 交叉学科','14',14);
