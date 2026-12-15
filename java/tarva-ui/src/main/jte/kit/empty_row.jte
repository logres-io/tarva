@import dev.tarva.ui.kit.*
@import static dev.tarva.ui.kit.Markup.*
@param Props.EmptyRow p
<tr><td colspan="${p.colspan()}">@template.kit.empty_state(p = p.empty())</td></tr>
