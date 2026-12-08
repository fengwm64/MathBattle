-- Seed 8 rank tiers, all 33 game modes, complete tier mappings (fixing 26,28,29,33), and 5 ranked playlists.

INSERT INTO rank_tier (id, tier_code, tier_name, min_rating, sort_order) VALUES
(1, 'PRESCHOOL', '学龄前', 0.00, 1),
(2, 'GRADE_1',   '一年级', 1100.00, 2),
(3, 'GRADE_2',   '二年级', 1250.00, 3),
(4, 'GRADE_3',   '三年级', 1400.00, 4),
(5, 'GRADE_4',   '四年级', 1550.00, 5),
(6, 'GRADE_5',   '五年级', 1700.00, 6),
(7, 'GRADE_6',   '六年级', 1850.00, 7),
(8, 'APEX',      '巅峰对决', 2000.00, 8);

INSERT INTO game_mode (id, mode_name, description, difficulty, allowed_formats_json, required_capabilities_json, recipe_code, recipe_params_json, min_human_ms, question_count, enabled) VALUES
(1,  '10以内比大小',     '10以内数字的大小比较',         1, '["RELATION"]', '["HANDWRITING_17"]', 'COMPARISON',   '{"variant":"INT","maxVal":10}', 250, 5, 1),
(2,  '整数比大小',       '基础整数的大小比较',           1, '["RELATION"]', '["HANDWRITING_17"]', 'COMPARISON',   '{"variant":"INT","maxVal":1000,"largeMix":true}', 280, 5, 1),
(3,  '五以内加减法',     '五以内数字的加减运算',         1, '["INTEGER"]',  '["HANDWRITING_17"]', 'ADD_SUB',      '{"variant":"BOUNDED","maxSum":5}', 250, 5, 1),
(4,  '十以内加减法',     '十以内数字的加减运算',         1, '["INTEGER"]',  '["HANDWRITING_17"]', 'ADD_SUB',      '{"variant":"BOUNDED","maxSum":10}', 280, 5, 1),
(5,  '五以内比大小',     '五以内数字的大小比较',         1, '["RELATION"]', '["HANDWRITING_17"]', 'COMPARISON',   '{"variant":"INT","maxVal":5}', 250, 5, 1),
(6,  '20以内比大小',     '20以内数字的大小比较',         1, '["RELATION"]', '["HANDWRITING_17"]', 'COMPARISON',   '{"variant":"INT","maxVal":20}', 260, 5, 1),
(7,  '20以内加减法',     '20以内数字的加减运算',         1, '["INTEGER"]',  '["HANDWRITING_17"]', 'ADD_SUB',      '{"variant":"BOUNDED","maxSum":20}', 300, 5, 1),
(8,  '100以内比大小',    '100以内数字的大小比较',        2, '["RELATION"]', '["HANDWRITING_17"]', 'COMPARISON',   '{"variant":"INT","maxVal":100}', 280, 5, 1),
(9,  '100以内加减法',    '100以内数字的加减运算',        2, '["INTEGER"]',  '["HANDWRITING_17"]', 'ADD_SUB',      '{"variant":"BOUNDED","maxSum":100}', 350, 5, 1),
(10, '100以内复杂加减法','含进退位的复杂运算',           3, '["INTEGER"]',  '["HANDWRITING_17"]', 'ADD_SUB',      '{"variant":"CARRY_BORROW_100"}', 400, 5, 1),
(11, '表内乘法',         '乘法口诀表范围内的运算',       2, '["INTEGER"]',  '["HANDWRITING_17"]', 'MUL_DIV',      '{"variant":"TABLE_MUL"}', 300, 5, 1),
(12, '表内除法',         '乘法口诀表范围内的除法',       2, '["INTEGER"]',  '["HANDWRITING_17"]', 'MUL_DIV',      '{"variant":"TABLE_DIV"}', 320, 5, 1),
(13, '万内数比大小',     '五位数以内的数值比较',         2, '["RELATION"]', '["HANDWRITING_17"]', 'COMPARISON',   '{"variant":"INT","maxVal":10000}', 300, 5, 1),
(14, '整千整百加减法',   '整千整百的加减运算',           3, '["INTEGER"]',  '["HANDWRITING_17"]', 'ADD_SUB',      '{"variant":"ROUND_HUNDREDS_THOUSANDS"}', 450, 5, 1),
(15, '有余数除法',       '包含余数的除法运算（求商）',   3, '["INTEGER"]',  '["HANDWRITING_17"]', 'MUL_DIV',      '{"variant":"DIV_REMAINDER"}', 450, 5, 1),
(16, '两三位数加减法',   '多位数的加减运算',             3, '["INTEGER"]',  '["HANDWRITING_17"]', 'ADD_SUB',      '{"variant":"MULTI_DIGIT_2_3"}', 500, 5, 1),
(17, '多位数乘一位数口算','多位乘以个位的快速计算',      3, '["INTEGER"]',  '["HANDWRITING_17"]', 'MUL_DIV',      '{"variant":"MULTI_BY_ONE_MUL"}', 500, 5, 1),
(18, '混合运算',         '加减乘除综合运算',             4, '["INTEGER"]',  '["HANDWRITING_17"]', 'MIXED_AST',    '{}', 550, 5, 1),
(19, '多位数除一位数口算','多位除以个位的快速计算',      3, '["INTEGER"]',  '["HANDWRITING_17"]', 'MUL_DIV',      '{"variant":"MULTI_BY_ONE_DIV"}', 500, 5, 1),
(20, '分数比大小',       '分数形式的大小比较',           4, '["RELATION"]', '["HANDWRITING_17"]', 'COMPARISON',   '{"variant":"FRACTION"}', 400, 5, 1),
(21, '小数比大小',       '小数形式的大小比较',           4, '["RELATION"]', '["HANDWRITING_17"]', 'COMPARISON',   '{"variant":"DECIMAL"}', 350, 5, 1),
(22, '大数的比较与改写', '亿级以内数的比较与单位改写',   4, '["INTEGER","RELATION"]', '["HANDWRITING_17"]', 'LARGE_NUMBER', '{}', 450, 5, 1),
(23, '多位数乘法口算',   '多位乘法的快速心算',           4, '["INTEGER"]',  '["HANDWRITING_17"]', 'MUL_DIV',      '{"variant":"MULTI_DIGIT_MUL"}', 600, 5, 1),
(24, '多位数除法口算',   '多位除法的快速心算',           4, '["INTEGER"]',  '["HANDWRITING_17"]', 'MUL_DIV',      '{"variant":"MULTI_DIGIT_DIV"}', 600, 5, 1),
(25, '分数的简单加减法', '同分母分数加减运算',           4, '["FRACTION","INTEGER"]', '["HANDWRITING_17"]', 'FRACTION', '{"variant":"SAME_DENOM"}', 450, 5, 1),
(26, '小数的简单加减法', '小数点对齐的加减运算',         4, '["INTEGER","FIXED_DIGIT_BLANK","DECIMAL"]', '["HANDWRITING_17"]', 'DECIMAL_PI', '{"variant":"DEC_ADD_SUB"}', 450, 5, 1),
(27, '整数乘除法口算',   '整数乘除快速计算',             5, '["INTEGER"]',  '["HANDWRITING_17"]', 'MUL_DIV',      '{"variant":"INT_MUL_DIV"}', 550, 5, 1),
(28, '小数乘法口算',     '小数乘法快速计算',             5, '["INTEGER","FIXED_DIGIT_BLANK","DECIMAL"]', '["HANDWRITING_17"]', 'DECIMAL_PI', '{"variant":"DEC_MUL"}', 550, 5, 1),
(29, '小数除法口算',     '小数除法快速计算',             5, '["INTEGER","FIXED_DIGIT_BLANK","DECIMAL"]', '["HANDWRITING_17"]', 'DECIMAL_PI', '{"variant":"DEC_DIV"}', 550, 5, 1),
(30, '约分分数与除法',   '分数约分与除法的关系',         5, '["FRACTION"]', '["HANDWRITING_17"]', 'FRACTION',     '{"variant":"SIMPLIFY_DIV"}', 500, 5, 1),
(31, '分数的加减法',     '异分母分数加减运算',           5, '["FRACTION","INTEGER"]', '["HANDWRITING_17"]', 'FRACTION', '{"variant":"UNLIKE_DENOM"}', 600, 5, 1),
(32, '百分数的简单计算', '百分数基础运算',               5, '["INTEGER"]',  '["HANDWRITING_17"]', 'PERCENTAGE',   '{}', 550, 5, 1),
(33, '3.14平方数有关口算','圆周率相关快速计算',          5, '["INTEGER","FIXED_DIGIT_BLANK","DECIMAL"]', '["HANDWRITING_17"]', 'DECIMAL_PI', '{"variant":"PI_SQUARES"}', 550, 5, 1);

