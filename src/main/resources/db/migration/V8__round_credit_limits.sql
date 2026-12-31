-- Round existing approved card limits down to BRL 100 increments only when the outstanding balance fits.
-- Do not modify movements, loan contracts, invoices, or card purchases. A temporarily unrounded limit
-- with outstanding debt above the rounded value is normalized when repayment makes it safe.
update credit_cards c
set limit_cents = (c.limit_cents / 10000) * 10000
where c.limit_cents >= 10000
  and c.limit_cents % 10000 <> 0
  and (c.limit_cents / 10000) * 10000 >= (
      coalesce((select sum(p.amount_cents) from credit_card_purchases p where p.account_id = c.account_id), 0)
      - coalesce((select sum(p.amount_cents) from credit_card_payments p where p.account_id = c.account_id), 0)
  );
