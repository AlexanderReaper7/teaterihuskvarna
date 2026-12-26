package se.teaterihuskvarna.login;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.springframework.boot.servlet.autoconfigure.MultipartProperties;
import org.springframework.boot.session.autoconfigure.DefaultCookieSerializerCustomizer;
import org.springframework.context.MessageSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.ott.OneTimeTokenAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.SessionManagementConfigurer;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.security.web.authentication.ott.GenerateOneTimeTokenFilter;
import org.springframework.security.web.authentication.ott.GenerateOneTimeTokenRequestResolver;
import org.springframework.security.web.authentication.ott.RedirectOneTimeTokenGenerationSuccessHandler;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.header.writers.frameoptions.XFrameOptionsHeaderWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.web.webauthn.management.UserCredentialRepository;
import org.springframework.security.web.webauthn.management.WebAuthnRelyingPartyOperations;
import org.springframework.session.config.SessionRepositoryCustomizer;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.session.jdbc.PostgreSqlJdbcIndexedSessionRepositoryCustomizer;
import org.springframework.session.security.web.authentication.SpringSessionRememberMeServices;
import org.springframework.util.StringUtils;
import se.teaterihuskvarna.content.ContentSettings;

/// The access rules and the two kinds of login, one filter chain each. Each
/// kind logs in by link or by passkey ([PasskeyLogin]).
///
/// Every path is denied unless a rule below grants it, as `docs/projektplan.md`
/// requires. A path no rule mentions answers 404 ([UnknownPaths]). The
/// administrator chain comes first and owns `/admin/**` and `/api/admin/**`;
/// the member chain takes every other request. Each chain has
/// its own login page, token store and lookup, because one address may belong
/// to both an account and an administrator account, and each page must look
/// only among its own kind.
///
/// Paths are Spring Security 7's default `PathPatternRequestMatcher` patterns
/// throughout, the same kind `requestMatchers(String)` builds, so `/admin/**`
/// also matches `/admin`.
///
/// CSRF protection stays on in both chains. A page sends the token as the
/// `_csrf` form field; a REST client reads it from `GET /api/csrf` and sends it
/// in the `X-CSRF-TOKEN` header. An unauthenticated request under `/api/`
/// gets 401 rather than a redirect to a page a client cannot use.
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
class SecurityConfiguration {

    private final LoginLinks links;
    private final LinkRequestLimiter limiter;
    private final JdbcClient jdbc;
    private final LoginSettings settings;
    private final List<LoginDirectory> directories;
    private final WebAuthnRelyingPartyOperations relyingParty;
    private final UserCredentialRepository passkeys;
    private final DeviceNames devices;
    private final ContentSettings content;
    private final ObjectProvider<DevelopmentLogin> development;

    /// The public pages with content from Sanity, which anyone may read and the
    /// Studio may show in its Presentation preview (R009). `/forhandsgranska`
    /// is where the preview starts and ends, and the webhook is Sanity's.
    private static final String[] CONTENT_PAGES = {
        "/",
        "/kalender",
        "/sitemap.xml",
        "/robots.txt",
        "/evenemang/**",
        "/nyheter",
        "/nyheter/**",
        "/om-foreningen",
        "/styrelsen",
        "/produktioner",
        "/ludde-priser",
        "/kontakt",
        "/partners",
        "/forhandsgranska/**",
    };

    /// The mail in a mailing's preview (R023), which
    /// `AdministratorMailingPageController` serves for the frame on the preview
    /// page.
    private static final String PREVIEWED_MAIL = "/admin/utskick/forhandsgranska/*";

    /// What the previewed mail may do, which is show itself. `sandbox` with no
    /// allowance gives the document an origin of its own and no script. The
    /// frame's `sandbox` attribute does the same, but only inside the frame,
    /// and this also holds when the address is opened in a tab. The mail
    /// carries its styles inline and its pictures by `https` address, so those
    /// two load and nothing else does. `frame-ancestors 'self'` lets this
    /// site's pages frame it and no other site's.
    private static final String PREVIEWED_MAIL_POLICY = "sandbox; default-src 'none'; img-src https:; "
            + "style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'self'";

