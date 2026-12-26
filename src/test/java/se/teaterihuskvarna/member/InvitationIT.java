package se.teaterihuskvarna.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import se.teaterihuskvarna.login.AccountId;

/// Proves the invitation rules (R019): an administrator, or a household member
/// with an account, invites a member without one; the mailed link works once,
/// for a limited time, and creates the account without logging anyone in; an
/// address another account has is refused; a link that would create nothing
/// says so when it is opened, and looking at a link uses nothing up. A member
/// can send a limited number in 24 hours, and an administrator any number.
///
/// Erik has an account, Olle is in his household without one, and Ingrid is in
/// no household and has no account.
class InvitationIT extends MemberRegisterSupport {

    private static final String PATH = "/inbjudan";
    private static final String ERIK_EMAIL = "erik@example.test";
    private static final String OLLE_EMAIL = "olle@example.test";

    @Autowired
    private ExpiredInvitations expiredInvitations;

    @Autowired
    private InvitationService invitations;

    private long erikAccount;
    private long olle;
    private long ingrid;

    @BeforeEach
    void household() {
        long household = insertHousehold("Familjen Lindqvist");
        erikAccount = insertAccount("Erik Lindqvist", ERIK_EMAIL);
        olle = insertMember("Olle Lindqvist");
        ingrid = insertMember("Ingrid Nyström");
        moveTo(memberOf(erikAccount), household);
        moveTo(olle, household);
    }

    /// Only the hash of the token is stored, and opening the link, as a mail
    /// scanner does, creates nothing.
    @Test
    void anAdministratorInvitesAndTheLinkCreatesTheAccount() throws Exception {
        adminInvites(olle, OLLE_EMAIL).andExpect(status().isAccepted());
        SimpleMailMessage mail = awaitMail();
        assertThat(mail.getTo()).containsExactly(OLLE_EMAIL);
        assertThat(mail.getText()).contains("Olle Lindqvist").contains("7 dygn");
        String token = tokenIn(mail, PATH);
        assertThat(jdbc.sql("SELECT token_hash FROM invitation").query(String.class).single())
                .isEqualTo(sha256Hex(token));

        mockMvc.perform(get(PATH).param("token", token))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Skapa konto")));
        assertThat(accountOf(olle)).isZero();

        mockMvc.perform(post(PATH).param("token", token).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Ditt konto är skapat")));
        assertThat(jdbc.sql("SELECT email FROM account WHERE member_id = ?").param(olle).query(String.class)
                .single()).isEqualTo(OLLE_EMAIL);
        assertThat(rowsIn("invitation")).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM spring_session WHERE principal_name IS NOT NULL")
                .query(Long.class).single()).as("nobody is logged in").isZero();
    }

    /// The outbox deletes a mail unsent after its `not_after`.
    @Test
    void theInvitationMailIsNotSentAfterItsLinkExpires() throws Exception {
        refuseEveryMail();

        adminInvites(olle, OLLE_EMAIL).andExpect(status().isAccepted());
        awaitMails(1);

        assertThat(notAfterOfTheMailInTheOutbox()).isEqualTo(instantFrom("SELECT expires_at FROM invitation"));
    }

    @Test
    void aLinkWorksOnce() throws Exception {
        adminInvites(olle, OLLE_EMAIL);
        String token = tokenIn(awaitMail(), PATH);

        accept(token).andExpect(status().isNoContent());
        accept(token).andExpect(status().isNotFound());
        mockMvc.perform(post(PATH).param("token", token).with(csrf()))
                .andExpect(content().string(containsString("Länken fungerar inte")));
        assertThat(rowsIn("account")).isEqualTo(2);
    }

    @Test
    void anExpiredLinkCreatesNothingAndTheJobDeletesIt() throws Exception {
        adminInvites(olle, OLLE_EMAIL);
        String token = tokenIn(awaitMail(), PATH);
        jdbc.sql("UPDATE invitation SET expires_at = now() - interval '1 second'").update();

        expiredInvitations.delete();
        assertThat(rowsIn("invitation")).isZero();

        accept(token).andExpect(status().isNotFound());
        assertThat(accountOf(olle)).isZero();
    }

