SET NAMES utf8mb4;
-- Fictional demo data made by the PASPM team. Run once on a disposable MySQL 8.4 demo schema after V45.
-- The file refuses to run without a confirmation. Each confirmation is good for one run:
--   mysql --init-command="SET @confirm_demo_seed='YES'" <disposable demo schema> < scripts/seed/team_demo_beauty.sql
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
INSERT INTO store(name,slug,status,industry,address,phone)
SELECT 'Team Demo Beauty (fictional)','team-demo-beauty','ACTIVE','COSMETICS','24 Fictional Lane, Demo City','0000000000'
WHERE @confirm_demo_seed = 'YES';
SET @demo_store = IF(ROW_COUNT() = 1, LAST_INSERT_ID(), NULL);

CREATE TEMPORARY TABLE beauty_items(n INT PRIMARY KEY, category_name VARCHAR(60), title VARCHAR(100));
INSERT INTO beauty_items VALUES
(1,'Skin','Rose mist'),
(2,'Skin','Citrus toner'),
(3,'Skin','Clay mask'),
(4,'Skin','Aloe cleanser'),
(5,'Skin','Berry scrub'),
(6,'Skin','Dew serum'),
(7,'Hair','Mint shampoo'),
(8,'Hair','Cocoa conditioner'),
(9,'Hair','Silk oil'),
(10,'Hair','Rice rinse'),
(11,'Hair','Curl cream'),
(12,'Hair','Soft hair mask'),
(13,'Lips','Peach balm'),
(14,'Lips','Cherry tint'),
(15,'Lips','Petal gloss'),
(16,'Lips','Coral lipstick'),
(17,'Lips','Plum stain'),
(18,'Lips','Lemon butter'),
(19,'Tools','Bamboo comb'),
(20,'Tools','Satin ribbon'),
(21,'Tools','Travel pouch'),
(22,'Tools','Powder brush'),
(23,'Tools','Cotton pads'),
(24,'Tools','Pocket mirror');
INSERT INTO category(store_id,name,status)
SELECT DISTINCT @demo_store,category_name,'ACTIVE' FROM beauty_items WHERE @demo_store IS NOT NULL;

INSERT INTO product(store_id,category_id,sku,name,name_key,unit,requires_expiry,selling_price,cost_price,status,description)
SELECT @demo_store,c.category_id,CONCAT('SKU-BTY',LPAD(i.n,8,'0')),title,LOWER(title),'Piece',n<=18,
       50000+n*3000,30000,'ACTIVE','Fictional demo data made by the PASPM team'
FROM beauty_items i JOIN category c ON c.store_id=@demo_store AND c.name=i.category_name ORDER BY i.n;

INSERT INTO inventory_batch(product_id,batch_code,received_at,initial_quantity,remaining_quantity,status,expiry_date,push_day)
SELECT product_id, CONCAT('BATCH-',DATE_FORMAT(CURRENT_DATE - INTERVAL 7 DAY,'%Y%m%d'),'-',LPAD(n,3,'0')),
       CURRENT_TIMESTAMP - INTERVAL 7 DAY,24,24,'ACTIVE',
       IF(n<=18,CURRENT_DATE + INTERVAL IF(n IN (1,7,13),5,180) DAY,NULL),
       IF(n<=18,CURRENT_DATE + INTERVAL IF(n IN (1,7,13),-1,150) DAY,NULL)
FROM product p JOIN beauty_items i ON p.name=i.title WHERE p.store_id=@demo_store;

-- An inactive, credential-free author satisfies the season audit references.
INSERT INTO app_user(store_id,role_id,email,name,status)
SELECT @demo_store,role_id,CONCAT('beauty-',@demo_store,'@example.invalid'),'Team demo author','INACTIVE'
FROM role WHERE code='MERCHANDISER' AND @demo_store IS NOT NULL;
INSERT INTO season(store_id,name,start_date,end_date,weight,created_by,updated_by)
SELECT @demo_store,'Demo collection',CURRENT_DATE - INTERVAL 7 DAY,CURRENT_DATE + INTERVAL 14 DAY,1,user_id,user_id
FROM app_user WHERE store_id=@demo_store;
INSERT INTO product_season(store_id,season_id,product_id,assigned_by)
SELECT s.store_id,s.season_id,p.product_id,s.created_by FROM season s JOIN product p USING(store_id)
WHERE s.store_id=@demo_store AND RIGHT(p.sku,2) IN ('02','08','14','19');
DROP TEMPORARY TABLE beauty_items;
COMMIT;
SET @confirm_demo_seed = NULL, @demo_store = NULL;
