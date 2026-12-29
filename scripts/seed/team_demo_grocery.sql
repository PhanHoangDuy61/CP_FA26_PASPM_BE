SET NAMES utf8mb4;
-- Fictional demo data made by the PASPM team. Run once on a disposable MySQL 8.4 demo schema after V47.
-- The file refuses to run without a confirmation. Each confirmation is good for one run:
--   mysql --init-command="SET @confirm_demo_seed='YES'" <disposable demo schema> < scripts/seed/team_demo_grocery.sql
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
SELECT 'Team Demo Grocery (fictional)','team-demo-grocery','ACTIVE','FOOD_BEVERAGE'
WHERE @confirm_demo_seed = 'YES';
SET @demo_store = IF(ROW_COUNT() = 1, LAST_INSERT_ID(), NULL);

CREATE TEMPORARY TABLE grocery_products (n INT PRIMARY KEY, category_name VARCHAR(100), title VARCHAR(100), price INT);
INSERT INTO grocery_products VALUES
(1, 'Cà phê', 'Cà phê đen', 11000),
(2, 'Sữa', 'Sữa đặc', 12000),
(3, 'Đồ lạnh', 'Đá viên', 13000),
(4, 'Cà phê', 'Cà phê rang xay', 14000),
(5, 'Bánh', 'Bánh mì', 15000),
(6, 'Đồ phết', 'Mứt dâu', 16000),
(7, 'Trà', 'Trà xanh', 17000),
(8, 'Đồ ăn nhẹ', 'Hạt điều', 18000),
(9, 'Cà phê', 'Cà phê hạt', 19000),
(10, 'Cà phê', 'Cà phê hòa tan', 20000),
(11, 'Cà phê', 'Cà phê phin', 21000),
(12, 'Sữa', 'Sữa tươi', 22000),
(13, 'Sữa', 'Sữa chua', 23000),
(14, 'Sữa', 'Sữa hạt', 24000),
(15, 'Sữa', 'Sữa bột', 25000),
(16, 'Đồ lạnh', 'Đá bào', 26000),
(17, 'Đồ lạnh', 'Kem dừa', 27000),
(18, 'Đồ lạnh', 'Kem đậu xanh', 28000),
(19, 'Đồ lạnh', 'Kem chuối', 29000),
(20, 'Bánh', 'Bánh gạo', 30000),
(21, 'Bánh', 'Bánh quy', 31000),
(22, 'Bánh', 'Bánh dừa', 32000),
(23, 'Bánh', 'Bánh mè', 33000),
(24, 'Đồ phết', 'Mứt cam', 34000),
(25, 'Đồ phết', 'Mứt mận', 35000),
(26, 'Đồ phết', 'Bơ đậu phộng', 36000),
(27, 'Đồ phết', 'Bơ hạt điều', 37000),
(28, 'Trà', 'Trà sen', 38000),
(29, 'Trà', 'Trà gừng', 39000),
(30, 'Trà', 'Trà nhài', 40000),
(31, 'Trà', 'Trà đào', 41000),
(32, 'Đồ ăn nhẹ', 'Hạt bí', 42000),
(33, 'Đồ ăn nhẹ', 'Hạt dẻ', 43000),
(34, 'Đồ ăn nhẹ', 'Đậu rang', 44000),
(35, 'Đồ ăn nhẹ', 'Nho khô', 45000),
(36, 'Gia dụng', 'Nồi lẩu', 300000),
(37, 'Gia dụng', 'Bát sứ', 47000),
(38, 'Gia dụng', 'Đũa tre', 48000),
(39, 'Gia dụng', 'Ly thủy tinh', 49000),
(40, 'Gia dụng', 'Muỗng gỗ', 50000);

INSERT INTO category(store_id,name,status)
SELECT DISTINCT @demo_store, category_name, 'ACTIVE' FROM grocery_products WHERE @demo_store IS NOT NULL;

INSERT INTO product(store_id,category_id,sku,name,name_key,unit,requires_expiry,selling_price,cost_price,status,description)
SELECT @demo_store,c.category_id,CONCAT('SKU-GRO',LPAD(g.n,8,'0')),g.title,LOWER(g.title),'Piece',g.n<36,g.price,g.price*0.6,
       'ACTIVE','Fictional demo data made by the PASPM team'
FROM grocery_products g JOIN category c ON c.store_id=@demo_store AND c.name=g.category_name ORDER BY g.n;

