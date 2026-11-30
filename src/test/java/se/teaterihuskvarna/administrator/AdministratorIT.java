package se.teaterihuskvarna.administrator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalToIgnoringCase;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import se.teaterihuskvarna.IntegrationTestSupport;
import se.teaterihuskvarna.login.AdministratorId;
import se.teaterihuskvarna.login.LoginKind;
import se.teaterihuskvarna.login.SignedIn;
import se.teaterihuskvarna.web.Copy;

/// Proves the administrator rules in `docs/projektplan.md` (R011), through the REST
/// endpoints and the `/admin` forms:
///
/// - the list shows active administrators only;
/// - an address can be an active administrator once, in any case, and a removed
///   administrator's address can be added again, which reuses the row;
/// - a removal is refused while two or fewer administrators remain, including
///   when two removals run at the same moment;
/// - a removal ends the removed administrator's sessions at once, proven with a
///   real login rather than a mocked one;
/// - a member's login cannot use the administrator endpoints.
///
/// Most requests authenticate with spring-security-test's `user(...)`, which puts
/// a [SignedIn] in the security context without a login. The session test logs
/// in by link instead, because it needs a session row in PostgreSQL to delete.
class AdministratorIT extends IntegrationTestSupport {

    private static final String API = "/api/admin/administrators";
    private static final String BO = "bo@example.test";
    private static final String CILLA = "cilla@example.test";

    @Autowired
    private AdministratorService administrators;

    @Autowired
    private Copy copy;

    @Autowired
    private AdminRemovalLogService removalLog;

    @Test
    void theListShowsActiveAdministratorsOnly() throws Exception {
        insertAdministrator("removed@example.test", "Rut Removed");
        jdbc.sql("UPDATE administrator SET removed_at = now(), removed_by = ? WHERE email = 'removed@example.test'")
                .param(firstAdministratorId())
                .update();

        mockMvc.perform(get(API).with(asFirstAdministrator()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].email", hasItem(equalToIgnoringCase(firstAdministratorEmail))))
                .andExpect(jsonPath("$[*].email", not(hasItem("removed@example.test"))));
    }

    @Test
    void addingRecordsWhoAdded() throws Exception {
        MvcResult added = mockMvc.perform(addByApi(BO, "Bo Berg"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(BO))
                .andExpect(jsonPath("$.fullName").value("Bo Berg"))
                .andReturn();

        long id = idOf(BO);
        Number returnedId = JsonPath.read(added.getResponse().getContentAsString(), "$.id");
        assertThat(returnedId.longValue()).isEqualTo(id);
        assertThat(jdbc.sql("SELECT created_by FROM administrator WHERE id = ?").param(id).query(Long.class).single())
                .isEqualTo(firstAdministratorId());
        mockMvc.perform(get(API).with(asFirstAdministrator()))
                .andExpect(jsonPath("$[*].email", hasItem(BO)));
    }

    @Test
    void anActiveAddressCannotBeAddedTwiceInAnyCase() throws Exception {
        mockMvc.perform(addByApi(firstAdministratorEmail.toUpperCase(Locale.ROOT), "Ada Again"))
                .andExpect(status().isConflict());

        assertThat(rowsIn("administrator")).isEqualTo(1);
    }

    @Test
    void addingNeedsAName() throws Exception {
        mockMvc.perform(addByApi(BO, " ")).andExpect(status().isBadRequest());

        assertThat(rowsIn("administrator")).isEqualTo(1);
    }

    @Test
    void removalIsRefusedWithTwoAdministrators() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");

        mockMvc.perform(removeByApi(bo)).andExpect(status().isConflict());

        assertThat(activeAdministrators()).isEqualTo(2);
    }

    @Test
    void removalIsAllowedWithThreeAdministrators() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");

        mockMvc.perform(removeByApi(bo)).andExpect(status().isNoContent());

        assertThat(jdbc.sql("SELECT removed_by FROM administrator WHERE id = ? AND removed_at IS NOT NULL")
                        .param(bo)
                        .query(Long.class)
                        .list())
                .containsExactly(firstAdministratorId());
        mockMvc.perform(get(API).with(asFirstAdministrator()))
                .andExpect(jsonPath("$[*].email", not(hasItem(BO))));
    }
/// Three adminstrator, so the removal is allowed. The log is written in
/// the same  transaction as the removal, and `actor_id` names the administrator
/// whoremoved, not the one removed.
    @Test
    void aRemovalIsLogged() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");