    /// The largest upload request, from `spring.servlet.multipart.max-request-size`.
    private final long largestRequest;
    private final Clock clock;

    SecurityConfiguration(LoginLinks links, LinkRequestLimiter limiter, JdbcClient jdbc, LoginSettings settings,
            List<LoginDirectory> directories, WebAuthnRelyingPartyOperations relyingParty,
            UserCredentialRepository passkeys, MessageSource messages, ContentSettings content,
            MultipartProperties multipart, ObjectProvider<DevelopmentLogin> development, Clock clock) {
        this.clock = clock;
        this.content = content;
        this.development = development;
        this.largestRequest = multipart.getMaxRequestSize().toBytes();
        this.links = links;
        this.limiter = limiter;
        this.jdbc = jdbc;
        this.settings = settings;
        this.directories = List.copyOf(directories);
        this.relyingParty = relyingParty;
        this.passkeys = passkeys;
        this.devices = new DeviceNames(messages);
    }

    /// @param http Spring's builder for this chain
    /// @return the chain for `/admin/**` and `/api/admin/**`
    @Bean
    @Order(1)
    SecurityFilterChain administratorChain(HttpSecurity http) {
        LoginUrls urls = LoginUrls.of(LoginKind.ADMINISTRATOR);
        http.securityMatcher("/admin/**", "/api/admin/**");
        http.authorizeHttpRequests(requests -> requests
                .requestMatchers(urls.page(), urls.page() + "/**").permitAll()
                .anyRequest().hasRole("ADMINISTRATOR"));
        login(http, LoginKind.ADMINISTRATOR, settings.administratorSession());
        previewedMail(http);
        http.addFilterBefore(new ActiveLoginFilter(Directories.of(LoginKind.ADMINISTRATOR, directories)),
                AuthorizationFilter.class);
        return http.build();
    }

