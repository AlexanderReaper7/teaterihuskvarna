---
created: 2026-09-23
provenance: unreviewed
description: How members and administrators log in.
---

# 0015: Login links on Spring Security

Amended on 2026-11-11, the choice the user's and the reasons an agent's. The mail to an address that already has an account carries a login link bound to the browser that filled in the form, under "Bli medlem from an address that already has an account".

Amended on 2026-11-11, the choice the user's and the design an agent's. Confirming a membership application in the browser that sent the form logs the new member in from the welcome page (#47), under "Logging in from the welcome page".

Amended by an agent on 2026-11-11. The page a link opens says "Du loggas in" and shows its button only when it is still there after 5 seconds, or at once without JavaScript (#214).

Amended by an agent on 2026-12-26. An administrator's change of a member's email address ends the member's logins, which the user approved that day.

Amended by an agent on 2026-11-10. Deleting a member removes an account, so the member chain runs the active-login check too.

Amended by the user on 2026-11-10. Each client IP address has its own allowance of link requests per address, under "What each limit counts".

## Decision

Members and administrators log in with Spring Security 7.1.1's one-time-token login. The flow is Spring's: the filter that takes an address and generates a token, the filter that takes a token and logs in, the session, CSRF and the access rules. This project supplies the parts that Spring's defaults get wrong for it: a token store that keeps hashes, a lookup that says nothing about unknown addresses, a rate limit, mail sent after the response, and a cookie that makes a link work only in the browser that asked for it. They live in `se.teaterihuskvarna.login`.

Sessions live in PostgreSQL through Spring Session JDBC 4.1.1. A login ends a fixed time after it starts, and the person sees and ends their logins on other devices. Flyway owns every table involved: V2 for tokens and rate limit rows, V3 for sessions, V5 for binding tokens to a browser.

The rules this has to meet are in [projektplan.md](../projektplan.md), "Member login must not reveal membership".

Passkeys are a second way in, beside the link, and have their own record: [0016](0016-passkeys-beside-links.md).

## Why Spring's flow and not one written here

The user does not want to own authentication code. A hand-rolled flow means writing and maintaining the session fixation defence, the CSRF check on the link, the security context handling and the logout, all of which Spring Security already ships and tests. What remains here is a token store and some glue, which is small enough to read in one sitting.

## The store keeps hashes, not tokens

`one_time_token.token_hash` holds the SHA-256 of the token, never the token. Someone who reads the table or a backup gets no link that works.

The hash is unsalted and fast, on purpose. Salts and slow hashes defend secrets people can guess, such as passwords. A token is 256 random bits from `SecureRandom` (`Tokens.newToken`), so there is nothing to guess, and the hash only has to be one way.

A token is consumed with one `DELETE ... RETURNING`, so of two concurrent clicks on the same link exactly one gets a row back. One statement leaves no gap between the check and the delete to reason about.

## Known and unknown addresses look the same

Spring's `GenerateOneTimeTokenFilter` passes whatever the token service returns straight to the success handler, without a null check (read from the 7.1.1 bytecode). So the token service always returns a token, one that is never stored or sent. The success handler redirects to the same "link sent" page in both cases.

The request thread does only what every request does: the CSRF check, the rate limit insert, the redirect. The directory lookup, the token insert and the mail run afterwards on a background executor (`Background`, then `Mailer`). An SMTP round trip on the request thread would make a known address answer measurably slower than an unknown one, and so would the token insert, on a smaller scale. The membership application form works the same way: after validation and the rate limit, the account lookup, the application upsert and the mail all run in the background.

The link in the mail opens a page with a form that POSTs the token. Mail scanners follow GET links to check them, and a link that logged in on GET would be spent before its owner clicked it.

2026-09-23: a script on that page, [`static/js/login-link.js`](../../src/main/resources/static/js/login-link.js), submits the form as soon as the page loads, so a person who follows the link is logged in without pressing anything. The button stays for browsers without JavaScript. This keeps out scanners that only fetch the HTML. Some gateways open links in a headless browser that runs JavaScript, and those will still spend the token; for such a mailbox the page behaves as if the server logged in on GET. Logging in on GET was rejected for that reason: it would lose every scanned mailbox rather than only those. The script is a file rather than inline, so a later Content-Security-Policy need not allow inline script.

The page stays on screen until the answer to that POST comes back: 960 ms on 2026-11-11 in Chromium with 150 ms latency, 1.6 Mbit/s down and an empty cache, 20 to 50 ms on the local stack. Headed "Logga in" with a "Logga in" button, it looked like the login page for that moment (#214). Since 2026-11-11 it is headed "Du loggas in", and [`site.css`](../../src/main/resources/static/css/site.css) keeps the line "Händer inget? Tryck på knappen." and the button hidden for 5 seconds, so they show only if the script was blocked or failed or the answer is slow. Under `@media (scripting: none)` they show at once. A page that came back stale keeps the login heading and shows the button at once, since its script does not press it. An agent chose the wording and the 5 seconds.

## A link works only in the browser that asked for it

Since 2026-09-23. Before that, anyone could ask for a link to their own address and send it to someone else, in a mail or a chat message. The other person would click it and be logged in as the sender, and anything they then typed, such as their own contact details, would land in the sender's account. That is login CSRF. A review raised it that day, and the user rejected fixes that depend on the person reading the page carefully: nobody checks whose name is in the corner before typing.

Asking for a link sets a cookie, `login-browser` (`LoginBrowser`, `LoginBrowserFilter`), and the token row stores its SHA-256 in `browser_hash`. The POST that redeems a link has to carry the same cookie, or it redeems nothing and leaves the row alone, so the link still works where it was asked for. The cookie is a random value of 256 bits, like a token. A browser that asks again keeps its value, so its older links keep working. Every request for a link gets the cookie, whether the address is known, unknown or over the rate limit, so the response still does not tell them apart.

The cost is the person who asks on a laptop and reads the mail on a phone. That includes an iPhone whose mail program opens links in its own browser. So the mail also carries a six digit code, which the person types on the "link sent" page that the asking browser is still showing. The code is bound to the browser in the same way, its hash is in `code_hash`, and redeeming it deletes the row, just as the link does. Opening the link in another browser shows a page that says to type the code there or to ask for a new link here ([`login/elsewhere.jte`](../../src/main/jte/login/elsewhere.jte)), rather than a button that would fail.

The mail says, next to the code: "Ge aldrig koden till någon. Föreningen frågar aldrig efter den." A code brings a risk the link did not have: someone can phone the person and ask them to read it out, the usual scam with WhatsApp codes. That attacker needs the person's help. The link attack needed nothing but a click.

How other services handle it, looked up on 2026-09-23:

- [Supabase's PKCE flow](https://supabase.com/docs/guides/auth/sessions/pkce-flow) keeps a secret in the browser that asked, and its [passwordless docs](https://supabase.com/docs/guides/auth/auth-email-passwordless) say the link works only there. [Its users report](https://github.com/orgs/supabase/discussions/15708) the cost on phones whose mail program opens links in its own browser.
- [Clerk](https://clerk.com/docs/guides/secure/best-practices/protect-email-links) calls it "Require the same device and browser" and turns it on by default.
- [Auth0's email magic link](https://auth0.com/docs/authenticate/passwordless/authentication-methods/email-magic-link) requires the request and the link to happen in the same browser.
- [Slack](https://slack.com/help/articles/212681477-Sign-in-to-Slack) mails a code that is typed where the person asked. A code alone would meet the threat as well, but requirement R010 asks for "engångslänk i e-post".

This design uses both: a link bound to the browser, and a code for every other case. No large site that sends both in the same mail was found, and none was looked for beyond these four.

### How strong the code is

A code allows five tries (`HashedTokenService.CODE_TRIES`), and a wrong code does not spend the link. The tries are counted in the `UPDATE` that finds the rows, so guesses sent at once cannot get more than five between them. `LoginIT.codeGuessesSentAtOnceStillStopAtFive` sends 20 at once. It was checked to fail when the count moved to a separate statement, with a 50 ms pause added between the two statements to widen the race.

An attacker who guesses from their own browser can ask for 5 links an hour to a victim's address (`requests-per-address-and-client`), with 5 tries each: 25 guesses an hour against a million codes. That is 1 in 40 000 per hour, about 1.8% over 30 days and about 20% over a year of guessing without pause. The victim gets 120 mails a day meanwhile, so the attack is loud. Eight digits would bring the year down to about 0.2%. The user kept six digits on 2026-09-23 with these numbers in front of them.

Since 2026-11-10 those numbers hold for an attacker on one IP address. One who asks from two or more gets 10 links an hour, the address's total (`requests-per-address`): 50 guesses an hour, which is 1 in 20 000 per hour, about 3.5% over 30 days and about 35% over a year of guessing without pause, with 240 mails a day to the victim. The user chose the allowance per IP address that day, and has not seen these numbers beside the six digits.

### Limits

- **The code's timing.** The code is checked on the request thread, and the `UPDATE` finds a row only if this browser asked for a link to a known address. A browser that asked about an unknown address gets the same redirect, a fraction of a millisecond sooner. The difference was not measured. Each sample costs a link request, which the rate limit caps at five an hour per address for one client and ten for all clients, and the difference sits under the noise of an internet round trip.
- **Cookies set from a sibling host.** A page on another host under the same domain, such as an old WordPress site on `www.` while the application runs elsewhere, can set a `login-browser` cookie for the parent domain with the same path. It could plant the attacker's value in the victim's browser and bring the attack back. The `__Host-` name prefix stops that, but it requires `Path=/` and `Secure`, so the cookie would go with every request on the site and not at all over plain HTTP in development. The cookie uses the login page's path instead, the way the passkey offer cookie does in [0016](0016-passkeys-beside-links.md). Whether any sibling host will exist depends on the open question about the WordPress site in [open-questions.md](../open-questions.md).
- **Consent.** The cookie is set when the person asks to log in, is needed to log in, and lasts as long as a link, one hour. Article 29 Working Party Opinion 04/2012 lists authentication cookies among those exempt from consent. The privacy text should still name it.
- **The REST adapter.** An API client has to keep the cookie from the request for a link to the POST that logs in, as a browser does.

### Bli medlem from an address that already has an account

Before 2026-09-23, the form mailed such an address a login link. The form set no `login-browser` cookie then, so that link was bound to nobody. From 2026-09-23 the mail said the address already belongs to a member and linked to the plain login page, `/logga-in`, with no token. The user chose this that day, at the cost of one extra step for a member who applied again: type the address on the login page.

Since 2026-11-11 the form sets the cookie ("Logging in from the welcome page"), and the mail carries a login link bound to the browser that filled in the form, with the plain login page below it for another device. The user chose this that day, after the agent's account of it. The reasons that follow are the agent's.

- The link is bound as a link from the login page is, so passing the mail on logs nobody in, and in another browser the link leads to `/logga-in` (`ELSEWHERE_WITHOUT_CODE`).
- It has no code (`LoginLinks.createWithoutCode`). A code is typed on the login page's "link sent" page in the browser that asked, which the applicant never saw, so a code would only add guesses.
- The form shares the login page's rate limit, so it sends nobody more mails or links than the login page does. Someone who types another member's address gets a link mailed to that member and bound to their own browser, which neither of them can use, as on the login page.
- The mail expires with its link, an hour, as a login mail does. A caller that set no cookie gets the earlier mail, with the login page only, retried until it is sent. Both adapters always set one.

### Logging in from the welcome page

Since 2026-11-11 (#47). That day the user chose, from options an agent gave, that confirming a membership application logs the new member in when it happens in the browser that sent the form, in the same pull request as #214. The rest of this section is the agent's.

The welcome page after Bekräfta used to link to `/logga-in`, where the new member typed the address again and waited for a login mail. The confirmation link alone cannot log anyone in. It proves only that someone read the mail within 24 hours, and it works in any browser. Logging in on it would bring back the login CSRF above, through the form: someone applies with their own address and passes the confirmation link on, and whoever confirms is logged in to the sender's new account and types their own details into it.

So the form sets the member `login-browser` cookie, in both adapters and in every case, as a request for a login link does (`LoginBrowserFilter`), and the application stores the cookie's hash in `membership_application.browser_hash` (V18). Confirming creates a login link for the new account bound to that hash (`LoginLinks.createWithoutCode`). No mail carries it, and it has no code. The welcome page's "Logga in" opens it on the page a mailed link opens:

- In the browser that applied, that page logs in as it does for a mailed link, through Spring's filter.
- In any other browser, or once the cookie has expired, `LoginLinks.open` answers `ELSEWHERE_WITHOUT_CODE`, and the page sends the person to `/logga-in`, as the welcome page did before. The page that says to open the link where it was asked for would point to a code that does not exist.
- The REST adapter returns the token as `loginToken` in the confirmation's answer. A client posts it to `/logga-in/lank` with the cookie the application set, as it does a mailed token.

The login proves what a mailed link proves: someone read the mailbox, in the browser that asked, once. The cookie lasts as long as a login link, an hour from the form, so a confirmation more than an hour after applying confirms without logging in, and the link itself lasts an hour from the confirmation. A code typed on the "link sent" page never matches it, because `HashedTokenService` skips rows without a code.

The cost is a member login link waiting in the same browser. The form's request does not carry the cookie, whose path is the login page's, so the form sets a new value, and a member login link that browser asked for earlier stops working there. An application sent before V18 has no browser hash, and its welcome page links to `/logga-in` as before.

## Sessions in PostgreSQL

A member login lasts 30 days ("A login ends a fixed time after it starts"). In memory, every deploy would end it. Spring Session JDBC keeps sessions in `SPRING_SESSION`, so they survive a restart. They do not survive a restore from a backup: `SESSION_ID` is the cookie's value in plain text, so [`backup.sh`](../../scripts/backup.sh) leaves the rows of both session tables out of the dump, and everyone logs in again ([runbook](../runbook.md)).

`spring.session.jdbc.initialize-schema` is `never`, and V3 creates the tables instead. V3 is `schema-postgresql.sql` from the spring-session-jdbc 4.1.1 jar, and on 2026-09-23 it was identical to that file apart from its header comment and tabs turned to spaces. Upgrading Spring Session means comparing the two again.

`SPRING_SESSION.PRINCIPAL_NAME` is indexed and holds `SignedIn.getUsername()`, such as `administrator:7`. Removing an administrator deletes every session under that name, so the removal takes effect at once rather than when the 8 hours run out.

That delete misses one session. A login that looked the administrator up just before the removal committed writes its session row just after the delete, and the row works for 8 hours. So since 2026-09-23 every request in the administrator chain also asks whether the administrator is still active, and deletes the session if not (`ActiveLoginFilter`). The user chose this after a review that day. The other fix considered was deleting the sessions after the removal commits, which narrows the window without closing it.

The cost was measured the same day on the e2e stack, 5 000 sequential keep-alive requests after 2 000 warm-up, two runs per build. Median milliseconds without the check, then with it:

| Path | Without | With |
| --- | --- | --- |
| `/admin` | 1.192, 1.130 | 1.203, 1.115 |
| `/api/admin/administrators` | 1.009, 1.004 | 0.964, 1.060 |

The difference is smaller than the spread between two runs of the same build. By itself, the lookup (`removed_at IS NULL` by primary key) took 0.014 ms in `pgbench`. Spring Session's own load of the session takes 0.023 ms. Members get the same check since 2026-09-28: `MemberService.delete` removes a member's account and ends its sessions, and the member chain runs `ActiveLoginFilter` too. The measurement above covers only the administrator chain.

Since 2026-12-26 a new email address on an account ends its logins the same way. `MemberService.update` deletes the account's sessions and passkeys when the address changes, and `ActiveLoginFilter` also refuses a session whose address is no longer the account's, which covers a login that raced the change. Before that, a login made through the old address went on working and could be extended, 30 days at a time. Saving the form with the same address, or the same one in other capitals, ends nothing. The lookup is the one the filter already did.

## A login ends a fixed time after it starts

Since 2026-09-23 a member login lasts 30 days and an administrator login 8 hours, counted from the login, however often it is used (`LoginSession`, `LoginExpiryFilter`). Before that the same numbers were Spring Session's idle timeout, so a login used once a month lasted for ever, and a stolen session cookie did too. The user chose a fixed end for both kinds that day.

The end is a session attribute, set at login by `LoginSuccessHandler` for a link and a passkey alike. A filter in both chains, before the access rules, deletes a logged-in session whose end has passed, and a logged-in session without an end, which only one from before the change can be. The access rules then answer as for anyone: the login page, or 401 under `/api/`. Spring Session's idle timeout stays set to the same length, only so that its cleanup job deletes rows nobody comes back to.

Two minutes before the end, every logged-in page beeps once, counts down and offers "Fortsätt vara inloggad", which starts the full 30 days or 8 hours again ([`static/js/session.js`](../../src/main/resources/static/js/session.js), `DeviceService.extend`). The user chose one click, a restart of the full period and two minutes on 2026-09-23. At the end, or when the server says the login is gone, the page stays and says the person is logged out, with a link to the plain login page and never a login link, because the user asked that a login that ended must not be one click away from starting again. Browsers play sound only on a page the person has clicked or typed on, so on a page left untouched the beep stays silent and only the text shows.

The countdown is in the member's and the administrator's layout, through [`tag/loginCountdown.jte`](../../src/main/jte/tag/loginCountdown.jte), so a page under `/medlem` or `/admin` has it without asking for it. `CountdownAdvice` keeps what it needs on the request before the page renders, and the tag reads it from there (`LoginCountdown`). The countdown carries its own CSRF token, because a page such as `/medlem/handlingar` has no form to borrow one from. Extending is a request in the background, and nothing loads the page again, so what is typed in a form stays, and a page whose login has ended still shows it. An agent put the countdown on every page on 2026-11-10, after a review found that an administrator writing a mailing on `/admin/utskick` got no warning: only the two start pages had it, and the first press after the end led to the login page without the text. A login of 8 hours is under the 20 hours WCAG 2.2.1 exempts, so the criterion applies, and R006 covers it.

The page gets the seconds left rather than the time of the end, since the computer's clock may be wrong. It asks the server again before it warns, at zero, and when the tab comes back into view after a minute or more, because another tab may have extended the login or another device may have ended it. Each question counts as a use and moves "Senast använd" below. Extending changes only the attribute. The session keeps its id, and the cookie needs no new expiry, since the login already set it to last as long as the browser keeps it.

### Logged-in devices

`/medlem` and `/admin` list the devices the person is logged in on, and the REST adapter has the same list under `/api/member/devices` and `/api/admin/devices`. Each row shows a name read from the `User-Agent` at login, such as "Firefox på Windows" (`DeviceNames`), when it logged in, when it was last used, "den här enheten" for the asking one, and a button that logs it out. "Logga ut överallt annars" ends all but the asking one. The user chose these columns on 2026-09-23, for members and administrators both.

A device is a row in `SPRING_SESSION`, found through the principal name index that removing an administrator already uses. The name is the second session attribute beside the end, so the list needs no table of its own. No IP address is stored: a name is enough to tell one's own phone from one's laptop, and an address would be more personal data to keep and to delete. "Logged in" is the session's creation time, which is the login's time because a login moves the session to a new row. "Last used" is Spring Session's last access time.

A device's id in the list is the SHA-256 of its session id, never the session id itself, which is the cookie value and would log in whoever reads it. Ending a device looks the id up among the asking person's own sessions only, so another person's id is a 404. Ending the asking device goes through the request's own session, which Spring Session then deletes.

`DeviceNames` and [`static/js/passkey.js`](../../src/main/resources/static/js/passkey.js) read the `User-Agent` with the same two tables, since a new passkey is named the same way. The duplication is a smell: naming the passkey on the server would leave one table.

## Two filter chains

One address may belong to both an account and an administrator account, so one lookup cannot decide who is logging in. Each login kind has its own filter chain, token service and authentication provider, under `/logga-in` and `/admin/logga-in`. The token row records its kind, and a member token cannot log in on the administrator page.

Both chains keep the security context in the same session attribute, so a browser holds one login at a time. Logging in as the other kind replaces the first.

A page the login does not reach, such as `/admin` for a member, sends the person to that chain's login page, where an anonymous visitor goes too. Spring's default is a 403, which showed the Whitelabel error page; `RefusedRequests` replaced it on 2026-09-23. Under `/api/` it stays 403. The administrator login page says it is for administrators and links to the member one, because that is where a member lands. It does not check who is logged in: the user asked on 2026-09-23 only that the page make clear whose it is.

A path no rule mentions, such as `/finns-inte`, answers 404 for everyone, anonymous or logged in, since 2026-09-23. Before that it sent the person to log in, which cannot help: no login reaches a page that does not exist. The last rule still denies the request, so the plan's "deny unless a rule grants it" holds and a controller added later stays shut until a rule names it. The rule marks the request as it denies it, and the refusal handlers answer a marked request with 404 (`UnknownPaths`). That keeps the rules the only list of paths. Under `/api/` the 404 has no body, as the 401 there has none. The cost is that anyone can tell an unknown path from one behind a login, which the plan does not forbid. Browsers see one error page, for this 404 and for every other error (`ErrorPage`), in place of Whitelabel.

A form whose CSRF token no longer matches a session, because the browser restarted or the session timed out while the page stayed open, goes back to its page with a line asking the person to send it again. The address they typed is lost. The user kept it that way on 2026-09-23 over two ways to keep the address. Carrying it in the redirect puts an address in the URL, and so in browser history and access logs. Dropping the CSRF check on the two forms that ask for a link would make an exception to a rule every other form follows. Typing an address again after a browser restart costs less than either.

## A new session row at login

Logging in moves the session to a new row (`migrateSession`), rather than giving the same row a new id, which is Spring's default (`changeSessionId`). Changed on 2026-09-23, after the e2e suite lost logins. Spring Session JDBC 4.1.1 saves a session by its row and writes the id with it, so a request that loaded the session before the login and saved after it put the old id back, and the browser's new cookie found nothing. Static files load the session too, and the link page submits while its fonts are still loading, so this hit the first visit from a phone: 17 of 20 attempts in the e2e test. With a new row, the late save finds no row to update. The cost is copying the session's attributes at every login, a few rows.

Spring's request cache is off in both chains since 2026-09-23. It saves a refused anonymous request in the session, to go back to after login, but `LoginSuccessHandler` always goes to the chain's own page and never reads it. Each save still wrote a session row, so every refused request, a bot's 404s included, left one in the database until it expired. Going back to the page someone first asked for would need that cache, and turning it on again means `LoginSuccessHandler` reading it too.

## The REST adapter shares the filters

[0014](0014-one-service-layer-two-adapters.md) requires that anything the site can do, the API can do. Login is the one capability that is not a service method: the filters are the login. So the API has no login endpoint of its own. An API client fetches a CSRF token from `GET /api/csrf` and posts form data to the same URLs the pages post to. Parity comes from sharing the filter, not from a second endpoint that would have to stay in step with it. The client keeps the `login-browser` cookie between the two POSTs, as a browser does ("A link works only in the browser that asked for it").

## The rate limit answers like a success

A filter in front of the token filter counts link requests per address, per client IP address and per pair of the two in `link_request` (`LinkRequestLimiter`). Over a limit, it answers with the same redirect a successful request gets and sends nothing. A distinct error would tell a caller the address had been asked for recently, which is itself a hint that it exists.

The client IP address is the one Traefik forwards: `server.forward-headers-strategy: native` in [`src/main/resources/application.yaml`](../../src/main/resources/application.yaml), with the reasoning beside it.

### What each limit counts

The user chose on 2026-11-10 to give each client IP address its own allowance per address: "i think doing it by IP is a good idea". The choice closes what the first fix for finding C4 of the review of that day left open: whoever sent 5 requests an hour with another person's address held that address at its limit, and its owner could get no link. The agent had recommended a cookie that marks a browser that has logged in before, and the third choice was to leave it and act on the log line. The rest of this section is an agent's, written the same day, and a default the user has not reviewed.

- One client's allowance for one address is 5 requests an hour by default (`requests-per-address-and-client`). It counts the requests that were let through for that address from that client. Whoever uses it up with another person's address has used up their own allowance, and the owner still has theirs.
- An address's total is 10 an hour by default (`requests-per-address`), counted over every client. Without a total, clients on many IP addresses could send one address mail without end. The agent chose 10 because it is the lowest total that leaves the owner a whole allowance beside one other client's. Each further 5 makes holding the address at its total take one more IP address, and gives a guesser 25 more tries an hour at the code ("How strong the code is").
- A client counts every request it made, for any address and refused ones too, 20 an hour by default (`requests-per-client`), so a client that keeps asking stays over its limit instead of getting a new allowance each hour.
- A client is an IPv4 address, or the /64 network of an IPv6 address, written as `2001:db8:1:2::/64`, and that is what `link_request.client_address` holds. A connection that has one IPv6 address has every address in its /64, so counted by the whole address it would be a new client with each request.
- A refused request is stored with an empty address, so it counts against its client and against no address. Counted against the address, as it was until 2026-11-10, it let a client over its own limit fill any address's count by posting that address, and it kept a person who tried again while over the limit over it for as long as they tried.
- Each refusal is logged at WARN with the limit that refused it, as in `Refused a request for mail: over the limit of 5 per address from one client in PT1H`, so an address held at its total shows in the log as `10 per address`. The line holds neither the address nor the client IP address.
- The membership application form goes through the same limiter with the same counts, so requests on the login page use up what the form allows the same address, and the other way round.
- `LinkRequestLimiterIT` proves the counting, the IPv6 network and the log lines, `LoginIT` that requests sent at once stop at the allowance and at the total, and `MembershipApplicationIT` that the form is limited.
- Left open: clients on two or more IP addresses can together hold another person's address at its total. That person cannot get a link meanwhile, and gets 10 mails an hour they cannot use, because a link works only in the browser that asked for it. So can someone on the owner's own IP address, such as the same home network, who uses the allowance the owner would have used. A member with a passkey ([0016](0016-passkeys-beside-links.md)) logs in without mail and is not affected.

## Rejected

- **Spring's `JdbcOneTimeTokenService`.** It stores the token itself in `one_time_tokens.token_value`: its insert is `INSERT INTO one_time_tokens (token_value, username, expires_at) VALUES (?, ?, ?)`, and the value is `UUID.randomUUID().toString()` (read from the spring-security-core 7.1.1 bytecode on 2026-09-23). A read of the database or a backup would yield working links for every unexpired token. It also keys tokens by username alone, with no room for two login kinds.
- **A token filter written here.** It is the same work as the flow above with none of Spring's tests behind it.
- **Magic links from an external identity provider.** That is another processor holding the member register's addresses, with its own processor terms, per the personal data section of [projektplan.md](../projektplan.md). It buys nothing Spring's filter does not already do.
- **In-memory sessions.** A deploy would log everyone out, and a 30-day member session would last until the next push to `main`.
- **A link that approves the browser that asked.** Some flows log in the waiting tab once the link is opened anywhere, which covers laptop to phone for free. It turns login CSRF into account takeover: the attacker asks for a link to the victim's address from their own browser, the victim clicks it, and the attacker is logged in as the victim. [Clerk](https://clerk.com/docs/guides/secure/best-practices/protect-email-links) names this attack as the reason its setting defaults to on.
- **Showing whose account the page is logged in to, and trusting the person to notice.** The user rejected it on 2026-09-23: nobody reads the page that closely.

## What it costs to undo

Swapping the token store for Spring's means a table rename and accepting plaintext tokens. Unbinding links from the browser means dropping `LoginBrowserFilter`, the browser condition in `HashedTokenService` and the code, and brings back login CSRF. Dropping the welcome page's login and the link in the mail to a member who applied again means dropping the cookie on the application paths, `LoginLinks.createWithoutCode` and `ELSEWHERE_WITHOUT_CODE`; the column and the nullable code can stay. Going back to in-memory sessions means deleting one dependency and V3's tables through a new migration, and losing the list of logged-in devices, which reads the session table. Going back to sessions that slide with use means dropping `LoginExpiryFilter`, the countdown and the extend endpoints; the two attributes can stay. Dropping Spring's flow for one written here means owning everything listed under "Why Spring's flow".
