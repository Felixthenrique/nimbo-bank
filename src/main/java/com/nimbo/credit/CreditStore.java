package com.nimbo.credit;

import java.time.Instant;
import java.time.LocalDate;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.nimbo.credit.CreditModels.*;

/** SQL exclusivo do módulo de crédito. O serviço trava a conta antes de consultar/mutar. */
@Repository
class CreditStore {
    private final JdbcTemplate jdbc;
    CreditStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    record StoredCard(UUID id, Instant issuedAt, int limit, boolean locked) {}
    record InvoiceTotals(LocalDate month, long total, long paid, LocalDate lastPaid) {}
    record StoredLoan(UUID id, UUID quoteId, int principal, int months, int rate, int installment,
                      int total, Instant contractedAt) {}
    record StoredInstallment(int number, LocalDate due, int amount, LocalDate paidOn) {}
    record Saved(String hash, String response) {}

    StoredCard card(UUID account) {
        return jdbc.query("select card_id,issued_at,limit_cents,locked from credit_cards where account_id=?",
                (rs,n)->new StoredCard(id(rs,"card_id"), instant(rs,"issued_at"),rs.getInt("limit_cents"),rs.getBoolean("locked")),
                account).stream().findFirst().orElse(null);
    }
    void issue(UUID account, UUID card, Instant now, int limit) {
        jdbc.update("insert into credit_cards(account_id,card_id,issued_at,limit_cents) values (?,?,?,?)",
                account,card,Timestamp.from(now),limit);
    }
    void lockCard(UUID account, boolean locked) {
        jdbc.update("update credit_cards set locked=? where account_id=?",locked,account);
    }
    List<InvoiceTotals> invoices(UUID account) {
        return jdbc.query("""
                with i as (select due_month,sum(i.amount_cents) as total
                    from credit_card_installments i join credit_card_purchases p using(purchase_id)
                    where p.account_id=? group by due_month),
                p as (select due_month,sum(amount_cents) as paid,max(paid_on) as last_paid
                    from credit_card_payments where account_id=? group by due_month)
                select i.due_month,i.total,coalesce(p.paid,0) as paid,p.last_paid
                from i left join p using(due_month) order by due_month
                """, (rs,n)->new InvoiceTotals(date(rs,"due_month"),rs.getLong("total"),rs.getLong("paid"),
                date(rs,"last_paid")),account,account);
    }
    List<PurchaseLine> purchases(UUID account, LocalDate month) {
        return jdbc.query("""
                select p.purchase_id,p.merchant,i.installment_number,p.installment_count,i.amount_cents,p.purchased_at
                from credit_card_installments i join credit_card_purchases p using(purchase_id)
                where p.account_id=? and i.due_month=? order by p.purchased_at,p.purchase_id
                """,(rs,n)->new PurchaseLine(id(rs,"purchase_id"),rs.getString("merchant"),rs.getInt("installment_number"),
                rs.getInt("installment_count"),rs.getInt("amount_cents"),instant(rs,"purchased_at")),account,month);
    }
    void addPurchase(UUID account, CardPurchase purchase, LocalDate firstMonth) {
        jdbc.update("insert into credit_card_purchases values (?,?,?,?,?,?)",purchase.purchaseId(),account,purchase.merchant(),
                purchase.amountCents(),purchase.installments(),Timestamp.from(purchase.purchasedAt()));
        int share = purchase.amountCents()/purchase.installments(), extra = purchase.amountCents()%purchase.installments();
        for (int i=0; i<purchase.installments(); i++) {
            jdbc.update("insert into credit_card_installments values (?,?,?,?)",purchase.purchaseId(),i+1,
                    firstMonth.plusMonths(i),share+(i<extra?1:0));
        }
    }
    void invoicePayment(UUID account, LocalDate month, int amount, LocalDate day, UUID transaction) {
        jdbc.update("insert into credit_card_payments values (?,?,?,?,?,?)",UUID.randomUUID(),account,month,amount,day,transaction);
    }
    void quote(UUID account, Quote quote) {
        jdbc.update("insert into credit_loan_quotes values (?,?,?,?,?,?,?,?)",quote.quoteId(),account,quote.principalCents(),
                quote.months(),quote.rateBps(),quote.installmentCents(),quote.totalCents(),Timestamp.from(quote.expiresAt()));
    }
    Quote quote(UUID account, UUID quote) {
        return jdbc.query("select * from credit_loan_quotes where account_id=? and quote_id=?",
                (rs,n)->new Quote(id(rs,"quote_id"),rs.getInt("principal_cents"),rs.getInt("months"),rs.getInt("rate_bps"),
                        rs.getInt("installment_cents"),rs.getInt("total_cents"),rs.getInt("total_cents")-rs.getInt("principal_cents"),
                        instant(rs,"expires_at"),true),account,quote).stream().findFirst().orElse(null);
    }
    List<StoredLoan> loans(UUID account) {
        return jdbc.query("select * from credit_loans where account_id=? order by contracted_at,loan_id",
                (rs,n)->new StoredLoan(id(rs,"loan_id"),id(rs,"quote_id"),rs.getInt("principal_cents"),rs.getInt("months"),
                        rs.getInt("rate_bps"),rs.getInt("monthly_installment_cents"),rs.getInt("total_cents"),
                        instant(rs,"contracted_at")),account);
    }
    List<StoredInstallment> installments(UUID loan) {
        return jdbc.query("select * from credit_loan_installments where loan_id=? order by installment_number",
                (rs,n)->new StoredInstallment(rs.getInt("installment_number"),date(rs,"due_on"),rs.getInt("amount_cents"),
                        date(rs,"paid_on")),loan);
    }
    void contract(UUID account, UUID loan, Quote quote, Instant time, LocalDate today, UUID transaction) {
        jdbc.update("insert into credit_loans values (?,?,?,?,?,?,?,?,?,?)",loan,quote.quoteId(),account,quote.principalCents(),
                quote.rateBps(),quote.months(),quote.installmentCents(),quote.totalCents(),Timestamp.from(time),transaction);
        for(int i=1;i<=quote.months();i++) {
            jdbc.update("insert into credit_loan_installments(loan_id,installment_number,due_on,amount_cents) values (?,?,?,?)",
                    loan,i,today.plusMonths(i),quote.installmentCents());
        }
    }
    void loanPayment(UUID loan, int number, LocalDate day, UUID transaction) {
        int updated=jdbc.update("""
                update credit_loan_installments set paid_on=?, payment_transaction_id=?
                where loan_id=? and installment_number=? and paid_on is null
                """,day,transaction,loan,number);
        if(updated!=1) throw CreditException.conflict("Installment is already paid.");
    }
    Saved saved(UUID account, UUID key) {
        return jdbc.query("select request_hash,response_json from credit_idempotency where account_id=? and idempotency_key=?",
                (rs,n)->new Saved(rs.getString(1),rs.getString(2)),account,key).stream().findFirst().orElse(null);
    }
    void save(UUID account, UUID key, String hash, String response) {
        jdbc.update("insert into credit_idempotency values (?,?,?,?)",account,key,hash,response);
    }
    private static UUID id(ResultSet rs,String col) throws SQLException { return rs.getObject(col,UUID.class); }
    private static Instant instant(ResultSet rs,String col) throws SQLException { return rs.getTimestamp(col).toInstant(); }
    private static LocalDate date(ResultSet rs,String col) throws SQLException { return rs.getObject(col,LocalDate.class); }
}
