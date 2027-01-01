-- An anticipation line must refer to an installment owned by the same account.
-- Preserve the existing foreign key to (purchase_id, installment_number).
alter table credit_card_purchases
    add constraint credit_card_purchases_account_purchase_unique unique (account_id, purchase_id);

alter table credit_card_anticipation_lines
    add constraint credit_anticipation_purchase_owner_fk foreign key (account_id, purchase_id)
    references credit_card_purchases(account_id, purchase_id);
