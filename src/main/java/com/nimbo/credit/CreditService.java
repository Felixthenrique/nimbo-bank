package com.nimbo.credit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbo.account.AccountService;
import com.nimbo.account.Transaction;
import com.nimbo.account.TransactionType;
import com.nimbo.credit.CreditModels.*;
import com.nimbo.credit.CreditStore.*;
import com.nimbo.security.MovementAuthorizations;
import com.nimbo.security.MovementIntent;
import com.nimbo.security.MovementIntent.Kind;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Crédito fictício: todas as operações de uma conta compartilham a mesma trava e transação do extrato. */
@Service
public class CreditService {
    private final AccountService accounts;
    private final CreditStore store;
    private final MovementAuthorizations authorizations;
    private final ObjectMapper json;
    private final Clock clock;
    private static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");

    CreditService(AccountService accounts, CreditStore store, MovementAuthorizations authorizations,
                  ObjectMapper json, Clock clock) {
        this.accounts = accounts; this.store = store; this.authorizations = authorizations;
        this.json = json; this.clock = clock;
    }

    @Transactional
    public Profile profile(UUID account) {
        accounts.lockForRelatedChanges(account);
        return assess(account);
    }

    /** O saldo usado na origem é histórico e não muda com Pix, depósitos ou empréstimos. */
    private Profile assess(UUID account) {
        int basis = CreditPolicy.referenceBalance(accounts.openingBalanceCents(account));
        int income = CreditPolicy.income(basis);
        long outstanding=0, onTime=0, late=0;
        boolean overdue=false;
        LocalDate day=today();
        Map<YearMonth,Long> commitment = new HashMap<>();
        for (InvoiceTotals invoice : store.invoices(account)) {
            long remaining = invoice.total()-invoice.paid();
            if (remaining > 0) {
                outstanding += remaining;
                if (day.isAfter(due(invoice.month()))) overdue=true;
                commitment.merge(YearMonth.from(invoice.month()),remaining,Long::sum);
            } else if (invoice.lastPaid()!=null && !day.isBefore(closing(invoice.month()))) {
                if (invoice.lastPaid().isAfter(due(invoice.month()))) late++; else onTime++;
            }
        }
        for (StoredLoan loan : store.loans(account)) {
            for (StoredInstallment row : store.installments(loan.id())) {
                if (row.paidOn()==null) {
                    outstanding += row.amount();
                    if (day.isAfter(row.due())) overdue=true;
                    commitment.merge(YearMonth.from(row.due()),(long)row.amount(),Long::sum);
                } else if (!day.isBefore(row.due())) {
                    if (row.paidOn().isAfter(row.due())) late++; else onTime++;
                }
            }
        }
        // Usamos o pior mês em aberto para não conceder crédito que sobrecarregue uma fatura futura.
        long monthly = commitment.values().stream().mapToLong(Long::longValue).max().orElse(0L);
        int capacity=income/4;
        int budget=overdue?0:(int)Math.max(0,capacity-monthly);
        int rawScore=CreditPolicy.score(onTime,late,overdue);
        // Penaliza comprometimento, sem usar saldo atual ou transferências como receita.
        int utilizationPenalty=(int)Math.min(100L,Math.max(0L,monthly-capacity/2) * 100 / Math.max(1,capacity));
        int score=Math.max(0,rawScore-utilizationPenalty);
        int rate=CreditPolicy.rateBps(score);
        int principalCap = (int)Math.max(0, (long)basis * 3 / 2 - outstanding);
        int max=CreditPolicy.maxPrincipal(budget,12,rate,principalCap);
        return new Profile(score,CreditPolicy.tier(score),income,basis,CreditPolicy.starterLimit(basis),
                outstanding,monthly,capacity,budget,rate,max,overdue,onTime,late);
    }

    @Transactional
    public Card card(UUID account) {
        accounts.lockForRelatedChanges(account);
        return cardView(account);
    }

    @Transactional
    public Card issueCard(UUID account, String key, String token) {
        accounts.lockForRelatedChanges(account);
        MovementIntent intent=MovementIntent.credit(account,Kind.CARD_ISSUE,null,null,null,null);
        return once(account,key,intent,Card.class,()->{
            authorizations.consume(token,intent);
            if(store.card(account)!=null) throw CreditException.conflict("Card already issued.");
            Profile profile=assess(account);
            if(profile.overdue()) throw CreditException.denied("Settle overdue debts first.");
            store.issue(account,UUID.randomUUID(),now(),profile.starterLimitCents());
            return cardView(account);
        });
    }

