SET NAMES utf8mb4;
-- Fictional demo data made by the PASPM team. Run once on a disposable MySQL 8.4 demo schema after V45.
-- The file refuses to run without a confirmation. Each confirmation is good for one run:
--   mysql --init-command="SET @confirm_demo_seed='YES'" <disposable demo schema> < scripts/seed/team_demo_electronics.sql
-- Do not use --force. A duplicate slug aborts the run, and even with --force no existing Store changes.
-- Assign staff through System Admin. The script creates no credentials or manual priority edits.
SET @demo_seed_guard = IF(COALESCE(@confirm_demo_seed, '') = 'YES', 'DO 0',
    'SELECT * FROM `Refused, first run SET @confirm_demo_seed = ''YES''`');
PREPARE demo_seed_guard FROM @demo_seed_guard;
EXECUTE demo_seed_guard;
DEALLOCATE PREPARE demo_seed_guard;

START TRANSACTION;
-- @demo_store is NULL when no Store was created: LAST_INSERT_ID() alone would still name a row of an earlier INSERT.
-- Keep the next two statements together, without a comment between them: the mysql client sends comments to the
-- server and ROW_COUNT() would then describe the comment.
INSERT INTO store(name,slug,status,industry)
SELECT 'Team Demo Electronics (fictional)','team-demo-electronics','ACTIVE','ELECTRONICS'
WHERE @confirm_demo_seed = 'YES';
SET @demo_store = IF(ROW_COUNT() = 1, LAST_INSERT_ID(), NULL);

INSERT INTO product(store_id,sku,name,name_key,unit,requires_expiry,selling_price,cost_price,status,description)
SELECT @demo_store, sku, title, LOWER(title), 'Piece', FALSE, price, cost, 'ACTIVE',
       'Fictional demo data made by the PASPM team'
FROM (
    SELECT 'SKU-DEMO0000001' sku, 'Arc Desk Lamp' title, 420000 price, 270000 cost
    UNION ALL SELECT 'SKU-DEMO0000002','Pebble USB Hub',260000,170000
    UNION ALL SELECT 'SKU-DEMO0000003','Orbit Headphones',650000,390000
    UNION ALL SELECT 'SKU-DEMO0000004','Reed Keyboard',580000,370000
) AS catalogue;

INSERT INTO inventory_batch(product_id,batch_code,received_at,initial_quantity,remaining_quantity,status)
SELECT product_id, CONCAT('BATCH-',DATE_FORMAT(CURRENT_DATE - INTERVAL 21 DAY,'%Y%m%d'),'-',RIGHT(sku,3)),
       CURRENT_TIMESTAMP - INTERVAL 21 DAY,
       CASE RIGHT(sku,1) WHEN '1' THEN 52 WHEN '2' THEN 36 WHEN '3' THEN 3 ELSE 15 END,
       CASE RIGHT(sku,1) WHEN '1' THEN 40 WHEN '2' THEN 30 WHEN '3' THEN 0 ELSE 15 END, 'ACTIVE'
FROM product WHERE store_id=@demo_store;

INSERT INTO sales_transaction(store_id,source_system,source_order_id,occurred_at,status,f03_eligible,total_amount,content_sha256)
SELECT @demo_store,'TEAM_DEMO_ELECTRONICS',CONCAT('DEMO-',n),CURRENT_TIMESTAMP - INTERVAL n DAY,
       'COMPLETED',TRUE,1100000 + IF(n<=3,650000,0),SHA2(CONCAT('team-demo-electronics-',n),256)
FROM (SELECT 1 n UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6) orders;

INSERT INTO transaction_item(store_id,transaction_id,product_id,quantity,unit_price,unit_cost)
SELECT t.store_id,t.transaction_id,p.product_id,IF(RIGHT(p.sku,1)='1',2,1),p.selling_price,p.cost_price
FROM sales_transaction t JOIN product p ON p.store_id=t.store_id
WHERE t.store_id=@demo_store AND (RIGHT(p.sku,1) IN ('1','2') OR (RIGHT(p.sku,1)='3' AND t.total_amount=1750000));
COMMIT;
SET @confirm_demo_seed = NULL, @demo_store = NULL;
