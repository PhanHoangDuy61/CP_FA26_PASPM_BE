-- Phase 3 shared layout allowances. Each new layout receives its own independent budget.
-- The previous profile settings still describe legacy layouts.
INSERT INTO system_configuration (config_key, config_value, config_version)
VALUES ('LAYOUT_CAPACITY_POLICY',
    '{"totalPlacements":77,"sections":{"EXPIRY":{"maxBlocks":1,"maxPlacements":8},"SEASONAL":{"maxBlocks":1,"maxPlacements":8},"BANNER":{"maxBlocks":5,"maxPlacements":5},"BUNDLE":{"maxBlocks":6,"maxPlacements":24},"CROSS_SELL":{"maxBlocks":3,"maxPlacements":12},"FBT":{"maxBlocks":3,"maxPlacements":12},"PROMOTION":{"maxBlocks":6,"maxPlacements":24}}}',
    1);