    private Card cardView(UUID account) {
        StoredCard card=store.card(account);
        LocalDate month=purchaseMonth(today());
        Profile profile=assess(account);
        if(card==null) return new Card(false,accounts.holderName(account),profile.starterLimitCents(),
                null,null,null,profile.overdue(),false,closing(month),due(month),0);
        List<InvoiceTotals> invoices=store.invoices(account);
        int used=Math.toIntExact(invoices.stream().mapToLong(i->i.total()-i.paid()).sum());
        int current=Math.toIntExact(invoices.stream().filter(i->i.month().equals(month))
                .mapToLong(i->i.total()-i.paid()).sum());
        return new Card(true,accounts.holderName(account),card.limit(),Math.max(0,card.limit()-used),used,
                "NIMBO •••• "+lastFour(card.id()),profile.overdue()||card.locked(),card.locked(),closing(month),due(month),current);
    }

    @Transactional
    public Card lockCard(UUID account,Boolean locked,String key,String token) {
        accounts.lockForRelatedChanges(account);
        if(locked==null) throw CreditException.invalid("Specify whether the card should be locked.");
        MovementIntent intent=MovementIntent.credit(account,locked?Kind.CARD_LOCK:Kind.CARD_UNLOCK,
                null,null,null,null);
        return once(account,key,intent,Card.class,()->{
            authorizations.consume(token,intent);
            requireCard(account);
            store.lockCard(account,locked);
            return cardView(account);
        });
    }

    @Transactional
    public CardDetails details(UUID account, String token) {
        accounts.lockForRelatedChanges(account);
        StoredCard card=requireCard(account);
        authorizations.consume(token,MovementIntent.credit(account,Kind.CARD_DETAILS,null,null,null,null));
        // O identificador não é PAN, e o código de segurança é explicitamente fictício. Nada reutilizável
        // em uma rede comercial. O endpoint usa confirmação única e não guarda esses campos em logs/tabelas.
        String expiry=YearMonth.from(LocalDate.ofInstant(card.issuedAt(),ZONE)).plusYears(5).toString();
        return new CardDetails(accounts.holderName(account),"NIMBO-DEMO-"+lastFour(card.id()),"SIM",expiry,true);
    }

    @Transactional
    public CardPurchase purchase(UUID account,String key,String token,Integer amount,String merchant,Integer installments) {
        accounts.lockForRelatedChanges(account);
        MovementIntent intent=MovementIntent.credit(account,Kind.CARD_PURCHASE,amount,null,merchant,installments);
        if(intent.amountCents()<installments) throw CreditException.invalid("Each installment must be at least one cent.");
        return once(account,key,intent,CardPurchase.class,()->{
            authorizations.consume(token,intent);
            Card card=cardView(account);
            requireCard(account);
            if(card.blocked()) throw CreditException.denied("Card is locked or there is overdue debt.");
            if(intent.amountCents()>card.availableLimitCents()) throw CreditException.denied("Insufficient card limit.");
            CardPurchase purchase=new CardPurchase(UUID.randomUUID(),merchant.strip(),intent.amountCents(),installments,now());
            store.addPurchase(account,purchase,purchaseMonth(today()));
            return purchase;
        });
    }

    @Transactional
    public List<Invoice> invoices(UUID account) {
        accounts.lockForRelatedChanges(account);
        return store.invoices(account).stream().map(i->invoice(account,i)).toList();
    }

    private Invoice invoice(UUID account,InvoiceTotals row) {
        long remaining=row.total()-row.paid();
        LocalDate day=today();
        LocalDate close=closing(row.month()), due=due(row.month());
        // Pagamento antecipado durante o ciclo não encerra a fatura: futuras compras podem entrar nela.
        String status=remaining==0?"PAID":day.isAfter(due)?"OVERDUE":day.isBefore(close)?"OPEN":"CLOSED";
        return new Invoice(YearMonth.from(row.month()).toString(),close,due,row.total(),row.paid(),
                remaining,status,store.purchases(account,row.month()));
    }