    @Test
    void anExpiredLinkIsRefusedBeforeTheJobRuns() throws Exception {
        adminInvites(olle, OLLE_EMAIL);
        String token = tokenIn(awaitMail(), PATH);
        jdbc.sql("UPDATE invitation SET expires_at = now() - interval '1 second'").update();

        mockMvc.perform(post(PATH).param("token", token).with(csrf()))
                .andExpect(content().string(containsString("Länken fungerar inte")));
        assertThat(accountOf(olle)).isZero();
    }

    /// The page used to show its button for any token at all, so a link that
    /// was used or expired asked the person to press a button that could only
    /// answer that the link does not work.
    @Test
    void aLinkThatWouldCreateNoAccountSaysSoWhenItIsOpened() throws Exception {
        open("not-a-token", "Länken fungerar inte");
        opening("not-a-token").andExpect(status().isNotFound());
        opening(null).andExpect(status().isNotFound());

        adminInvites(olle, OLLE_EMAIL);
        String token = tokenIn(awaitMail(), PATH);
        opening(token).andExpect(status().isNoContent());
        jdbc.sql("UPDATE invitation SET expires_at = now() - interval '1 second'").update();
        open(token, "Länken fungerar inte");
        opening(token).andExpect(status().isNotFound());
        assertThat(rowsIn("invitation")).as("a look deletes nothing").isEqualTo(1);

        forgetMails();
        adminInvites(olle, OLLE_EMAIL);
        String used = tokenIn(awaitMail(), PATH);
        opening(used).andExpect(status().isNoContent());
        accept(used).andExpect(status().isNoContent());
        open(used, "Länken fungerar inte");
        opening(used).andExpect(status().isNotFound());
    }

    /// The address was free when the invitation went out and taken before the
    /// link was opened. The invitation stays, as opening uses nothing up.
    @Test
    void aLinkWhoseAddressWasTakenMeanwhileSaysSoWhenItIsOpened() throws Exception {
        adminInvites(ingrid, "ingrid@example.test");
        String token = tokenIn(awaitMail(), PATH);
        insertAccount("Någon annan", "Ingrid@example.test");

        open(token, "Adressen används redan");
        opening(token).andExpect(status().isConflict());
        assertThat(rowsIn("invitation")).isEqualTo(1);
    }

    /// Sending again replaces the invitation, so the older link stops working.
    @Test
    void resendingReplacesTheLink() throws Exception {
        adminInvites(olle, OLLE_EMAIL);
        String first = tokenIn(awaitMail(), PATH);
        forgetMails();
        adminInvites(olle, "olle2@example.test").andExpect(status().isAccepted());
        String second = tokenIn(awaitMail(), PATH);

        assertThat(rowsIn("invitation")).isEqualTo(1);
        accept(first).andExpect(status().isNotFound());
        accept(second).andExpect(status().isNoContent());
        assertThat(jdbc.sql("SELECT email FROM account WHERE member_id = ?").param(olle).query(String.class)
                .single()).isEqualTo("olle2@example.test");
    }

    @Test
    void anAddressAnotherAccountHasIsRefused() throws Exception {
        adminInvites(olle, "ERIK@example.test")
                .andExpect(status().isConflict());
        mockMvc.perform(post("/admin/medlemmar/" + olle + "/inbjudan")
                        .param("email", ERIK_EMAIL)
                        .with(asAdministrator())
                        .with(csrf()))
                .andExpect(flash().attribute("error",
                        "Adressen används redan av ett annat konto. Välj en annan adress."));
        assertNoMail();
        assertThat(rowsIn("invitation")).isZero();
    }

