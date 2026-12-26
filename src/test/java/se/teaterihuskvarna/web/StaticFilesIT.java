package se.teaterihuskvarna.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import se.teaterihuskvarna.IntegrationTestSupport;

/// What a browser may keep: the running build's files under the address that
/// names the build, and nothing else.
class StaticFilesIT extends IntegrationTestSupport {

    private static final String KEPT = "max-age=31536000, private, immutable";

    /// CI builds from a clean checkout, so the test runs there. A worktree
    /// with uncommitted changes has no address to test: [StaticFilesTest].
    @Test
    void theRunningBuildsFilesMayBeKept() throws Exception {
        assumeTrue(StaticFiles.BUILD != null, "the build has uncommitted changes");
        for (String path : List.of("/css/site.css", "/js/menu.js", "/img/favicon.png",
                "/fonts/montserrat-latin-normal.woff2")) {
            MockHttpServletResponse kept = answer(StaticFiles.url(path));

            assertThat(kept.getStatus()).as(path).isEqualTo(200);
            assertThat(kept.getHeader(HttpHeaders.CACHE_CONTROL)).as(path).isEqualTo(KEPT);
            assertThat(kept.getHeaders(HttpHeaders.PRAGMA)).as(path).isEmpty();
            assertThat(kept.getHeaders(HttpHeaders.EXPIRES)).as(path).isEmpty();
            assertThat(kept.getContentAsByteArray()).as(path).isEqualTo(answer(path).getContentAsByteArray());
        }
    }

    @Test
    void anotherBuildsAddressAnswersWithTheFileAsItIsNowAndIsNotKept() throws Exception {
        MockHttpServletResponse other = answer("/build/0000000/css/site.css");

        assertThat(other.getStatus()).isEqualTo(200);
        assertThat(other.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
        assertThat(other.getContentAsByteArray()).isEqualTo(answer("/css/site.css").getContentAsByteArray());
    }

    @Test
    void thePlainAddressAndThePagesAreNotKept() throws Exception {
        for (String path : List.of("/css/site.css", "/", "/logga-in", "/medlem")) {
            assertThat(answer(path).getHeader(HttpHeaders.CACHE_CONTROL)).as(path).contains("no-store");
        }
    }

    @Test
    void onlyTheFourDirectoriesAreOpen() throws Exception {
        assertThat(answer("/build/0000000/README.md").getStatus()).isEqualTo(404);
        assertThat(answer("/build/0000000/css/finns-inte.css").getStatus()).isEqualTo(404);
        assertThat(answer("/build/0000000").getStatus()).isEqualTo(404);
    }

    private MockHttpServletResponse answer(String path) throws Exception {
        return mockMvc.perform(get(path)).andReturn().getResponse();
    }
}
