@import dev.tarva.ui.kit.*
@import static dev.tarva.ui.kit.Markup.*
@param Props.ContextRegion p
@param gg.jte.Content body = null
<div class="${nz(p.cls())}"$unsafe{attrs(openContextMenu(p.menu()))}$unsafe{attrs(p.attrs())}>@if(body != null)${body}@endif</div>
