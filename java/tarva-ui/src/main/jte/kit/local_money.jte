@import dev.tarva.ui.kit.*
@import static dev.tarva.ui.kit.Markup.*
@param Props.LocalMoney p
@if(nz(p.amount()) == null)${or(p.empty(), "-")}@else<data value="${p.amount()}" data-currency="${p.code()}" data-init="${p.expr()}"><span data-ignore-morph>${p.amount() + " " + p.currency()}</span></data>@endif
