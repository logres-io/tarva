@import dev.seroni.ui.kit.*
@import static dev.seroni.ui.kit.Markup.*
@param Props.LocalNumber p
@if(nz(p.value()) == null)${or(p.empty(), "-")}@else<data value="${p.value()}" data-init="${p.expr()}"><span data-ignore-morph>${p.value()}</span></data>@endif
