@import dev.tarva.ui.kit.*
@import static dev.tarva.ui.kit.Markup.*
@param Props.Markdown p
@param String html
<div class="${cx("fc-markdown", p.cls())}">$unsafe{html}</div>