    @Transactional
    public InvoicePayment payInvoice(UUID account,String month,Integer amount,String key,String token) {
        accounts.lockForRelatedChanges(account);
        LocalDate wanted=month(month);
        MovementIntent intent=MovementIntent.credit(account,Kind.CARD_PAYMENT,amount,null,month,null);
        return once(account,key,intent,InvoicePayment.class,()->{
            authorizations.consume(token,intent);
            requireCard(account);
            InvoiceTotals invoice=store.invoices(account).stream().filter(i->i.month().equals(wanted)).findFirst()
                    .orElseThrow(()->CreditException.missing("Invoice not found."));
            if(intent.amountCents()>invoice.total()-invoice.paid()) throw CreditException.denied("Payment exceeds invoice balance.");
            Transaction payment=accounts.creditMovement(account,TransactionType.CARD_PAYMENT,intent.amountCents(),"Fatura Nimbo "+month);
            store.invoicePayment(account,wanted,intent.amountCents(),today(),payment.transactionId());
            return new InvoicePayment(month,intent.amountCents(),payment);
        });
    }

    private record QuoteRequest(String type, int principalCents, int months) {}

    @Transactional
    public Quote quote(UUID account,Integer principal,Integer months,String key) {
        accounts.lockForRelatedChanges(account);
        if(principal==null || principal<10_000 || principal>4_500_000 || months==null || months<3 || months>24) {
            throw CreditException.invalid("Loan amount must be between 100 and 45000 BRL, term 3 to 24 months.");
        }
        return once(account,key,new QuoteRequest("LOAN_QUOTE",principal,months),Quote.class,()->{
            Profile profile=assess(account);
            int installment=CreditPolicy.installment(principal,months,profile.loanRateBps());
            checkLoan(profile,principal,installment);
            int total=Math.multiplyExact(installment,months);
            Quote quote=new Quote(UUID.randomUUID(),principal,months,profile.loanRateBps(),installment,total,
                    total-principal,now().plusSeconds(600),true);
            store.quote(account,quote);
            return quote;
        });
    }

    @Transactional
    public Loan contract(UUID account,UUID quoteId,Integer principal,String key,String token) {
        accounts.lockForRelatedChanges(account);
        MovementIntent intent=MovementIntent.credit(account,Kind.LOAN_CONTRACT,principal,quoteId,null,null);
        return once(account,key,intent,Loan.class,()->{
            authorizations.consume(token,intent);
            Quote quote=store.quote(account,quoteId);
            if(quote==null) throw CreditException.missing("Quote not found.");
            if(!now().isBefore(quote.expiresAt())) throw CreditException.conflict("Quote expired. Simulate again.");
            if(intent.amountCents()!=quote.principalCents()) throw CreditException.conflict("Quote amount changed.");
            if(store.loans(account).stream().anyMatch(l->l.quoteId().equals(quoteId))) {
                throw CreditException.conflict("Quote already contracted.");
            }
            Profile profile=assess(account);
            if(profile.loanRateBps()!=quote.rateBps()) throw CreditException.conflict("Credit conditions changed. Simulate again.");
            checkLoan(profile,quote.principalCents(),quote.installmentCents());
            UUID loanId=UUID.randomUUID();
            Transaction disbursement=accounts.creditMovement(account,TransactionType.LOAN_DISBURSEMENT,
                    quote.principalCents(),"Emprestimo Nimbo");
            store.contract(account,loanId,quote,now(),today(),disbursement.transactionId());
            return loanView(requireLoan(account,loanId));
        });
    }

    @Transactional
    public List<Loan> loans(UUID account) {
        accounts.lockForRelatedChanges(account);
        return store.loans(account).stream().map(this::loanView).toList();
    }

