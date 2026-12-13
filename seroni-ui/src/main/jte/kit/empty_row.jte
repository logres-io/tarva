@import dev.seroni.ui.kit.*
@import static dev.seroni.ui.kit.Markup.*
@param Props.EmptyRow p
<tr><td colspan="${p.colspan()}">@template.kit.empty_state(p = p.empty())</td></tr>
