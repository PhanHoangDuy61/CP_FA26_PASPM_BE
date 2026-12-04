ALTER TABLE layout_placement
    ADD CONSTRAINT uq_layout_placement_block_product UNIQUE(store_id, layout_id, zone, block_no, product_id);

ALTER TABLE layout_placement DROP INDEX uq_layout_placement_product;
