package se.teaterihuskvarna.member;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManagerFactory;
import java.util.concurrent.TimeUnit;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/// The household list and the start page's fee count ask the database the same
/// number of times whatever the register holds. Until 2026-12-26 the first
/// asked three times per household and the second once per household, which was
/// 245 and 96 statements a page with 80 households.
class RegisterQueriesIT extends MemberRegisterSupport {

    @Autowired
    private HouseholdService households;

    @Autowired
    private MemberService members;

    @Autowired
    private EntityManagerFactory entityManagers;

    private Statistics statistics;

    @BeforeEach
    void countStatements() {
        statistics = entityManagers.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
    }

    @AfterEach
    void stopCounting() {
        statistics.setStatisticsEnabled(false);
    }

    @Test
    void theNumberOfStatementsDoesNotGrowWithTheHouseholds() {
        fill(0, 2);
        long list = statementsOf(households::list);
        long count = statementsOf(members::feeCount);

        fill(2, 9);

        assertThat(households.list()).hasSize(9).allSatisfy(household ->
                assertThat(household.members()).extracting(HouseholdMember::hasAccount).containsExactly(true, false));
        assertThat(statementsOf(households::list)).as("the household list").isEqualTo(list).isEqualTo(4);
        assertThat(statementsOf(members::feeCount)).as("the fee count").isEqualTo(count);
    }

    /// Puts two members in each new household: Anna with an account and Bo without one.
    private void fill(int from, int to) {
        for (int i = from; i < to; i++) {
            long household = insertHousehold("Familjen " + i);
            moveTo(memberOf(insertAccount("Anna " + i, "anna" + i + "@example.test")), household);
            moveTo(insertMember("Bo " + i), household);
        }
        awaitContactsSent();
    }

    /// Every row above queues a Brevo contact, and sending it reads the member
    /// on another thread. Hibernate counts the statements of all threads.
    private void awaitContactsSent() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (rowsIn("outbox") > 0) {
            assertThat(System.nanoTime()).as("contacts still queued").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }

    private long statementsOf(Runnable work) {
        statistics.clear();
        work.run();
        return statistics.getPrepareStatementCount();
    }
}
