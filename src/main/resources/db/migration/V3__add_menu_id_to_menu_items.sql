-- V3__add_menu_id_to_menu_items.sql
ALTER TABLE menu_items ADD COLUMN IF NOT EXISTS menu_id VARCHAR(100);
alter table internet_packages add devices int;