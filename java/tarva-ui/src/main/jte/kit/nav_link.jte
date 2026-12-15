@import dev.tarva.ui.kit.*
@import static dev.tarva.ui.kit.Markup.*
@param Props.NavItem it
@param String cls
<a href="${url(it.href())}" class="${cls}" title="${it.label()}" aria-current="${it.current() ? "page" : null}">@template.kit.icon(name = it.icon(), cls = "fc-nav-icon")<span class="fc-nav-label">${it.label()}</span></a>
