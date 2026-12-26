package se.teaterihuskvarna.web;

import java.io.IOException;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/// Answers the addresses [StaticFiles] gives the files under `static/`.
///
/// The running build's files may be kept for a year. A page an earlier build
/// drew, open since before a deploy, may still ask for a file under that
/// build's address. It gets the file as it is now, and no browser may keep it:
/// a rollback would make the address current again, with other contents.
///
/// `SecurityConfiguration` opens the same four directories under these
/// addresses as under the plain ones. Everything else here is denied.
@Configuration(proxyBeanMethods = false)
class StaticFilesConfiguration implements WebMvcConfigurer {

    private static final String FILES = "classpath:/static/";

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (StaticFiles.BUILD != null) {
            registry.addResourceHandler(StaticFiles.BUILDS + StaticFiles.BUILD + "/**")
                    .addResourceLocations(FILES)
                    .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable());
        }
        registry.addResourceHandler(StaticFiles.BUILDS + "*/**")
                .addResourceLocations(FILES)
                .setCacheControl(CacheControl.noStore())
                .resourceChain(false)
                .addResolver(new AnyBuild());
    }

    /// Finds the file after the commit in the path.
    private static final class AnyBuild extends PathResourceResolver {

        @Override
        protected @Nullable Resource getResource(String resourcePath, Resource location) throws IOException {
            return super.getResource(resourcePath.substring(resourcePath.indexOf('/') + 1), location);
        }
    }
}