    @Transactional
    public LoanPayment payLoan(UUID account,UUID loanId,int number,Integer amount,String key,String token) {
        accounts.lockForRelatedChanges(account);
        MovementIntent intent=MovementIntent.credit(account,Kind.LOAN_REPAYMENT,amount,loanId,null,number);
        return once(account,key,intent,LoanPayment.class,()->{
            authorizations.consume(token,intent);
            requireLoan(account,loanId);
            StoredInstallment next=store.installments(loanId).stream().filter(i->i.paidOn()==null).findFirst()
                    .orElseThrow(()->CreditException.conflict("Loan is fully paid."));
            if(next.number()!=number) throw CreditException.conflict("Pay the earliest unpaid installment first.");
            if(next.amount()!=intent.amountCents()) throw CreditException.invalid("Pay the full installment amount.");
            Transaction payment=accounts.creditMovement(account,TransactionType.LOAN_REPAYMENT,next.amount(),
                    "Parcela de emprestimo Nimbo "+number);
            store.loanPayment(loanId,number,today(),payment.transactionId());
            return new LoanPayment(loanId,number,next.amount(),payment);
        });
    }

    private void checkLoan(Profile profile,int principal,int installment) {
        long principalCap = (long)profile.referenceBalanceCents()*3/2 - profile.outstandingDebtCents();
        if(profile.overdue() || principal>principalCap || installment>profile.installmentBudgetCents()) {
            throw CreditException.denied("Loan exceeds available credit capacity or has overdue obligations.");
        }
    }
    private Loan loanView(StoredLoan row) {
        LocalDate day=today();
        List<Installment> items=new ArrayList<>();
        long remaining=0;
        boolean overdue=false;
        for(StoredInstallment item:store.installments(row.id())) {
            String status="PAID";
            if(item.paidOn()==null) {
                remaining+=item.amount();
                status=day.isAfter(item.due())?"OVERDUE":"PENDING";
                overdue|=status.equals("OVERDUE");
            }
            items.add(new Installment(item.number(),item.due(),item.amount(),status,item.paidOn()));
        }
        return new Loan(row.id(),row.quoteId(),row.principal(),row.months(),row.rate(),row.installment(),row.total(),
                remaining,remaining==0?"PAID":overdue?"OVERDUE":"ACTIVE",row.contractedAt(),List.copyOf(items));
    }
    private StoredLoan requireLoan(UUID account,UUID loan) {
        return store.loans(account).stream().filter(row->row.id().equals(loan)).findFirst()
                .orElseThrow(()->CreditException.missing("Loan not found."));
    }
    private StoredCard requireCard(UUID account) {
        StoredCard card=store.card(account);
        if(card==null) throw CreditException.missing("Credit card not issued.");
        return card;
    }
    private String lastFour(UUID id) { return id.toString().substring(32).toUpperCase(java.util.Locale.ROOT); }
    private Instant now() { return clock.instant().truncatedTo(ChronoUnit.MICROS); }
    private LocalDate today() { return LocalDate.ofInstant(clock.instant(),ZONE); }
    private static LocalDate purchaseMonth(LocalDate day) {
        return YearMonth.from(day).plusMonths(day.getDayOfMonth()<20?1:2).atDay(1);
    }
    private static LocalDate closing(LocalDate month) { return month.minusMonths(1).withDayOfMonth(20); }
    private static LocalDate due(LocalDate month) { return month.withDayOfMonth(5); }
    private static LocalDate month(String value) {
        try {
            if(value==null || !value.matches("[0-9]{4}-[0-9]{2}")) throw new IllegalArgumentException();
            return YearMonth.parse(value).atDay(1);
        } catch (RuntimeException bad) { throw CreditException.invalid("Invoice month must be YYYY-MM."); }
    }

    /** A trava de conta foi tomada antes desta função; repetir uma intenção nunca consome o token novamente. */
    private <T> T once(UUID account,String rawKey,Object intent,Class<T> resultClass,Supplier<T> execute) {
        UUID key;
        try {
            key=UUID.fromString(rawKey);
            if(!key.toString().equalsIgnoreCase(rawKey)) throw new IllegalArgumentException();
        } catch (RuntimeException bad) { throw CreditException.invalid("Send a UUID in the Idempotency-Key header."); }
        try {
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(intent).getBytes(StandardCharsets.UTF_8)));
            Saved saved=store.saved(account,key);
            if(saved!=null) {
                if(!saved.hash().equals(hash)) throw CreditException.conflict("Idempotency key is for a different operation.");
                return json.readValue(saved.response(),resultClass);
            }
            T result=execute.get();
            store.save(account,key,hash,json.writeValueAsString(result));
            return result;
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Credit idempotency serialization failed.",e);
        }
    }
}
