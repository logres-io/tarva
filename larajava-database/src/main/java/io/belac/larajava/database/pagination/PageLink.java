package io.belac.larajava.database.pagination;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.belac.larajava.ValueBased;
import org.jspecify.annotations.Nullable;

/// One entry of [Paginator#links()]: the previous link, a page, a gap (`...`), or the next
/// link. Written to JSON with its nulls, as Laravel writes it.
///
/// @param url the page's URL; null for a gap, and for previous or next at the ends
/// @param label the text to show: `&laquo; Previous`, a page number, `...` or `Next &raquo;`
/// @param page the page number the link goes to; null for a gap and at the ends
/// @param active whether this is the current page
@ValueBased
@JsonInclude(JsonInclude.Include.ALWAYS)
public record PageLink(@Nullable String url, String label, @Nullable Integer page, boolean active) {}