-- Eight triples, two additional coffee pairs, twelve bread and jam pairs, three low-support tea pairs.
-- Jam alone has seventeen more baskets, so only bread -> jam reaches confidence 0.50.
CREATE TEMPORARY TABLE grocery_lines (basket INT, n INT, PRIMARY KEY(basket,n));
INSERT INTO grocery_lines VALUES
(1, 1), (1, 2), (1, 3),
(2, 1), (2, 2), (2, 3),
(3, 1), (3, 2), (3, 3),
(4, 1), (4, 2), (4, 3),
(5, 1), (5, 2), (5, 3),
(6, 1), (6, 2), (6, 3),
(7, 1), (7, 2), (7, 3),
(8, 1), (8, 2), (8, 3),
(9, 1), (9, 2),
(10, 1), (10, 2),
(11, 5), (11, 6),
(12, 5), (12, 6),
(13, 5), (13, 6),
(14, 5), (14, 6),
(15, 5), (15, 6),
(16, 5), (16, 6),
(17, 5), (17, 6),
(18, 5), (18, 6),
(19, 5), (19, 6),
(20, 5), (20, 6),
(21, 5), (21, 6),
(22, 5), (22, 6),
(23, 7), (23, 8),
(24, 7), (24, 8),
(25, 7), (25, 8),
(26, 6),
(27, 6),
(28, 6),
(29, 6),
(30, 6),
(31, 6),
(32, 6),
(33, 6),
(34, 6),
(35, 6),
(36, 6),
(37, 6),
(38, 6),
(39, 6),
(40, 6),
(41, 6),
(42, 6),
(43, 4),
(44, 9),
(45, 10),
(46, 11),
(47, 12),
(48, 13),
(49, 14),
(50, 15),
(51, 16),
(52, 17),
(53, 18),
(54, 19),
(55, 20),
(56, 21),
(57, 22),
(58, 23),
(59, 24),
(60, 25),
(61, 26),
(62, 27),
(63, 28),
(64, 29),
(65, 30),
(66, 31),
(67, 32),
(68, 33),
(69, 34),
(70, 35),
(71, 36),
(72, 37),
(73, 38),
(74, 39),
(75, 40);

INSERT INTO inventory_batch(product_id,batch_code,received_at,initial_quantity,remaining_quantity,status,expiry_date,push_day)
SELECT p.product_id,CONCAT('BATCH-',DATE_FORMAT(CURRENT_DATE - INTERVAL 21 DAY,'%Y%m%d'),'-',RIGHT(p.sku,3)),
       CURRENT_TIMESTAMP - INTERVAL 21 DAY,g.remaining+g.sold,g.remaining,'ACTIVE',
       IF(g.n<36,CURRENT_DATE + INTERVAL IF(g.n=12,2,60) DAY,NULL),
       IF(g.n<36,CURRENT_DATE + INTERVAL IF(g.n=12,-2,53) DAY,NULL)
FROM product p JOIN (
    SELECT n,COUNT(*) sold,CASE n WHEN 36 THEN 300 WHEN 40 THEN 0 ELSE 50 END remaining
    FROM grocery_lines GROUP BY n
) g ON g.n=CAST(RIGHT(p.sku,3) AS UNSIGNED) WHERE p.store_id=@demo_store;

INSERT INTO sales_transaction(store_id,source_system,source_order_id,occurred_at,status,f03_eligible,total_amount,content_sha256)
SELECT @demo_store,'TEAM_DEMO_GROCERY',CONCAT('GROCERY-',l.basket),CURRENT_TIMESTAMP - INTERVAL l.basket HOUR,
       'COMPLETED',TRUE,SUM(g.price),SHA2(CONCAT('team-demo-grocery-',l.basket),256)
FROM grocery_lines l JOIN grocery_products g ON g.n=l.n WHERE @demo_store IS NOT NULL GROUP BY l.basket;

INSERT INTO transaction_item(store_id,transaction_id,product_id,quantity,unit_price,unit_cost)
SELECT t.store_id,t.transaction_id,p.product_id,1,p.selling_price,p.cost_price
FROM sales_transaction t JOIN grocery_lines l ON t.source_order_id=CONCAT('GROCERY-',l.basket)
JOIN product p ON p.store_id=t.store_id AND p.sku=CONCAT('SKU-GRO',LPAD(l.n,8,'0'))
WHERE t.store_id=@demo_store;
DROP TEMPORARY TABLE grocery_lines, grocery_products;
COMMIT;
SET @confirm_demo_seed = NULL, @demo_store = NULL;
