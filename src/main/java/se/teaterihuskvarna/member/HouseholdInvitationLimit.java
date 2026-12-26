package se.teaterihuskvarna.member;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import se.teaterihuskvarna.login.AccountId;

/// Counts the household invitations each account sends, in PostgreSQL so a
/// restart does not reset the count. A member chooses the addresses, and
/// without a limit one account could have the site mail any number of
/// strangers. `docs/decisions/0025-member-register-in-the-application.md`.
@Component
class HouseholdInvitationLimit {

    private static final Duration WINDOW = Duration.ofHours(24);

    private static final Logger LOG = LoggerFactory.getLogger(HouseholdInvitationLimit.class);

    private final JdbcClient jdbc;
    private final Clock clock;

    HouseholdInvitationLimit(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /// Counts one more invitation from the account. The count is part of the
    /// caller's transaction, so an invitation that is refused afterwards, for
    /// an address another account has, is not counted.
    ///
    /// The account's row is locked until the transaction ends. Without the
    /// lock, invitations sent at once would all count before any of them
    /// inserts, and all of them would pass.
    ///
    /// @param account who sends the invitation
    /// @throws TooManyInvitations if the account has sent [InvitationService#HOUSEHOLD_LIMIT] in 24 hours
    @Transactional(propagation = Propagation.MANDATORY)
    public void count(AccountId account) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        jdbc.sql("SELECT id FROM account WHERE id = ? FOR NO KEY UPDATE")
                .param(account.value())
                .query(Long.class)
                .single();
        long sent = jdbc.sql("SELECT COUNT(*) FROM household_invitation_sent WHERE account_id = ? AND sent_at > ?")
                .param(account.value())
                .param(now.minus(WINDOW))
                .query(Long.class)
                .single();
        if (sent >= InvitationService.HOUSEHOLD_LIMIT) {
            LOG.warn("Refused a household invitation: over the limit of {} in {}",
                    InvitationService.HOUSEHOLD_LIMIT, WINDOW);
            throw new TooManyInvitations();
        }
        jdbc.sql("INSERT INTO household_invitation_sent (account_id, sent_at) VALUES (?, ?)")
                .param(account.value())
                .param(now)
                .update();
    }

    /// Deletes the rows no count reads any more.
    @Transactional
    public void deleteOld() {
        jdbc.sql("DELETE FROM household_invitation_sent WHERE sent_at <= ?")
                .param(OffsetDateTime.now(clock).minus(WINDOW))
                .update();
    }
}
