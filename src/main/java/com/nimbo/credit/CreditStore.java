package com.nimbo.credit;

import java.time.Instant;
import java.time.LocalDate;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.nimbo.credit.CreditModels.*;

/** SQL confined to the credit module. The service locks the account before reading or mutating credit records. */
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
    void updateLimit(UUID account, int limitCents) {
        jdbc.update("update credit_cards set limit_cents=? where account_id=?",limitCents,account);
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
    CatalogItem catalogItem(UUID catalogId) {
        return jdbc.query("select * from credit_purchase_catalog where catalog_id=?",this::readCatalog,catalogId)
                .stream().findFirst().orElse(null);
    }
    CatalogItem randomCatalogItem(UUID exclude, int availableLimit) {
        List<CatalogItem> items=exclude==null
                ? jdbc.query("select * from credit_purchase_catalog where amount_cents<=? order by random() limit 1",this::readCatalog,availableLimit)
                : jdbc.query("select * from credit_purchase_catalog where amount_cents<=? order by (catalog_id=?) asc,random() limit 1",
                             this::readCatalog,availableLimit,exclude);
        return items.stream().findFirst().orElse(null);
    }
    private CatalogItem readCatalog(ResultSet rs,int row) throws SQLException {
        return new CatalogItem(id(rs,"catalog_id"),rs.getString("item_name"),rs.getString("merchant"),
                rs.getString("category"),rs.getString("story"),rs.getInt("amount_cents"),rs.getInt("max_installments"));
    }

    /** Fetch all invoice lines in one account-scoped query, preserving the order within each invoice. */
    Map<LocalDate,List<PurchaseLine>> purchasesByMonth(UUID account) {
        return jdbc.query("""
                select i.due_month,p.purchase_id,p.merchant,i.installment_number,p.installment_count,i.amount_cents,
                       p.purchased_at,p.catalog_id,c.item_name
                from credit_card_installments i join credit_card_purchases p using(purchase_id)
                left join credit_purchase_catalog c on p.catalog_id=c.catalog_id
                where p.account_id=? order by i.due_month,p.purchased_at,p.purchase_id
                """,rs->{
            Map<LocalDate,List<PurchaseLine>> byMonth=new HashMap<>();
            while(rs.next()) {
                PurchaseLine line=new PurchaseLine(id(rs,"purchase_id"),rs.getString("merchant"),rs.getInt("installment_number"),
                        rs.getInt("installment_count"),rs.getInt("amount_cents"),instant(rs,"purchased_at"),
                        id(rs,"catalog_id"),rs.getString("item_name"));
                byMonth.computeIfAbsent(date(rs,"due_month"),ignored->new ArrayList<>()).add(line);
            }
            return byMonth;
        },account);
    }
    void addPurchase(UUID account, CardPurchase purchase, LocalDate firstMonth) {
        jdbc.update("""
                insert into credit_card_purchases(purchase_id,account_id,merchant,amount_cents,installment_count,purchased_at,catalog_id)
                values (?,?,?,?,?,?,?)
                """,purchase.purchaseId(),account,purchase.merchant(),purchase.amountCents(),purchase.installments(),
                Timestamp.from(purchase.purchasedAt()),purchase.catalogId());
        int share = purchase.amountCents()/purchase.installments(), extra = purchase.amountCents()%purchase.installments();
        List<Object[]> rows=new ArrayList<>(purchase.installments());
        for (int i=0; i<purchase.installments(); i++) {
            rows.add(new Object[]{purchase.purchaseId(),i+1,firstMonth.plusMonths(i),share+(i<extra?1:0)});
        }
        jdbc.batchUpdate("insert into credit_card_installments values (?,?,?,?)",rows);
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
                this::readLoan,account);
    }
    StoredLoan loan(UUID account, UUID loan) {
        return jdbc.query("select * from credit_loans where account_id=? and loan_id=?",this::readLoan,account,loan)
                .stream().findFirst().orElse(null);
    }
    boolean contractedQuote(UUID account,UUID quote) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from credit_loans where account_id=? and quote_id=?)",
                Boolean.class,account,quote));
    }
    private StoredLoan readLoan(ResultSet rs,int row) throws SQLException {
        return new StoredLoan(id(rs,"loan_id"),id(rs,"quote_id"),rs.getInt("principal_cents"),rs.getInt("months"),
                rs.getInt("rate_bps"),rs.getInt("monthly_installment_cents"),rs.getInt("total_cents"),
                instant(rs,"contracted_at"));
    }
    /** Fetch all installments for the account once instead of issuing one query per loan. */
    Map<UUID,List<StoredInstallment>> installmentsByLoan(UUID account) {
        return jdbc.query("""
                select i.loan_id,i.installment_number,i.due_on,i.amount_cents,i.paid_on
                from credit_loan_installments i join credit_loans l using(loan_id)
                where l.account_id=? order by i.loan_id,i.installment_number
                """,rs->{
            Map<UUID,List<StoredInstallment>> byLoan=new HashMap<>();
            while(rs.next()) {
                byLoan.computeIfAbsent(id(rs,"loan_id"),ignored->new ArrayList<>())
                        .add(readInstallment(rs,0));
            }
            return byLoan;
        },account);
    }
    List<StoredInstallment> installments(UUID loan) {
        return jdbc.query("select * from credit_loan_installments where loan_id=? order by installment_number",
                this::readInstallment,loan);
    }
    private StoredInstallment readInstallment(ResultSet rs,int row) throws SQLException {
        return new StoredInstallment(rs.getInt("installment_number"),date(rs,"due_on"),rs.getInt("amount_cents"),date(rs,"paid_on"));
    }
    void contract(UUID account, UUID loan, Quote quote, Instant time, LocalDate today, UUID transaction) {
        jdbc.update("insert into credit_loans values (?,?,?,?,?,?,?,?,?,?)",loan,quote.quoteId(),account,quote.principalCents(),
                quote.rateBps(),quote.months(),quote.installmentCents(),quote.totalCents(),Timestamp.from(time),transaction);
        List<Object[]> rows=new ArrayList<>(quote.months());
        for(int i=1;i<=quote.months();i++) {
            rows.add(new Object[]{loan,i,today.plusMonths(i),quote.installmentCents()});
        }
        jdbc.batchUpdate("insert into credit_loan_installments(loan_id,installment_number,due_on,amount_cents) values (?,?,?,?)",rows);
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
