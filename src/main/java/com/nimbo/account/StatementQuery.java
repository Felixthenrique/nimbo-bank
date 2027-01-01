package com.nimbo.account;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;

import java.text.Normalizer;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Account-scoped keyset pagination. Optional search predicates are always bound parameters. */
@Repository
class StatementQuery {
    private final EntityManager entityManager;

    StatementQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    // Keep these Portuguese labels and Pix formats aligned with the statement UI.
    private static final String SEARCH =
            """
lower(regexp_replace(normalize(concat_ws(' ',
    case when pix_key is not null then
        case when type='TRANSFER_OUT' then 'Pix enviado' else 'Pix recebido' end end,
    case type
        when 'INITIAL_BALANCE' then 'Saldo inicial'
        when 'DEPOSIT' then 'Crédito de teste'
        when 'WITHDRAWAL' then 'Saque'
        when 'TRANSFER_OUT' then 'Transferência enviada'
        when 'TRANSFER_IN' then 'Transferência recebida'
        when 'LOAN_DISBURSEMENT' then 'Empréstimo contratado'
        when 'LOAN_REPAYMENT' then 'Parcela de empréstimo'
        when 'CARD_PAYMENT' then 'Pagamento de fatura'
        when 'CARD_ANTICIPATION' then 'Antecipação de parcelas'
        when 'RESERVE_SAVE' then 'Guardado no Nimbo Reserva'
        when 'RESERVE_REDEEM' then 'Resgate do Nimbo Reserva' end,
    counterparty_name, description, pix_key,
    case
        when pix_key_type='CPF' and length(pix_key)=11 then
            substr(pix_key,1,3)||'.'||substr(pix_key,4,3)||'.'||substr(pix_key,7,3)||'-'||substr(pix_key,10)
        when pix_key_type='PHONE' and length(pix_key)=14 then
            '+55 ('||substr(pix_key,4,2)||') '||substr(pix_key,6,5)||'-'||substr(pix_key,11)
        else pix_key end
), NFD), '[̀-ͯ᪰-᫿᷀-᷿⃐-⃿︠-︯]', '', 'g'))
""";

    @SuppressWarnings("unchecked")
    List<LedgerEntry> page(
            UUID account, UUID before, Instant from, Instant until, String search, int limit) {
        StringBuilder sql =
                new StringBuilder("select e.* from ledger_entries e where e.account_id=:account");
        Map<String, Object> params = new HashMap<>();
        params.put("account", account);
        if (before != null) {
            sql.append(
                    " and e.entry_id < (select entry_id from ledger_entries where"
                        + " account_id=:account and transaction_id=:before)");
            params.put("before", before);
        }
        if (from != null) {
            sql.append(" and e.occurred_at >= :from");
            params.put("from", from);
        }
        if (until != null) {
            sql.append(" and e.occurred_at < :until");
            params.put("until", until);
        }
        String normalized =
                Normalizer.normalize(search == null ? "" : search, Normalizer.Form.NFD)
                        .replaceAll("\\p{M}", "")
                        .toLowerCase(Locale.ROOT)
                        .strip();
        if (!normalized.isEmpty()) {
            String[] words = normalized.split("\\s+");
            for (int i = 0; i < words.length; i++) {
                String name = "word" + i;
                sql.append(" and strpos(")
                        .append(SEARCH)
                        .append(", :")
                        .append(name)
                        .append(") > 0");
                params.put(name, words[i]);
            }
        }
        sql.append(" order by e.entry_id desc");
        var query = entityManager.createNativeQuery(sql.toString(), LedgerEntry.class);
        params.forEach(query::setParameter);
        return query.setMaxResults(limit + 1).getResultList();
    }
}
