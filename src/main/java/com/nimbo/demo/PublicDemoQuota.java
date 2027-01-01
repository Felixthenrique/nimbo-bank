package com.nimbo.demo;

import com.nimbo.auth.LoginException;
import com.nimbo.pix.PixException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Capacity limits for anonymous-access demos, independent of incoming IP addresses and server
 * restarts.
 */
@Component
public class PublicDemoQuota {
    private static final LocalDate LIFETIME = LocalDate.of(1970, 1, 1);
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final boolean enabled;
    private final String namespace;
    private final int registrationsPerDay,
            totalRegistrations,
            recipientsPerDay,
            totalRecipients,
            recipientsPerAccount;

    public PublicDemoQuota(
            JdbcTemplate jdbc,
            Clock clock,
            @Value("${nimbo.demo.public-mode:false}") boolean enabled,
            @Value("${nimbo.demo.quota-namespace:public}") String namespace,
            @Value("${nimbo.demo.registrations-per-day:250}") int registrationsPerDay,
            @Value("${nimbo.demo.total-registrations:20000}") int totalRegistrations,
            @Value("${nimbo.demo.recipients-per-day:600}") int recipientsPerDay,
            @Value("${nimbo.demo.total-recipients:50000}") int totalRecipients,
            @Value("${nimbo.demo.recipients-per-account:20}") int recipientsPerAccount) {
        if (registrationsPerDay < 1
                || totalRegistrations < 1
                || recipientsPerDay < 1
                || totalRecipients < 1
                || recipientsPerAccount < 1) {
            throw new IllegalArgumentException("Public demo quotas must be positive.");
        }
        if (!namespace.matches("[a-z0-9]{1,20}")) {
            throw new IllegalArgumentException("Invalid quota namespace.");
        }
        this.namespace = namespace;
        this.jdbc = jdbc;
        this.clock = clock;
        this.enabled = enabled;
        this.registrationsPerDay = registrationsPerDay;
        this.totalRegistrations = totalRegistrations;
        this.recipientsPerDay = recipientsPerDay;
        this.totalRecipients = totalRecipients;
        this.recipientsPerAccount = recipientsPerAccount;
    }

    public boolean enabled() {
        return enabled;
    }

    /**
     * The enclosing registration transaction rolls back the quota if creating the account fails.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void registration() {
        if (!enabled) return;
        if (!reserve("registration", LIFETIME, totalRegistrations)
                || !reserve("registration", today(), registrationsPerDay)) {
            throw new LoginException(
                    LoginException.Code.DEMO_CAPACITY_REACHED,
                    "The public demonstration is at capacity. Try again later.");
        }
    }

    /** Lock counters in a fixed order; concurrent requests cannot exceed the quota. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recipient(UUID creatorAccount) {
        if (!enabled) return;
        LocalDate day = today();
        if (!reserve("recipient", LIFETIME, totalRecipients)
                || !reserve("recipient", day, recipientsPerDay)
                || !reserve("recipient:" + creatorAccount, day, recipientsPerAccount)) {
            throw new PixException(
                    PixException.Code.DEMO_RECIPIENT_LIMIT_REACHED,
                    "This demonstration has reached its recipient creation limit. Try again"
                        + " later.");
        }
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private boolean reserve(String scope, LocalDate bucket, int limit) {
        return jdbc.update(
                        """
insert into public_demo_quota(scope, bucket, used_count) values (?, ?, 1)
on conflict (scope, bucket) do update set used_count = public_demo_quota.used_count + 1
where public_demo_quota.used_count < ?
""",
                        namespace + ":" + scope,
                        bucket,
                        limit)
                == 1;
    }
}