INSERT INTO rank_tier_mode (tier_id, mode_id) VALUES
(1, 1), (1, 2), (1, 3),
(2, 3), (2, 4), (2, 5), (2, 6),
(3, 6), (3, 7), (3, 8), (3, 9),
(4, 10), (4, 11), (4, 12), (4, 13), (4, 14),
(5, 15), (5, 16), (5, 17), (5, 18), (5, 19),
(6, 19), (6, 20), (6, 21), (6, 22), (6, 26),
(7, 23), (7, 24), (7, 25), (7, 27), (7, 28), (7, 29),
(8, 27), (8, 30), (8, 31), (8, 32), (8, 33);

INSERT INTO ranked_playlist (id, playlist_code, playlist_name, description, required_capabilities_json, question_count, sort_order, enabled) VALUES
(1, 'P1_STARTER',      'P1 启蒙速算赛场', '20以内加减与基础比大小',         '["HANDWRITING_17"]', 5, 1, 1),
(2, 'P2_FOUNDATION',   'P2 基础进阶赛场', '100以内加减、表内乘除与万内比较','["HANDWRITING_17"]', 5, 2, 1),
(3, 'P3_INTENSIVE',    'P3 综合强化赛场', '整百整千、多位数乘除与混合运算', '["HANDWRITING_17"]', 5, 3, 1),
(4, 'P4_CHALLENGER',   'P4 高阶冲刺赛场', '分数小数比较加减与亿级大数改写', '["HANDWRITING_17"]', 5, 4, 1),
(5, 'P5_APEX',         'P5 巅峰对决赛场', '分数约分、百分数、小数乘除与3.14','["HANDWRITING_17"]', 5, 5, 1);

INSERT INTO ranked_playlist_mode (playlist_id, mode_id) VALUES
(1, 1), (1, 2), (1, 3), (1, 4), (1, 5), (1, 6),
(2, 7), (2, 8), (2, 9), (2, 10), (2, 11), (2, 12), (2, 13),
(3, 14), (3, 15), (3, 16), (3, 17), (3, 18), (3, 19),
(4, 20), (4, 21), (4, 22), (4, 23), (4, 24), (4, 25), (4, 26),
(5, 27), (5, 28), (5, 29), (5, 30), (5, 31), (5, 32), (5, 33);
