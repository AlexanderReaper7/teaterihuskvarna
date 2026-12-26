@import se.teaterihuskvarna.web.PageMetadata
@import gg.jte.Content
@import se.teaterihuskvarna.web.Copy
@import se.teaterihuskvarna.web.Navigation
@import se.teaterihuskvarna.web.StaticFiles
@param Copy copy
@param String title
@param Content content
@param boolean preview = false
@param String mainClass = null
@param PageMetadata metadata = null
<!DOCTYPE html>
<html lang="sv">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <meta name="color-scheme" content="light">
    <title>@if(title == null)${copy.text("site.name")}@else${copy.text("site.pageTitle", title)}@endif</title>
    @if(metadata != null)
        <meta name="description" content="${metadata.description()}">
        <link rel="canonical" href="${metadata.url()}">
        <meta property="og:title" content="${metadata.title()}">
        <meta property="og:description" content="${metadata.description()}">
        <meta property="og:type" content="${metadata.type()}">
        <meta property="og:url" content="${metadata.url()}">
        <meta property="og:image" content="${metadata.image()}">
        <meta property="og:image:alt" content="${metadata.imageAlt()}">
        <meta property="og:locale" content="sv_SE">
        <meta property="og:site_name" content="${copy.text("site.name")}">
    @endif
    @if(preview || metadata == null)
        <meta name="robots" content="noindex, nofollow">
    @endif
    <link rel="icon" href="${StaticFiles.url("/img/favicon.png")}" type="image/png">
    <link rel="stylesheet" href="${StaticFiles.url("/css/site.css")}">
    <%-- Not deferred, so it runs before the body is parsed and the first paint has the menu collapsed
         on a narrow screen: /js/menu.js. A file and not an inline script, which no template has. --%>
    <script src="${StaticFiles.url("/js/menu.js")}"></script>
    <script src="${StaticFiles.url("/js/forms.js")}" defer></script>
    <script src="${StaticFiles.url("/js/tables.js")}" defer></script>
    @if(preview)
        <%-- Connects the page to the Studio's Presentation tool, built into the image from visual-editing/. --%>
        <link rel="stylesheet" href="${StaticFiles.url("/css/visual-editing.css")}">
        <script type="module" src="${StaticFiles.url("/js/visual-editing.js")}"></script>
    @endif
</head>
<body>
<a class="skip-link" href="#innehall">${copy.text("site.skip")}</a>
@if(preview)
    <div class="preview-banner" role="status">
        <p>${copy.text("preview.banner")} <a href="/forhandsgranska/avsluta">${copy.text("preview.end")}</a></p>
    </div>
@endif
<header class="site-header">
    <a href="/" class="site-logo"><img src="${StaticFiles.url("/img/logo-negative.png")}" width="1534" height="1444" alt="${copy.text("site.logo.alt")}"></a>
    <button type="button" class="menu-button" aria-controls="huvudmeny" aria-expanded="false"
            aria-label="${copy.text("nav.menu")}" hidden>
        <svg class="menu-icon-open" aria-hidden="true" focusable="false" width="24" height="24" viewBox="0 0 24 24"
             fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M4 6h16M4 12h16M4 18h16"/></svg>
        <svg class="menu-icon-close" aria-hidden="true" focusable="false" width="24" height="24" viewBox="0 0 24 24"
             fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M6 6l12 12M18 6L6 18"/></svg>
    </button>
    <nav id="huvudmeny" class="site-nav" aria-label="${copy.text("nav.label")}">
        <ul>
            <li><a href="/kalender" aria-current="${Navigation.current("/kalender")}">${copy.text("nav.calendar")}</a></li>
            <li><a href="/nyheter" aria-current="${Navigation.current("/nyheter")}">${copy.text("nav.news")}</a></li>
            <li><a href="/produktioner" aria-current="${Navigation.current("/produktioner")}">${copy.text("nav.productions")}</a></li>
            <li><a href="/ludde-priser" aria-current="${Navigation.current("/ludde-priser")}">${copy.text("nav.ludde")}</a></li>
            <li><a href="/om-foreningen" aria-current="${Navigation.current("/om-foreningen")}">${copy.text("nav.about")}</a></li>
            <li><a href="/styrelsen" aria-current="${Navigation.current("/styrelsen")}">${copy.text("nav.board")}</a></li>
            <li><a href="/partners" aria-current="${Navigation.current("/partners")}">${copy.text("nav.partners")}</a></li>
            <li><a href="/kontakt" aria-current="${Navigation.current("/kontakt")}">${copy.text("nav.contact")}</a></li>
            <li><a href="/bli-medlem" aria-current="${Navigation.current("/bli-medlem")}">${copy.text("nav.join")}</a></li>
            <li><a href="/medlem" aria-current="${Navigation.current("/medlem")}">${copy.text("nav.member")}</a></li>
        </ul>
    </nav>
</header>
<main id="innehall" class="${mainClass}">
${content}
</main>
<footer class="site-footer">
    <p class="links"><span>${copy.text("site.association")}</span> <a href="/admin">${copy.text("nav.admin")}</a></p>
</footer>
</body>
</html>
