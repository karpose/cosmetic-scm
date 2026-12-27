-- SRM P2 completeness enhancements:
-- 1) po_change supports modifying expected delivery date (old_expected_date / new_expected_date)
-- 2) purchase_rule adds optional strict MOQ / order-multiple enforcement (enforce_supply_term)

ALTER TABLE po_change ADD COLUMN old_expected_date DATE NULL;
ALTER TABLE po_change ADD COLUMN new_expected_date DATE NULL;

ALTER TABLE purchase_rule ADD COLUMN enforce_supply_term BOOLEAN NOT NULL DEFAULT FALSE;
