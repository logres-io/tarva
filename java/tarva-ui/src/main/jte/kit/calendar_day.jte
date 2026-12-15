@import dev.tarva.ui.kit.*
@import static dev.tarva.ui.kit.Markup.*
@param Props.Calendar.Day d
<span aria-hidden="true">${d.day()}</span><span class="fc-sr-only">${d.name()}</span>@if(d.marked())<span class="fc-calendar-mark" aria-hidden="true"></span>@endif