        mockMvc.perform(removeByApi(bo)).andExpect(status().isNoContent());
        assertThat(jdbc.sql("SELECT actor_id FROM administrator_removal_log"
        + " WHERE administrator_id = ? AND event = 'Removed'")
                .param(bo)
                .query(Long.class)
                .list())
                .containsExactly(firstAdministratorId());
    }
/// The names are copied into the row, so alater rename dose not change the
/// log. The device is `unkown` until a device is passed on.
    @Test
    void aRemovalLogRowHoldsNamesAndDevice() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");

        mockMvc.perform(removeByApi(bo)).andExpect(status().isNoContent());

        assertThat(jdbc.sql("SELECT administrator_name || '/' || actor_name || '/' || device "
            + " FROM administrator_removal_log WHERE administrator_id = ? ")
            .param(bo)
            .query(String.class)
            .single())
                .isEqualTo("Bo Berg/Ada Admin/unknown");
    }
/// The log is listed newest first, with the names and the event of each row.
    @Test
    void theLogIsListedNewestFirst() throws Exception{
        long bo = insertAdministrator(BO, "Bo berg");
        insertAdministrator(CILLA, "Cilla Carlsson");

        mockMvc.perform(removeByApi(bo)).andExpect(status().isNoContent());
        mockMvc.perform(addByApi(BO,"Bo Berg")).andExpect(status().isCreated());

        assertThat(removalLog.entries())
                  .extracting(entry -> entry.event())
                  .containsExactly("Restored", "Removed");
    }
/// An administrator can read the log over HTTP newest first, with yhe names
/// kept in each row. A removal is made first so that there is a row to read.
    @Test
    void theApiListesTheRemovalLog() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");

        mockMvc.perform(removeByApi(bo)).andExpect(status().isNoContent());
        mockMvc.perform(get(API + "/removal-log").with(asFirstAdministrator()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].event").value("Removed"))
                .andExpect(jsonPath("$[0].administratorName").value("Bo Berg"));
    }
/// The removal log names who was removed and by whom, so a member must not
/// read it. The rule that keeps members out of '/api/admin**' is the one
/// 'aMembercanNotusetheAdministratorApi' already proves for the list.
    @Test
    void aMembercannotreadTheremovalLog() throws Exception{
        RequestPostProcessor member = user(new SignedIn(LoginKind.MEMBER, 1, "karin@example.test", "Karin"));
        mockMvc.perform(get(API + "/removal-Log").with(member)).andExpect(status().isForbidden());
    }
/// A removal made from a real login stores the device name of that login,
/// read from the session of the request.
    @Test
    void aRemovallogRowHoldsTheDeviceOfTheLogin() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");

        MvcResult login = logInByLink(LoginKind.ADMINISTRATOR, firstAdministratorEmail);
        mockMvc.perform(delete(API + "/" + bo).with(sessionOf(login)).with(csrf()))
            .andExpect(status().isNoContent());

        assertThat(jdbc.sql("SELECT device FROM administrator_removal_log WHERE administrator_id = ?")
                    .param(bo)
                    .query(String.class)
                    .single())
                .isNotEqualTo("unknown");
    }
/// Two administrators, so the removal is refused. The refusal comes before
/// the log row is written, so nothing is logged.
    @Test
    void aRefusedRemovalIsNotLogged() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");

        mockMvc.perform(removeByApi(bo)).andExpect(status().isConflict());

        assertThat(jdbc.sql("SELECT COUNT(*) FROM administrator_removal_log"
       + " WHERE administrator_id = ?")
                .param(bo)
                .query(Long.class)
                .single())
                .isZero();
    }
 /// Three administrators, so the refusal comes from the rule against removing
