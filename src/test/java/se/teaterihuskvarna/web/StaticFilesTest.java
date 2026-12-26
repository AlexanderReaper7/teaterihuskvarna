package se.teaterihuskvarna.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Properties;
import org.junit.jupiter.api.Test;

/// Which builds are named by their commit. Two builds with the same address
/// for different files would leave a browser on the first one's for a year.
class StaticFilesTest {

    @Test
    void aBuildFromACleanWorktreeIsNamedByItsCommit() {
        assertThat(StaticFiles.build(git("1a2b3c4", "false"))).isEqualTo("1a2b3c4");
    }

    @Test
    void aBuildItsCommitDoesNotDescribeHasNoName() {
        assertThat(StaticFiles.build(git("1a2b3c4", "true"))).as("uncommitted changes").isNull();
        assertThat(StaticFiles.build(new Properties())).as("no git.properties").isNull();
    }

    private static Properties git(String commit, String dirty) {
        Properties git = new Properties();
        git.setProperty("git.commit.id.abbrev", commit);
        git.setProperty("git.dirty", dirty);
        return git;
    }
}
