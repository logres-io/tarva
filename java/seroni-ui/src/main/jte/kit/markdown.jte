@import dev.seroni.ui.kit.*
@import static dev.seroni.ui.kit.Markup.*
@param Props.Markdown p
@param String html
<div class="${cx("fc-markdown", p.cls())}">$unsafe{html}</div>
