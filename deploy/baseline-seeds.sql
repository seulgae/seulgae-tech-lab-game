SELECT (SELECT count(*) FROM lab.tb_lab_game_rule
        WHERE code IN ('REST_EVERY_SEC', 'REST_HP', 'REST_FATIGUE')) = 3
   AND (SELECT count(*) FROM lab.tb_lab_action_cost
        WHERE code IN ('GAMBLE_BET', 'FISH_CATCH', 'JAVA_ANSWER', 'STOCK_TRADE', 'FURNITURE_PLACE')) = 5
   AND (SELECT count(*) FROM lab.tb_lab_snack WHERE code IN ('LUNCHBOX', 'ENERGY_DRINK')) = 2
   AND EXISTS (SELECT FROM lab.tb_lab_furniture)
   AND EXISTS (SELECT FROM lab.tb_lab_stock)
   AND EXISTS (SELECT FROM lab.tb_lab_rank)
   AND EXISTS (SELECT FROM lab.tb_lab_common_code WHERE code_group = 'COIN_REASON');
