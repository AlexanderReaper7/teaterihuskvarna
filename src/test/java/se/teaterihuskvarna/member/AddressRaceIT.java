package se.teaterihuskvarna.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/// Two requests save the same address at once, as a double click on Spara
/// does. Neither sees the other's account, so only the unique index stops the
/// second, and the administrator is told what an address in use always says.
class AddressRaceIT extends MemberRegisterSupport {

    private static final String ERIK = "erik@example.test";

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void addingAMemberSaysThatTheAddressIsTaken() throws Exception {
        assertRefused("/admin/medlemmar");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void editingAMemberSaysThatTheAddressIsTaken(boolean hasAccount) throws Exception {
        long maria = hasAccount
                ? memberOf(insertAccount("Maria Lindqvist", "maria@example.test"))
                : insertMember("Maria Lindqvist");

        assertRefused("/admin/medlemmar/" + maria);
    }

    /// Holds the first save's transaction open until the second waits for it.
    private void assertRefused(String page) throws Exception {
        long members = rowsIn("member");
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<MockHttpServletResponse> second = new TransactionTemplate(transactions).execute(first -> {
                insertAccount("Erik Lindqvist", ERIK);
                Future<MockHttpServletResponse> sent = pool.submit(() -> save(page));
                awaitBlocked();
                return sent;
            });

            MockHttpServletResponse answer = second.get(10, TimeUnit.SECONDS);
            assertThat(answer.getStatus()).isEqualTo(200);
            assertThat(answer.getContentAsString(StandardCharsets.UTF_8))
                    .contains("Adressen används redan av ett annat konto.");
        }
        assertThat(rowsIn("member")).isEqualTo(members + 1);
        assertThat(jdbc.sql("SELECT count(*) FROM account WHERE email = ?").param(ERIK).query(Long.class).single())
                .isEqualTo(1);
    }

    private MockHttpServletResponse save(String page) throws Exception {
        return mockMvc.perform(post(page).param("fullName", "Erik igen").param("email", ERIK)
                .with(asAdministrator()).with(csrf())).andReturn().getResponse();
    }

    private void awaitBlocked() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (jdbc.sql("SELECT count(*) FROM pg_locks WHERE NOT granted").query(Long.class).single() == 0) {
            assertThat(System.nanoTime()).as("the second save never waited for the first").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }
}