/// oneself and not from the minimum of two.
    @Test
    void anAdministratorCannotRemoveThemselves() throws Exception {
        insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");
        long first = firstAdministratorId();

        mockMvc.perform(removeByApi(first)).andExpect(status().isConflict());
        MvcResult removed = mockMvc.perform(post("/admin/administratorer/" + first + "/ta-bort")
                        .with(asFirstAdministrator())
                        .with(csrf()))
                .andExpect(flash().attribute("error", copy.text("admin.error.self")))
                .andReturn();
        assertRedirect(removed, "/admin");

        assertThat(activeAdministrators()).isEqualTo(3);
    }

    @Test
    void thePageOffersNoButtonToRemoveOneself() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");

        String page = mockMvc.perform(get("/admin").with(asFirstAdministrator()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(page)
                .contains("/admin/administratorer/" + bo + "/ta-bort")
                .doesNotContain("/admin/administratorer/" + firstAdministratorId() + "/ta-bort");
    }

    @Test
    void removingAnUnknownAdministratorAnswers404() throws Exception {
        insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");

        mockMvc.perform(removeByApi(Long.MAX_VALUE)).andExpect(status().isNotFound());

        assertThat(activeAdministrators()).isEqualTo(3);
    }

    /// `administrator_email_key` spans removed rows, so adding the address again
    /// has to reuse the row rather than insert a second one.
    @Test
    void aRemovedAdministratorCanBeAddedAgainInAnotherCase() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");
        mockMvc.perform(removeByApi(bo)).andExpect(status().isNoContent());

        mockMvc.perform(addByApi("Bo@Example.TEST", "Bo Berg"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(bo));

        assertThat(rowsIn("administrator")).isEqualTo(3);
        assertThat(activeAdministrators()).isEqualTo(3);
        mockMvc.perform(get(API).with(asFirstAdministrator()))
                .andExpect(jsonPath("$[*].email", hasItem(equalToIgnoringCase(BO))));
    }
    /// re-adding clears `removedAt`and `removedBy`, so the log is the only recoed
    /// that the administrator was removed. It holds one row for each event.
    @Test
    void aReactivationIsLogged() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");
        mockMvc.perform(removeByApi(bo)).andExpect(status().isNoContent());
        mockMvc.perform(addByApi(BO, "Bo Berg")).andExpect(status().isCreated());

        assertThat(jdbc.sql("SELECT event FROM administrator_removal_log"
                + " WHERE administrator_id = ? ORDER BY id")
                .param(bo)
                .query(String.class)
                .list())
                .containsExactly("Removed", "Restored");
    }
    /// Without this a removed administrator keeps a working session until it
    /// expires. The first request proves the session worked before the removal,
    /// so the last one fails because of the removal and not for another reason.
    @Test
    void removalEndsTheRemovedAdministratorsSessions() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");
        MvcResult login = logInByLink(LoginKind.ADMINISTRATOR, BO);
        mockMvc.perform(get("/admin").with(sessionOf(login))).andExpect(status().isOk());
        assertThat(sessionsOf(bo)).isEqualTo(1);

        mockMvc.perform(removeByApi(bo)).andExpect(status().isNoContent());

        assertThat(sessionsOf(bo)).isZero();
        assertRedirect(mockMvc.perform(get("/admin").with(sessionOf(login))).andReturn(), "/admin/logga-in");
    }

    /// A login that races a removal writes its session after the removal has
    /// deleted the others. The row update here stands in for that removal: it
    /// marks the administrator removed and leaves the session in place.
    @Test
    void aSessionThatOutlivesTheRemovalStopsWorking() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");
        MvcResult page = logInByLink(LoginKind.ADMINISTRATOR, BO);
        MvcResult api = logInByLink(LoginKind.ADMINISTRATOR, BO);
        mockMvc.perform(get("/admin").with(sessionOf(page))).andExpect(status().isOk());
        mockMvc.perform(get(API).with(sessionOf(api))).andExpect(status().isOk());

        jdbc.sql("UPDATE administrator SET removed_at = now(), removed_by = ? WHERE id = ?")
                .params(firstAdministratorId(), bo)
                .update();

        assertRedirect(mockMvc.perform(get("/admin").with(sessionOf(page))).andReturn(), "/admin/logga-in");
        mockMvc.perform(get(API).with(sessionOf(api))).andExpect(status().isUnauthorized());
        assertThat(sessionsOf(bo)).isZero();
    }

    @Test
    void aMemberCannotUseTheAdministratorApi() throws Exception {
        RequestPostProcessor member = user(new SignedIn(LoginKind.MEMBER, 1, "karin@example.test", "Karin"));

        mockMvc.perform(get(API).with(member)).andExpect(status().isForbidden());
        mockMvc.perform(post(API)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(BO, "Bo Berg"))
                        .with(member)
                        .with(csrf()))
                .andExpect(status().isForbidden());

        assertThat(rowsIn("administrator")).isEqualTo(1);
    }

    @Test
    void theApiNeedsTheCsrfToken() throws Exception {
        mockMvc.perform(post(API)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(BO, "Bo Berg"))
                        .with(asFirstAdministrator()))
                .andExpect(status().isForbidden());

        assertThat(rowsIn("administrator")).isEqualTo(1);
    }

    @Test
    void thePageFormsAddAndRemove() throws Exception {
        insertAdministrator(CILLA, "Cilla Carlsson");

        MvcResult added = mockMvc.perform(post("/admin/administratorer")
                        .param("email", BO)
                        .param("fullName", "Bo Berg")
                        .with(asFirstAdministrator())
                        .with(csrf()))
                .andReturn();
        assertRedirect(added, "/admin");
        long bo = idOf(BO);

        MvcResult removed = mockMvc.perform(post("/admin/administratorer/" + bo + "/ta-bort")
                        .with(asFirstAdministrator())
                        .with(csrf()))
                .andReturn();
        assertRedirect(removed, "/admin");

        assertThat(jdbc.sql("SELECT removed_by FROM administrator WHERE id = ?").param(bo).query(Long.class).single())
                .isEqualTo(firstAdministratorId());
        assertThat(activeAdministrators()).isEqualTo(2);
    }

    /// The list has a link, not a button that removes. The page it leads to says
    /// who goes and what goes with them, and only its button removes.
    @Test
    void removingOnThePageAsksFirst() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");
        String path = "/admin/administratorer/" + bo + "/ta-bort";

        String overview = bodyOf(mockMvc.perform(get("/admin").with(asFirstAdministrator()))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(overview)
                .contains("<a href=\"" + path + "\" aria-label=\"Ta bort Bo Berg\">")
                .doesNotContain("action=\"" + path + "\"");

        String page = bodyOf(mockMvc.perform(get(path).with(asFirstAdministrator()))
                .andExpect(status().isOk())
                .andReturn());
        assertThat(page).contains(
                "<h1>" + copy.text("admin.remove.heading") + "</h1>",
                copy.text("admin.remove.question", "Bo Berg", BO),
                copy.text("admin.remove.what"),
                "<form method=\"post\" action=\"" + path + "\">",
                "<a href=\"/admin\">" + copy.text("admin.remove.cancel") + "</a>");
        assertThat(activeAdministrators()).isEqualTo(3);
        mockMvc.perform(get(API + "/" + bo).with(asFirstAdministrator()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(BO))
                .andExpect(jsonPath("$.fullName").value("Bo Berg"));

        assertRedirect(mockMvc.perform(post(path).with(asFirstAdministrator()).with(csrf())).andReturn(), "/admin");
        assertThat(activeAdministrators()).isEqualTo(2);
    }

    /// An old tab still has the link to someone another administrator removed,
    /// and the address can be typed for oneself. Neither gets the question.
    @Test
    void thePageDoesNotAskAboutOneselfOrSomeoneGone() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");
        insertAdministrator(CILLA, "Cilla Carlsson");
        administrators.remove(new AdministratorId(bo), new AdministratorId(firstAdministratorId()));

        mockMvc.perform(get("/admin/administratorer/" + bo + "/ta-bort").with(asFirstAdministrator()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", copy.text("admin.error.noSuch")));
        mockMvc.perform(get("/admin/administratorer/" + firstAdministratorId() + "/ta-bort")
                        .with(asFirstAdministrator()))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", copy.text("admin.error.self")));
        mockMvc.perform(get(API + "/" + bo).with(asFirstAdministrator())).andExpect(status().isNotFound());
        mockMvc.perform(get(API + "/" + firstAdministratorId())
                        .with(user(new SignedIn(LoginKind.MEMBER, 1, "karin@example.test", "Karin"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void thePageRefusesARemovalWithTwoAdministrators() throws Exception {
        long bo = insertAdministrator(BO, "Bo Berg");

        MvcResult removed = mockMvc.perform(post("/admin/administratorer/" + bo + "/ta-bort")
                        .with(asFirstAdministrator())
                        .with(csrf()))
                .andReturn();

        assertRedirect(removed, "/admin");
        assertThat(activeAdministrators()).isEqualTo(2);
    }

    /// Two administrators each remove a different third one at the same moment.
    /// Each sees three active administrators, so without the row lock in
    /// `remove` both removals would pass and leave one.
    ///
    /// The latch lines the two calls up, but it cannot make them overlap inside
    /// the database: a run where one commits before the other reads also passes.
    /// So a pass here is evidence, not proof, and repeating it makes an overlap
    /// likely in at least one run. A failure is always a real bug.
    @RepeatedTest(5)
    void twoRemovalsAtOnceLeaveTwoAdministrators() throws Exception {
        long first = firstAdministratorId();
        long bo = insertAdministrator(BO, "Bo Berg");
        long cilla = insertAdministrator(CILLA, "Cilla Carlsson");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        List<Future<Optional<RuntimeException>>> running = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            running.add(pool.submit(removal(bo, first, ready, start)));
            running.add(pool.submit(removal(cilla, first, ready, start)));
            assertThat(ready.await(5, TimeUnit.SECONDS)).as("both threads started").isTrue();
            start.countDown();
        }
        List<Optional<RuntimeException>> outcomes = new ArrayList<>();
        for (Future<Optional<RuntimeException>> outcome : running) {
            outcomes.add(outcome.get(10, TimeUnit.SECONDS));
        }

        assertThat(outcomes).filteredOn(outcome -> outcome.isEmpty()).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> outcome.isPresent()).singleElement()
                .satisfies(outcome -> assertThat(outcome.orElseThrow()).isInstanceOf(TooFewAdministrators.class));
        assertThat(activeAdministrators()).isEqualTo(2);
    }

    private Callable<Optional<RuntimeException>> removal(long id, long by, CountDownLatch ready,
            CountDownLatch start) {
        return () -> {
            ready.countDown();
            if (!start.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the start signal never came");
            }
            try {
                administrators.remove(new AdministratorId(id), new AdministratorId(by));
                return Optional.empty();
            } catch (RuntimeException e) {
                return Optional.of(e);
            }
        };
    }

    private RequestPostProcessor asFirstAdministrator() {
        long id = firstAdministratorId();
        return user(new SignedIn(LoginKind.ADMINISTRATOR, id, firstAdministratorEmail, "Ada Admin"));
    }

    private MockHttpServletRequestBuilder addByApi(String email, String fullName) {
        return post(API)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(email, fullName))
                .with(asFirstAdministrator())
                .with(csrf());
    }

    private MockHttpServletRequestBuilder removeByApi(long id) {
        return delete(API + "/" + id).with(asFirstAdministrator()).with(csrf());
    }

    private static String json(String email, String fullName) {
        return "{\"email\": \"" + email + "\", \"fullName\": \"" + fullName + "\"}";
    }

    private long idOf(String email) {
        return jdbc.sql("SELECT id FROM administrator WHERE LOWER(email) = LOWER(?)")
                .param(email)
                .query(Long.class)
                .single();
    }

    private long activeAdministrators() {
        return jdbc.sql("SELECT COUNT(*) FROM administrator WHERE removed_at IS NULL").query(Long.class).single();
    }

    private long sessionsOf(long administratorId) {
        return jdbc.sql("SELECT COUNT(*) FROM spring_session WHERE principal_name = ?")
                .param(LoginKind.ADMINISTRATOR.principalName(administratorId))
                .query(Long.class)
                .single();
    }
}