    /// @param http Spring's builder for this chain
    /// @return the chain for every request the administrator chain does not take
    @Bean
    @Order
    SecurityFilterChain memberChain(HttpSecurity http) {
        http.authorizeHttpRequests(requests -> requests
                .requestMatchers(CONTENT_PAGES).permitAll()
                .requestMatchers(
                        "/api/content/**",
                        "/api/sanity/webhook",
                        "/logga-in",
                        "/logga-in/**",
                        "/bli-medlem",
                        "/bli-medlem/**",
                        "/api/membership-applications",
                        "/api/membership-applications/**",
                        "/inbjudan",
                        "/api/invitations/**",
                        "/api/login-links",
                        "/api/csrf",
                        // Only the dev profile maps anything here; elsewhere
                        // these paths answer 404.
                        "/dev",
                        "/dev/login",
                        "/api/development/**",
                        "/error").permitAll()
                // The stylesheet, fonts, logo, favicon and scripts under
                // static/, which the pages link to. Named here rather than with Boot's
                // PathRequest.toStaticResources().atCommonLocations(), which
                // would also open /images/**, /webjars/**, /favicon.* and
                // /icons/icon-*, none of which this application serves.
                .requestMatchers(HttpMethod.GET, "/css/**", "/fonts/**", "/img/**", "/js/**").permitAll()
                // The same files by the address that names the build:
                // se.teaterihuskvarna.web.StaticFiles.
                .requestMatchers(HttpMethod.GET,
                        "/build/*/css/**", "/build/*/fonts/**", "/build/*/img/**", "/build/*/js/**").permitAll()
                .requestMatchers("/medlem", "/medlem/**", "/api/member", "/api/member/**").hasRole("MEMBER")
                .anyRequest().access(UnknownPaths.denied()));
        login(http, LoginKind.MEMBER, settings.memberSession());
        development.ifAvailable(configurer -> http.with(configurer, Customizer.withDefaults()));
        // Sanity signs the webhook instead, and cannot fetch a CSRF token first.
        http.csrf(csrf -> csrf.ignoringRequestMatchers(
                PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/sanity/webhook")));
        frames(http);
        // An administrator can delete a member, so a member's login needs the
        // same check as an administrator's.
        http.addFilterBefore(new ActiveLoginFilter(Directories.of(LoginKind.MEMBER, directories)),
                AuthorizationFilter.class);
        return http.build();
    }

    /// No page of the member chain may be shown in a frame, except that the
    /// Studio may show a content page in its Presentation preview. Spring's
    /// `X-Frame-Options: DENY` cannot name another site, so a content page gets
    /// `Content-Security-Policy: frame-ancestors` instead, which browsers obey
    /// in its place. Without a configured Studio, the content pages allow only
    /// this site itself.
    private void frames(HttpSecurity http) {
        RequestMatcher contentPage = new OrRequestMatcher(Arrays.stream(CONTENT_PAGES)
                .map(path -> PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, path))
                .map(RequestMatcher.class::cast)
                .toList());
        String ancestors = StringUtils.hasText(content.studioOrigin()) ? "'self' " + content.studioOrigin() : "'self'";
        http.headers(headers -> headers
                .frameOptions(options -> options.disable())
                .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(contentPage,
                        new StaticHeadersWriter("Content-Security-Policy", "frame-ancestors " + ancestors)))
                .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(new NegatedRequestMatcher(contentPage),
                        new XFrameOptionsHeaderWriter(XFrameOptionsHeaderWriter.XFrameOptionsMode.DENY))));
    }

    /// No administrator page may be shown in a frame, except that the mailing
    /// preview shows the previewed mail in one. That response gets
    /// `X-Frame-Options: SAMEORIGIN` and [#PREVIEWED_MAIL_POLICY], and every
    /// other one keeps Spring's `DENY`. `X-Content-Type-Options: nosniff` and
    /// `Cache-Control: no-store` are Spring's defaults on every response of the
    /// chain, the mail included.
    private static void previewedMail(HttpSecurity http) {
        RequestMatcher mail = PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, PREVIEWED_MAIL);
        http.headers(headers -> headers
                .frameOptions(options -> options.disable())
                .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(mail,
                        new StaticHeadersWriter("Content-Security-Policy", PREVIEWED_MAIL_POLICY)))
                .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(mail,
                        new XFrameOptionsHeaderWriter(XFrameOptionsHeaderWriter.XFrameOptionsMode.SAMEORIGIN)))
                .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(new NegatedRequestMatcher(mail),
                        new XFrameOptionsHeaderWriter(XFrameOptionsHeaderWriter.XFrameOptionsMode.DENY))));
    }

    /// Sets the session cookie to outlive the browser once someone logs in; see
    /// [LoginSuccessHandler] for why that is safe. A customizer rather than a
    /// `CookieSerializer` bean, because a bean of that type replaces Spring
    /// Boot's own serializer and with it every `server.servlet.session.cookie.*`
    /// property. Boot 4.1 already sets the same attribute when Spring Security is
    /// present, and `Lax` is `DefaultCookieSerializer`'s default; both are set
    /// here so neither silently depends on a default.
    ///
    /// The cookie's `Secure` flag is left to the serializer, which sets it when
    /// the request is secure. Behind Traefik that relies on
    /// `server.forward-headers-strategy`, set in `application.yaml`.
    ///
    /// @return the customizer Boot applies to its `DefaultCookieSerializer`
    @Bean
    DefaultCookieSerializerCustomizer sessionCookie() {
        return serializer -> {
            serializer.setRememberMeRequestAttribute(SpringSessionRememberMeServices.REMEMBER_ME_LOGIN_ATTR);
            serializer.setSameSite("Lax");
        };
    }

    /// Stores a session attribute with `INSERT ... ON CONFLICT DO UPDATE`.
    /// Spring Session's default is a plain `INSERT`, so two requests in one
    /// session that both add the same attribute, such as a form pressed twice
    /// that stores a flash message each time, make the second fail on the
    /// primary key with a 500.
    ///
    /// @return the customizer Boot applies to the session repository
    @Bean
    PostgreSqlJdbcIndexedSessionRepositoryCustomizer sessionAttributeUpsert() {
        return new PostgreSqlJdbcIndexedSessionRepositoryCustomizer();
    }

    /// Lists a person's sessions sorted by session, for [DeviceService]. Spring
    /// Session's own query is this one without the `ORDER BY`, and its reader
    /// starts a new session whenever a row belongs to another session than the
    /// row before. Once the tables grow, PostgreSQL joins them by hash and
    /// returns the rows in the order they lie in the attribute table, where an
    /// attribute added after the login lies apart from the rest. The session
    /// then came back as several partial copies, and the last one won: a device
    /// listed without its name, or left out because its end was missing.
    /// `SessionStoreIT` reproduces it.
    ///
    /// @return the customizer Boot applies to the session repository
    @Bean
    SessionRepositoryCustomizer<JdbcIndexedSessionRepository> sessionsListedInOrder() {
        return repository -> repository.setListSessionsByPrincipalNameQuery("""
                SELECT S.PRIMARY_ID, S.SESSION_ID, S.CREATION_TIME, S.LAST_ACCESS_TIME, S.MAX_INACTIVE_INTERVAL,
                    SA.ATTRIBUTE_NAME, SA.ATTRIBUTE_BYTES
                FROM %TABLE_NAME% S
                LEFT JOIN %TABLE_NAME%_ATTRIBUTES SA ON S.PRIMARY_ID = SA.SESSION_PRIMARY_ID
                WHERE S.PRINCIPAL_NAME = ?
                ORDER BY S.PRIMARY_ID
                """);
    }

    /// Where a membership application is posted, by the page and by the REST
    /// adapter. It sets the member login cookie, so that confirming it can log
    /// the new member in from the welcome page: `docs/decisions/0015`, "Logging
    /// in from the welcome page".
    private static List<String> applications(LoginKind kind) {
        return switch (kind) {
            case MEMBER -> List.of("/bli-medlem", "/api/membership-applications");
            case ADMINISTRATOR -> List.of();
        };
    }

    /// The one-time-token login, passkeys, the rate limit, the end of a login,
    /// logout, the entry point, the refusals and the session at login, all of
    /// which differ between the two chains only by kind.
    private void login(HttpSecurity http, LoginKind kind, Duration sessionLifetime) {
        LoginUrls urls = LoginUrls.of(kind);
        HashedTokenService tokens = new HashedTokenService(kind, links, jdbc, clock);
        LoginDirectory directory = Directories.of(kind, directories);
        DirectoryUserDetails users = new DirectoryUserDetails(directory);
        http.oneTimeTokenLogin(login -> login
                .tokenService(tokens)
                // Without an explicit provider the configurer looks up a single
                // UserDetailsService bean, and there is one per kind, not one.
                .authenticationProvider(new OneTimeTokenAuthenticationProvider(tokens, users))
                .tokenGeneratingUrl(urls.page())
                .loginProcessingUrl(urls.link())
                .loginPage(urls.page())
                .showDefaultSubmitPage(false)
                .generateRequestResolver(emailField(settings.linkLifetime()))
                .tokenGenerationSuccessHandler(new RedirectOneTimeTokenGenerationSuccessHandler(urls.sent()))
                .authenticationConverter(BoundLogin::from)
                .authenticationSuccessHandler(
                        LoginSuccessHandler.byLink(clock, sessionLifetime, devices, urls.success()))
                .authenticationFailureHandler(failure(urls)));
        http.with(new PasskeyLogin(kind, relyingParty, passkeys, directory, sessionLifetime, devices, clock),
                Customizer.withDefaults());
        http.addFilterBefore(new LoginExpiryFilter(clock), AuthorizationFilter.class);
        http.addFilterBefore(new LinkRequestLimitFilter(limiter, urls), GenerateOneTimeTokenFilter.class);
        http.addFilterBefore(new LoginBrowserFilter(urls, settings.linkLifetime(), applications(kind)),
                LinkRequestLimitFilter.class);
        http.logout(logout -> logout
                .logoutUrl(urls.logout())
                .logoutSuccessUrl(urls.loggedOut()));
        RefusedRequests refused = new RefusedRequests(urls);
        http.addFilterBefore(new OversizeUploadFilter(refused, largestRequest), CsrfFilter.class);
        http.exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(entryPoint(urls))
                .accessDeniedHandler(refused));
        // A new session at login, not the same row under a new id, which is
        // Spring's default. Spring Session JDBC saves a session by its row and
        // writes the id with it, so a request that loaded the session before the
        // login and saves after it, such as a font the link page is still
        // loading, would put the old id back and lose the login. With a new row
        // that save finds nothing to update. PasskeyLogin reads the same
        // strategy, so this covers both ways in.
        http.sessionManagement(sessions -> sessions
                .sessionFixation(SessionManagementConfigurer.SessionFixationConfigurer::migrateSession));
        // Spring saves a refused anonymous request in the session, to go back
        // to after login. LoginSuccessHandler always goes to the chain's own
        // page and never reads it, so the save only wrote a session row for
        // every refused request, a bot's 404s included.
        http.requestCache(cache -> cache.disable());
    }

    /// Reads the address from the form field `email`, not Spring's `username`,
    /// and asks for the configured lifetime. Spring's default request says 5
    /// minutes, which would disagree with the token [LoginLinks] stores. The
    /// browser's value comes from [LoginBrowserFilter], which ran first.
    ///
    /// A blank field gives null, which makes Spring's filter pass the request
    /// on. [LinkRequestLimitFilter] has already sent a blank form back, so that
    /// does not happen in practice.
    private static GenerateOneTimeTokenRequestResolver emailField(Duration linkLifetime) {
        return request -> {
            String email = request.getParameter("email");
            String browser = LoginBrowser.read(request);
            if (!StringUtils.hasText(email) || browser == null) {
                return null;
            }
            return new BoundLinkRequest(email, linkLifetime, browser);
        };
    }

    /// A wrong code goes back to the page it was typed on, which says so. A
    /// link that fails goes to the login form, as before codes existed.
    private static AuthenticationFailureHandler failure(LoginUrls urls) {
        AuthenticationFailureHandler link = new SimpleUrlAuthenticationFailureHandler(urls.failure());
        AuthenticationFailureHandler code = new SimpleUrlAuthenticationFailureHandler(urls.sent() + "?fel");
        return (request, response, exception) -> {
            boolean byCode = !StringUtils.hasText(request.getParameter("token"));
            (byCode ? code : link).onAuthenticationFailure(request, response, exception);
        };
    }

    /// 404 for a path no rule mentions, then 401 under `/api/`, and a redirect
    /// to the login page everywhere else.
    ///
    /// Built whole and set as the chain's only entry point, rather than added
    /// with `defaultAuthenticationEntryPointFor`. That method falls back to the
    /// first entry point registered when no matcher applies, which would be
    /// the 401, so a request for a page that did not ask for HTML, such as one
    /// from curl, would get 401 instead of the login page.
    private static AuthenticationEntryPoint entryPoint(LoginUrls urls) {
        return DelegatingAuthenticationEntryPoint.builder()
                .addEntryPointFor(
                        (request, response, refused) -> UnknownPaths.notFound(request, response),
                        UnknownPaths.MARKED)
                .addEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), RefusedRequests.API)
                .defaultEntryPoint(new LoginUrlAuthenticationEntryPoint(urls.page()))
                .build();
    }
}