    /// The address was free when the invitation went out and taken before the
    /// link was used.
    @Test
    void anAddressTakenMeanwhileCreatesNoAccount() throws Exception {
        adminInvites(olle, OLLE_EMAIL);
        String token = tokenIn(awaitMail(), PATH);
        insertAccount("Någon annan", "Olle@example.test");

        mockMvc.perform(post(PATH).param("token", token).with(csrf()))
                .andExpect(content().string(containsString("Adressen används redan")));
        assertThat(accountOf(olle)).isZero();

        forgetMails();
        adminInvites(ingrid, "ingrid@example.test");
        String other = tokenIn(awaitMail(), PATH);
        insertAccount("Ännu en", "ingrid@example.test");
        accept(other).andExpect(status().isConflict());
    }

    @Test
    void aMemberWithAnAccountIsNotInvited() throws Exception {
        adminInvites(memberOf(erikAccount), "erik2@example.test").andExpect(status().isConflict());
        assertNoMail();
    }

    /// The adapter checks this body itself, and answers as a service's constraints are answered.
    @Test
    void anAcceptanceWithoutATokenIsRefusedInSwedish() throws Exception {
        mockMvc.perform(post("/api/invitations/acceptance").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\": \" \"}").with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.token")
                        .value("Inbjudan finns inte, är redan använd eller har gått ut. Be om en ny inbjudan."));
    }

    @Test
    void anInvalidAddressIsRefusedInSwedish() throws Exception {
        adminInvites(olle, "inte en adress")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.email").value("Ange en giltig e-postadress."));
        mockMvc.perform(post("/admin/medlemmar/" + olle + "/inbjudan")
                        .param("email", "")
                        .with(asAdministrator())
                        .with(csrf()))
                .andExpect(flash().attribute("error", "Ange en e-postadress."));
        assertNoMail();
    }

    @Test
    void aHouseholdMemberInvitesThroughThePageAndTheApi() throws Exception {
        RequestPostProcessor erik = asMember(erikAccount, ERIK_EMAIL);

        assertRedirect(mockMvc.perform(post("/medlem/hushall/" + olle + "/inbjudan")
                        .param("email", OLLE_EMAIL)
                        .with(erik)
                        .with(csrf()))
                .andExpect(flash().attribute("notice", "En inbjudan är skickad till " + OLLE_EMAIL + "."))
                .andReturn(), "/medlem");
        assertThat(awaitMail().getTo()).containsExactly(OLLE_EMAIL);
        forgetMails();

        mockMvc.perform(post("/api/member/household/invitations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memberId\": " + olle + ", \"email\": \"" + OLLE_EMAIL + "\"}")
                        .with(erik)
                        .with(csrf()))
                .andExpect(status().isAccepted());
        assertThat(awaitMail().getTo()).containsExactly(OLLE_EMAIL);
    }

    /// Ingrid is in no household, so Erik cannot invite her, and a member cannot
    /// use the administrator's invitation.
    @Test
    void aMemberInvitesOnlyInTheirOwnHousehold() throws Exception {
        RequestPostProcessor erik = asMember(erikAccount, ERIK_EMAIL);

        mockMvc.perform(post("/medlem/hushall/" + ingrid + "/inbjudan")
                        .param("email", "ingrid@example.test")
                        .with(erik)
                        .with(csrf()))
                .andExpect(flash().attribute("error", "Personen finns inte i ditt hushåll."));
        mockMvc.perform(post("/api/member/household/invitations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memberId\": " + ingrid + ", \"email\": \"ingrid@example.test\"}")
                        .with(erik)
                        .with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/admin/members/" + ingrid + "/invitation")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"ingrid@example.test\"}")
                        .with(erik)
                        .with(csrf()))
                .andExpect(status().isForbidden());

        assertNoMail();
        assertThat(rowsIn("invitation")).isZero();
    }

    @Test
    void aMemberAtTheLimitCannotInviteUntilTheOldestIsADayOld() throws Exception {
        sent(InvitationService.HOUSEHOLD_LIMIT - 1, "1 hour");
        erikInvites(OLLE_EMAIL).andExpect(status().isAccepted());
        awaitMail();
        forgetMails();

        erikInvites(OLLE_EMAIL).andExpect(status().isTooManyRequests());
        assertRedirect(mockMvc.perform(post("/medlem/hushall/" + olle + "/inbjudan")
                        .param("email", OLLE_EMAIL)
                        .with(asMember(erikAccount, ERIK_EMAIL))
                        .with(csrf()))
                .andExpect(flash().attribute("error", "Du har skickat 20 inbjudningar det senaste dygnet och kan"
                        + " inte skicka fler just nu. Försök igen i morgon, eller kontakta föreningen."))
                .andReturn(), "/medlem");
        assertNoMail();

        adminInvites(olle, OLLE_EMAIL).andExpect(status().isAccepted());
        awaitMail();
        forgetMails();
        jdbc.sql("UPDATE household_invitation_sent SET sent_at = sent_at - interval '24 hours'").update();
        erikInvites(OLLE_EMAIL).andExpect(status().isAccepted());
        awaitMail();
    }

    @Test
    void aRefusedInvitationIsNotCounted() throws Exception {
        erikInvites(ERIK_EMAIL).andExpect(status().isConflict());

        assertThat(rowsIn("household_invitation_sent")).isZero();
    }

    /// Without the lock every one of them counts before any other has inserted, and all pass.
    @Test
    void invitationsSentAtOnceStillStopAtTheLimit() throws Exception {
        sent(InvitationService.HOUSEHOLD_LIMIT - 1, "1 hour");
        int requests = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try (ExecutorService threads = Executors.newFixedThreadPool(requests)) {
            for (int request = 0; request < requests; request++) {
                results.add(threads.submit(() -> {
                    start.await();
                    try {
                        invitations.inviteToHousehold(new AccountId(erikAccount), new MemberId(olle),
                                new InvitationRequest(OLLE_EMAIL));
                        return true;
                    } catch (TooManyInvitations e) {
                        return false;
                    }
                }));
            }
            start.countDown();
            long allowed = 0;
            for (Future<Boolean> result : results) {
                if (result.get()) {
                    allowed++;
                }
            }

            assertThat(allowed).isEqualTo(1);
        }
    }

    @Test
    void theJobDeletesTheCountOfADayAgo() {
        sent(1, "25 hours");
        sent(1, "23 hours");

        expiredInvitations.delete();

        assertThat(rowsIn("household_invitation_sent")).isEqualTo(1);
    }

    /// Counts `count` invitations from Erik, sent `ago`.
    private void sent(int count, String ago) {
        jdbc.sql("INSERT INTO household_invitation_sent (account_id, sent_at)"
                        + " SELECT ?, now() - CAST(? AS INTERVAL) FROM generate_series(1, ?)")
                .param(erikAccount)
                .param(ago)
                .param(count)
                .update();
    }

    private ResultActions erikInvites(String email) throws Exception {
        return mockMvc.perform(post("/api/member/household/invitations")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"memberId\": " + olle + ", \"email\": \"" + email + "\"}")
                .with(asMember(erikAccount, ERIK_EMAIL))
                .with(csrf()));
    }

    private ResultActions adminInvites(long member, String email) throws Exception {
        return mockMvc.perform(post("/api/admin/members/" + member + "/invitation")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + email + "\"}")
                .with(asAdministrator())
                .with(csrf()));
    }

    private ResultActions accept(String token) throws Exception {
        return mockMvc.perform(post("/api/invitations/acceptance")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\": \"" + token + "\"}")
                .with(csrf()));
    }

    /// Opens the link's page, which must say `heading` and have no form with the token in it to press.
    private void open(String token, String heading) throws Exception {
        mockMvc.perform(get(PATH).param("token", token))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(heading)))
                .andExpect(content().string(not(containsString(token))));
    }

    private ResultActions opening(@Nullable String token) throws Exception {
        MockHttpServletRequestBuilder look = get("/api/invitations/acceptance");
        return mockMvc.perform(token == null ? look : look.param("token", token));
    }

    private long accountOf(long member) {
        return jdbc.sql("SELECT COUNT(*) FROM account WHERE member_id = ?").param(member).query(Long.class).single();
    }
}
