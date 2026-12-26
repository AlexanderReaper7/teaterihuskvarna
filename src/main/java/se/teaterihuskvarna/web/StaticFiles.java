package se.teaterihuskvarna.web;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Properties;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

/// The addresses of the stylesheets, scripts and pictures under `static/`,
/// with the build's commit in them: `/build/1a2b3c4/css/site.css`.
///
/// A browser may then keep a file for a year, since the next build has another
/// address for it. The commit is a part of the path and not a query, so that
/// the stylesheet's own `../fonts/` leads to an address with the commit too.
/// [StaticFilesConfiguration] answers both.
///
/// A build from a worktree with uncommitted changes, or from no repository,
/// shares its commit with other builds. Its files keep the plain address,
/// `/css/site.css`, which no browser may keep.
public final class StaticFiles {

    /// What every address with a commit in it starts with.
    static final String BUILDS = "/build/";

    /// The running build's commit, or null when the commit does not name the build.
    static final @Nullable String BUILD = build(git());

    private StaticFiles() {
    }

    /// @param path a file's path under `static/`, such as `/css/site.css`
    /// @return the address a page links to it by
    public static String url(String path) {
        return BUILD == null ? path : BUILDS + BUILD + path;
    }

    /// @param git the contents of `git.properties`, empty when there is none
    /// @return the commit, or null without one or when the worktree was not clean
    static @Nullable String build(Properties git) {
        return "false".equals(git.getProperty("git.dirty")) ? git.getProperty("git.commit.id.abbrev") : null;
    }

    private static Properties git() {
        ClassPathResource file = new ClassPathResource("git.properties");
        try {
            return file.exists() ? PropertiesLoaderUtils.loadProperties(file) : new Properties();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
